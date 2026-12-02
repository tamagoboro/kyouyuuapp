package com.aoi.kyouyuu

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** データの取得・送信と、画面・ウィジェット・通知への反映をまとめる */
object Repo {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var pending: Job? = null

    private val _feed = MutableStateFlow<Feed?>(null)
    val feed: StateFlow<Feed?> = _feed
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing
    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn

    @Volatile var appVisible = false

    /** 最後に送った伝言（取り消し用） */
    @Volatile var lastSentId = 0L

    /** Googleカレンダーの選択が変わったら増やす（画面の読み直し用） */
    val gcalTick = MutableStateFlow(0)

    fun init(c: Context) {
        _loggedIn.value = Prefs.token(c) != null
        if (_feed.value == null) {
            Prefs.feedJson(c)?.let { raw -> _feed.value = try { Feed.parse(raw) } catch (e: Exception) { null } }
        }
    }

    fun cachedFeed(c: Context): Feed? {
        if (_feed.value == null) init(c)
        return _feed.value
    }

    /** 立て続けに呼ばれても1回にまとめて取りに行く */
    fun requestRefresh(c: Context) {
        val app = c.applicationContext
        pending?.cancel()
        pending = scope.launch {
            delay(300)
            refresh(app)
        }
    }

    suspend fun refresh(c: Context): Boolean = withContext(Dispatchers.IO) {
        val app = c.applicationContext
        val token = Prefs.token(app) ?: return@withContext false
        mutex.withLock {
            _refreshing.value = true
            try {
                val raw = Api.feed(token)
                val f = Feed.parse(raw)
                Prefs.setFeedJson(app, raw, f.channel, f.groupName)
                _feed.value = f
                _error.value = null
                Prefs.setWidgetStatus(app, null)
                Notifier.onFeed(app, f)
                Alarms.schedule(app, f)
                true
            } catch (e: ApiException) {
                if (e.code == "invalid_token") {
                    Prefs.clearSession(app)
                    _loggedIn.value = false
                    _feed.value = null
                }
                _error.value = e.message
                Prefs.setWidgetStatus(app, e.message)
                false
            } catch (e: IOException) {
                _error.value = "通信できませんでした"
                Prefs.setWidgetStatus(app, "通信できませんでした")
                false
            } catch (e: Exception) {
                _error.value = "読み込みに失敗しました"
                false
            } finally {
                _refreshing.value = false
                FamilyWidget.updateAll(app)
            }
        }
    }

    private suspend fun write(c: Context, block: (String) -> Unit): String? = withContext(Dispatchers.IO) {
        val app = c.applicationContext
        val token = Prefs.token(app) ?: return@withContext "家族に参加していません"
        try {
            block(token)
            Prefs.channel(app)?.let { Api.broadcast(it) }
            refresh(app)
            null
        } catch (e: ApiException) {
            e.message ?: "エラー"
        } catch (e: IOException) {
            "通信できませんでした"
        }
    }

    /** 失敗したらエラー文、成功したらnull */
    suspend fun send(c: Context, kind: String, body: String, emoji: String? = null,
                     options: List<String>? = null, photoB64: String? = null): String? =
        write(c) {
            lastSentId = Api.send(it, kind, body, emoji, options, photoB64)
            if (kind == "late") Api.setMeal(it, "late") // 遅くなる → ご飯は遅れて食べる
        }

    suspend fun post(c: Context, kind: String, body: String): String? = send(c, kind, body)
    suspend fun react(c: Context, id: Long, r: String): String? = write(c) { Api.react(it, id, r) }
    suspend fun ack(c: Context, id: Long): String? = react(c, id, "👍")
    suspend fun vote(c: Context, id: Long, idx: Int): String? = write(c) { Api.vote(it, id, idx) }
    suspend fun pin(c: Context, id: Long): String? = write(c) { Api.pin(it, id) }
    suspend fun nudge(c: Context, id: Long): String? = write(c) { Api.nudge(it, id) }
    suspend fun delete(c: Context, id: Long): String? = write(c) { Api.delete(it, id) }

    /** 送ったばかりの伝言を取り消す（ご飯表も元に戻す） */
    suspend fun undoSend(c: Context, id: Long, kind: String): String? = write(c) {
        Api.delete(it, id)
        if (kind == "nomeal" || kind == "late" || kind == "meal") Api.setMeal(it, null)
    }
    suspend fun rename(c: Context, name: String): String? = write(c) { Api.rename(it, name) }
    suspend fun setStatus(c: Context, s: String?): String? = write(c) { Api.setStatus(it, s) }
    suspend fun setMeal(c: Context, s: String?): String? = write(c) { Api.setMeal(it, s) }
    suspend fun itemAdd(c: Context, name: String): String? = write(c) { Api.itemAdd(it, name) }
    suspend fun itemToggle(c: Context, id: Long): String? = write(c) { Api.itemToggle(it, id) }
    suspend fun itemDelete(c: Context, id: Long): String? = write(c) { Api.itemDelete(it, id) }
    suspend fun itemsClearDone(c: Context): String? = write(c) { Api.itemsClearDone(it) }
    suspend fun eventAdd(c: Context, day: String, time: String?, title: String, yearly: Boolean): String? =
        write(c) { Api.eventAdd(it, day, time, title, yearly) }
    suspend fun eventDelete(c: Context, id: Long): String? = write(c) { Api.eventDelete(it, id) }
    suspend fun routineAdd(c: Context, hhmm: String, days: Int, kind: String, body: String): String? =
        write(c) { Api.routineAdd(it, hhmm, days, kind, body) }
    suspend fun routineDelete(c: Context, id: Long): String? = write(c) { Api.routineDelete(it, id) }
    suspend fun setPresets(c: Context, presets: List<Preset>?): String? = write(c) { Api.setPresets(it, presets) }

    /** 写真ファイル（端末に保存してあればそれを使う） */
    suspend fun photoFile(c: Context, id: Long): java.io.File? = withContext(Dispatchers.IO) {
        val app = c.applicationContext
        val dir = java.io.File(app.cacheDir, "photos").apply { mkdirs() }
        val f = java.io.File(dir, "$id.jpg")
        if (f.exists() && f.length() > 0) return@withContext f
        val token = Prefs.token(app) ?: return@withContext null
        try {
            val b64 = Api.photo(token, id) ?: return@withContext null
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            val tmp = java.io.File(dir, "$id.tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
            // 古いキャッシュは60枚まで
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(60)?.forEach { it.delete() }
            f
        } catch (e: Exception) {
            null
        }
    }

    suspend fun createGroup(c: Context, groupName: String, myName: String): String? =
        startSession(c) { Api.createGroup(groupName, myName).also { Prefs.setJoinedByCode(c, false) } }

    suspend fun join(c: Context, code: String, myName: String): String? =
        startSession(c) { Api.join(code, myName).also { Prefs.setJoinedByCode(c, true) } }

    private suspend fun startSession(c: Context, block: () -> org.json.JSONObject): String? =
        withContext(Dispatchers.IO) {
            val app = c.applicationContext
            try {
                val s = block()
                Prefs.saveSession(app, s)
                Prefs.setOnboarded(app, false) // 参加したら案内を出す
                _loggedIn.value = true
                _feed.value = null
                refresh(app)
                RefreshWorker.schedule(app)
                null
            } catch (e: ApiException) {
                e.message ?: "エラー"
            } catch (e: IOException) {
                "通信できませんでした"
            }
        }

    suspend fun leave(c: Context): String? = withContext(Dispatchers.IO) {
        val app = c.applicationContext
        val token = Prefs.token(app)
        try {
            if (token != null) Api.leave(token)
            Prefs.channel(app)?.let { Api.broadcast(it) }
        } catch (e: ApiException) {
            if (e.code != "invalid_token") return@withContext e.message
        } catch (e: IOException) {
            return@withContext "通信できませんでした"
        }
        Prefs.clearSession(app)
        _loggedIn.value = false
        _feed.value = null
        RefreshWorker.cancel(app)
        FamilyWidget.updateAll(app)
        null
    }
}
