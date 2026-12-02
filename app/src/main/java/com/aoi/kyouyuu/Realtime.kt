package com.aoi.kyouyuu

import android.os.Handler
import android.os.Looper
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Supabase Realtime（Broadcast）に接続して、家族の誰かが書き込んだら onChanged を呼ぶ。
 * 切れたら自動でつなぎ直す。
 */
class RealtimeClient(
    private val channel: String,
    private val onChanged: () -> Unit,
    private val onJoined: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var ref = 0
    private var closed = true
    private var backoff = 2000L
    private var generation = 0

    private val heartbeat = object : Runnable {
        override fun run() {
            send(JSONObject().put("topic", "phoenix").put("event", "heartbeat")
                .put("payload", JSONObject()).put("ref", nextRef()))
            main.postDelayed(this, 25_000)
        }
    }

    private fun nextRef(): String { ref += 1; return ref.toString() }

    private fun send(o: JSONObject) { socket?.send(o.toString()) }

    fun connect() {
        if (!closed) return
        closed = false
        open()
    }

    private fun open() {
        if (closed || !Api.configured) return
        val gen = ++generation
        val base = Api.url.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val u = "$base/realtime/v1/websocket?apikey=" + URLEncoder.encode(Api.key, "UTF-8") + "&vsn=1.0.0"
        val req = Request.Builder().url(u).build()
        socket = Api.ws.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                main.post {
                    if (gen != generation || closed) return@post
                    val config = JSONObject()
                        .put("broadcast", JSONObject().put("self", false).put("ack", false))
                        .put("presence", JSONObject().put("key", ""))
                        .put("private", false)
                    val payload = JSONObject().put("config", config)
                    if (Api.key.startsWith("eyJ")) payload.put("access_token", Api.key)
                    val r = nextRef()
                    send(JSONObject().put("topic", "realtime:$channel").put("event", "phx_join")
                        .put("payload", payload).put("ref", r).put("join_ref", r))
                    main.removeCallbacks(heartbeat)
                    main.postDelayed(heartbeat, 25_000)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val o = try { JSONObject(text) } catch (e: Exception) { return }
                when (o.optString("event")) {
                    "broadcast" -> main.post { if (gen == generation && !closed) onChanged() }
                    "phx_reply" -> {
                        val status = o.optJSONObject("payload")?.optString("status")
                        if (o.optString("topic").startsWith("realtime:") && status == "ok") {
                            main.post {
                                if (gen == generation && !closed) {
                                    backoff = 2000L
                                    onJoined()
                                }
                            }
                        }
                    }
                    "phx_error", "phx_close" -> if (o.optString("topic").startsWith("realtime:")) {
                        webSocket.close(1000, null)
                        main.post { if (gen == generation) retry() }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                main.post { if (gen == generation) retry() }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                main.post { if (gen == generation) retry() }
            }
        })
    }

    private fun retry() {
        generation++ // 同じソケットから遅れて届く通知は無視する
        main.removeCallbacks(heartbeat)
        socket?.cancel()
        socket = null
        if (closed) return
        val wait = backoff
        backoff = (backoff * 2).coerceAtMost(60_000L)
        main.postDelayed({ if (!closed && socket == null) open() }, wait)
    }

    fun close() {
        closed = true
        generation++
        main.removeCallbacksAndMessages(null)
        socket?.close(1000, null)
        socket = null
    }
}
