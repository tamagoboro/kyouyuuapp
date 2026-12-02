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
    suspend fun post(c: Context, kind: String, body: String): String? = write(c) { Api.post(it, kind, body) }
    suspend fun ack(c: Context, id: Long): String? = write(c) { Api.ack(it, id) }
    suspend fun delete(c: Context, id: Long): String? = write(c) { Api.delete(it, id) }
    suspend fun rename(c: Context, name: String): String? = write(c) { Api.rename(it, name) }

    suspend fun createGroup(c: Context, groupName: String, myName: String): String? =
        startSession(c) { Api.createGroup(groupName, myName) }

    suspend fun join(c: Context, code: String, myName: String): String? =
        startSession(c) { Api.join(code, myName) }

    private suspend fun startSession(c: Context, block: () -> org.json.JSONObject): String? =
        withContext(Dispatchers.IO) {
            val app = c.applicationContext
            try {
                val s = block()
                Prefs.saveSession(app, s)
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
