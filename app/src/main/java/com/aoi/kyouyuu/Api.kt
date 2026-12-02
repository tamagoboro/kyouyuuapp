package com.aoi.kyouyuu

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: String, message: String) : Exception(message)

object Api {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    val url: String get() = BuildConfig.SUPABASE_URL
    val key: String get() = BuildConfig.SUPABASE_KEY

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    val ws: OkHttpClient = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    val configured: Boolean get() = url.isNotEmpty() && key.isNotEmpty()

    private fun Request.Builder.auth(): Request.Builder {
        header("apikey", key)
        if (key.startsWith("eyJ")) header("Authorization", "Bearer $key")
        return this
    }

    private fun friendly(code: String): String = when (code) {
        "invalid_token" -> "この端末の登録が見つかりません。もう一度家族に参加してください"
        "invalid_code" -> "招待コードが違います"
        "name_required" -> "名前を入れてください"
        "body_required" -> "伝言を入れてください"
        "not_found" -> "見つかりませんでした（消されたかも）"
        "options_required" -> "選択肢を2つ以上入れてください"
        "too_many_options" -> "選択肢は8つまでです"
        "photo_too_big" -> "写真が大きすぎます"
        "title_required" -> "予定の名前を入れてください"
        "bad_time" -> "時刻は 07:00 の形で入れてください"
        "too_many_items" -> "買い物リストがいっぱいです"
        "too_many_routines" -> "くり返しは20個までです"
        else -> "エラーが起きました（$code）"
    }

    @Throws(IOException::class, ApiException::class)
    fun rpc(name: String, args: JSONObject): String {
        val req = Request.Builder()
            .url("$url/rest/v1/rpc/$name")
            .auth()
            .header("Content-Type", "application/json")
            .post(args.toString().toRequestBody(JSON))
            .build()
        http.newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            if (!r.isSuccessful) {
                val msg = try { JSONObject(body).optString("message") } catch (e: Exception) { "" }
                val code = when {
                    msg.isNotEmpty() -> msg
                    r.code == 404 -> "not_setup"
                    else -> "http_${r.code}"
                }
                val text = when {
                    code == "not_setup" || msg.contains("Could not find the function") ->
                        "Supabaseの準備（SQL）がまだのようです"
                    r.code == 401 || r.code == 403 -> "接続を断られました（HTTP ${r.code}）"
                    else -> friendly(code)
                }
                throw ApiException(code, text)
            }
            return body
        }
    }

    fun createGroup(groupName: String, myName: String): JSONObject =
        JSONObject(rpc("kazoku_create_group", JSONObject().put("p_group_name", groupName).put("p_member_name", myName)))

    fun join(code: String, myName: String): JSONObject =
        JSONObject(rpc("kazoku_join", JSONObject().put("p_code", code).put("p_member_name", myName)))

    fun feed(token: String): String =
        rpc("kazoku_feed", JSONObject().put("p_token", token).put("p_limit", 60))

    private fun t(token: String): JSONObject = JSONObject().put("p_token", token)

    fun send(token: String, kind: String, body: String, emoji: String? = null,
             options: List<String>? = null, photoB64: String? = null): Long {
        val a = t(token).put("p_kind", kind).put("p_body", body)
            .put("p_emoji", emoji ?: JSONObject.NULL)
            .put("p_options", if (options != null) JSONArray(options) else JSONObject.NULL)
            .put("p_photo", photoB64 ?: JSONObject.NULL)
        return rpc("kazoku_send", a).trim().toLongOrNull() ?: 0L
    }

    /** 写真（base64）。無ければnull */
    fun photo(token: String, id: Long): String? {
        val r = rpc("kazoku_photo", t(token).put("p_message_id", id)).trim()
        if (r == "null" || r.isEmpty()) return null
        return JSONArray("[$r]").optString(0).takeIf { it.isNotEmpty() }
    }

    fun react(token: String, id: Long, reaction: String) {
        rpc("kazoku_react", t(token).put("p_message_id", id).put("p_reaction", reaction))
    }
    fun vote(token: String, id: Long, idx: Int) { rpc("kazoku_vote", t(token).put("p_message_id", id).put("p_idx", idx)) }
    fun pin(token: String, id: Long) { rpc("kazoku_pin", t(token).put("p_message_id", id)) }
    fun nudge(token: String, id: Long) { rpc("kazoku_nudge", t(token).put("p_message_id", id)) }
    fun setStatus(token: String, status: String?) {
        rpc("kazoku_set_status", t(token).put("p_status", status ?: JSONObject.NULL))
    }
    fun setMeal(token: String, status: String?) {
        rpc("kazoku_set_meal", t(token).put("p_status", status ?: JSONObject.NULL))
    }
    fun itemAdd(token: String, name: String) { rpc("kazoku_item_add", t(token).put("p_name", name)) }
    fun itemToggle(token: String, id: Long) { rpc("kazoku_item_toggle", t(token).put("p_item_id", id)) }
    fun itemDelete(token: String, id: Long) { rpc("kazoku_item_delete", t(token).put("p_item_id", id)) }
    fun itemsClearDone(token: String) { rpc("kazoku_items_clear_done", t(token)) }
    fun eventAdd(token: String, day: String, time: String?, title: String, yearly: Boolean) {
        rpc("kazoku_event_add", t(token).put("p_day", day).put("p_time", time ?: JSONObject.NULL)
            .put("p_title", title).put("p_yearly", yearly))
    }
    fun eventDelete(token: String, id: Long) { rpc("kazoku_event_delete", t(token).put("p_event_id", id)) }
    fun routineAdd(token: String, hhmm: String, days: Int, kind: String, body: String) {
        rpc("kazoku_routine_add", t(token).put("p_hhmm", hhmm).put("p_days", days).put("p_kind", kind).put("p_body", body))
    }
    fun routineDelete(token: String, id: Long) { rpc("kazoku_routine_delete", t(token).put("p_routine_id", id)) }
    fun setPresets(token: String, presets: List<Preset>?) {
        val arr: Any = if (presets == null) JSONObject.NULL else JSONArray().also { a -> presets.forEach { a.put(it.toJson()) } }
        rpc("kazoku_set_presets", t(token).put("p_presets", arr))
    }

    fun delete(token: String, id: Long) {
        rpc("kazoku_delete_message", JSONObject().put("p_token", token).put("p_message_id", id))
    }

    fun rename(token: String, name: String) {
        rpc("kazoku_rename", JSONObject().put("p_token", token).put("p_name", name))
    }

    fun leave(token: String) {
        rpc("kazoku_leave", JSONObject().put("p_token", token))
    }

    /** 家族の他の端末に「更新があった」と知らせる。サーバー側からも送っているので失敗しても気にしない */
    fun broadcast(channel: String) {
        try {
            val msg = JSONObject().put("topic", channel).put("event", "changed")
                .put("payload", JSONObject().put("at", System.currentTimeMillis())).put("private", false)
            val body = JSONObject().put("messages", JSONArray().put(msg))
            val req = Request.Builder()
                .url("$url/realtime/v1/api/broadcast")
                .auth()
                .post(body.toString().toRequestBody(JSON))
                .build()
            http.newCall(req).execute().close()
        } catch (e: Exception) {
            // 無視
        }
    }
}
