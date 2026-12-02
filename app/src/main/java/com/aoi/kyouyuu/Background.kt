package com.aoi.kyouyuu

import android.app.Application
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

class KyouyuuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        Repo.init(this)
        if (Prefs.token(this) != null) RefreshWorker.schedule(this)
        Alarms.schedule(this)
    }
}

/** ウィジェットと通知のボタンを受け取る */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(9_000) {
                    when (intent.action) {
                        ACTION_POST -> {
                            val kind = intent.getStringExtra(EXTRA_KIND) ?: "text"
                            val body = intent.getStringExtra(EXTRA_BODY) ?: ""
                            val emoji = intent.getStringExtra(EXTRA_EMOJI)
                            Prefs.setWidgetStatus(app, "送信中…")
                            FamilyWidget.updateAll(app)
                            val err = Repo.send(app, kind, body, emoji)
                            Widgets.buzz(app, err == null)
                            Prefs.setWidgetStatus(app, err ?: "「$body」を送りました")
                            FamilyWidget.updateAll(app)
                        }
                        ACTION_REACT -> {
                            val id = intent.getLongExtra(EXTRA_ID, -1L)
                            val r = intent.getStringExtra(EXTRA_REACTION) ?: "👍"
                            if (id > 0) {
                                NotificationManagerCompat.from(app).cancel(Notifier.msgNotifId(id))
                                val f = Repo.cachedFeed(app)
                                val cur = f?.messages?.firstOrNull { it.id == id }?.reactionOf(f.me)
                                if (cur != r) Repo.react(app, id, r) // 同じ返事を押して消えないように
                            }
                        }
                        ACTION_MEAL -> {
                            val rid = intent.getLongExtra(EXTRA_ID, -1L)
                            NotificationManagerCompat.from(app).cancel(Notifier.routineNotifId(rid))
                            val s = when (intent.getStringExtra(EXTRA_KIND)) {
                                "meal" -> "yes"
                                "nomeal" -> "no"
                                else -> "late"
                            }
                            Repo.setMeal(app, s)
                        }
                        ACTION_REPLY -> {
                            val id = intent.getLongExtra(EXTRA_ID, -1L)
                            val reply = androidx.core.app.RemoteInput.getResultsFromIntent(intent)
                                ?.getCharSequence(KEY_REPLY)?.toString()?.trim()
                            if (!reply.isNullOrEmpty()) {
                                val orig = (intent.getStringExtra(EXTRA_BODY) ?: "").let { if (it.length > 15) it.take(15) + "…" else it }
                                val err = Repo.send(app, "text", "「$orig」→ $reply", "↩")
                                if (err != null) Widgets.buzz(app, false)
                            }
                            NotificationManagerCompat.from(app).cancel(Notifier.msgNotifId(id))
                        }
                        ACTION_ANSWER -> {
                            val rid = intent.getLongExtra(EXTRA_ID, -1L)
                            NotificationManagerCompat.from(app).cancel(Notifier.routineNotifId(rid))
                            val q = intent.getStringExtra(EXTRA_BODY) ?: ""
                            val a = intent.getStringExtra(EXTRA_REACTION) ?: ""
                            Repo.send(app, "text", "「$q」→ $a", "❓")
                        }
                        ACTION_REFRESH -> {
                            Prefs.setWidgetStatus(app, "更新中…")
                            FamilyWidget.updateAll(app)
                            Repo.refresh(app)
                        }
                    }
                } ?: run {
                    Prefs.setWidgetStatus(app, "時間切れでした。もう一度押してください")
                    FamilyWidget.updateAll(app)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_POST = "com.aoi.kyouyuu.POST"
        const val ACTION_REACT = "com.aoi.kyouyuu.REACT"
        const val ACTION_MEAL = "com.aoi.kyouyuu.MEAL"
        const val ACTION_ANSWER = "com.aoi.kyouyuu.ANSWER"
        const val ACTION_REPLY = "com.aoi.kyouyuu.REPLY"
        const val KEY_REPLY = "reply"
        const val EXTRA_EMOJI = "emoji"
        const val EXTRA_REACTION = "reaction"
        const val ACTION_REFRESH = "com.aoi.kyouyuu.REFRESH"
        const val EXTRA_KIND = "kind"
        const val EXTRA_BODY = "body"
        const val EXTRA_ID = "id"

        private fun pi(c: Context, req: Int, i: Intent): PendingIntent =
            PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun postIntent(c: Context, p: Preset, req: Int): PendingIntent =
            pi(c, req, Intent(c, ActionReceiver::class.java).setAction(ACTION_POST)
                .putExtra(EXTRA_KIND, p.kind).putExtra(EXTRA_BODY, p.label).putExtra(EXTRA_EMOJI, p.emoji))

        fun refreshIntent(c: Context): PendingIntent =
            pi(c, 50, Intent(c, ActionReceiver::class.java).setAction(ACTION_REFRESH))

        fun reactIntent(c: Context, id: Long, r: String, n: Int): PendingIntent =
            pi(c, 100000 + (id % 50000).toInt() * 4 + n,
                Intent(c, ActionReceiver::class.java).setAction(ACTION_REACT).putExtra(EXTRA_ID, id).putExtra(EXTRA_REACTION, r))

        /** 返信の入力欄つき（入力を受け取るため MUTABLE が必要） */
        fun replyIntent(c: Context, id: Long, body: String): PendingIntent {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            return PendingIntent.getBroadcast(c, 300000 + (id % 50000).toInt(),
                Intent(c, ActionReceiver::class.java).setAction(ACTION_REPLY).putExtra(EXTRA_ID, id).putExtra(EXTRA_BODY, body),
                flags)
        }

        fun answerIntent(c: Context, r: Routine, answer: String, n: Int): PendingIntent =
            pi(c, 2000 + (r.id % 300).toInt() * 3 + n,
                Intent(c, ActionReceiver::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ID, r.id)
                    .putExtra(EXTRA_BODY, r.question).putExtra(EXTRA_REACTION, answer))

        fun mealIntent(c: Context, kind: String, routineId: Long): PendingIntent =
            pi(c, 60 + listOf("meal", "nomeal", "late").indexOf(kind),
                Intent(c, ActionReceiver::class.java).setAction(ACTION_MEAL).putExtra(EXTRA_KIND, kind).putExtra(EXTRA_ID, routineId))
    }
}

/** 常時受信：アプリを閉じていてもリアルタイムで受け取る */
class SyncService : Service() {
    private var client: RealtimeClient? = null
    private var channel: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, Notifier.SYNC_ID, Notifier.syncNotification(this), type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        val ch = Prefs.channel(this)
        if (ch == null || !Prefs.alwaysOn(this) || Prefs.token(this) == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (ch != channel) {
            client?.close()
            channel = ch
            val app = applicationContext
            client = RealtimeClient(ch, onChanged = { Repo.requestRefresh(app) }, onJoined = { Repo.requestRefresh(app) })
                .also { it.connect() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        client?.close()
        client = null
        super.onDestroy()
    }

    companion object {
        @Volatile var running = false

        fun startIfEnabled(c: Context) {
            if (!Prefs.alwaysOn(c) || Prefs.token(c) == null) return
            try {
                ContextCompat.startForegroundService(c, Intent(c, SyncService::class.java))
            } catch (e: Exception) {
                // バックグラウンドからは起動できない場合がある
            }
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, SyncService::class.java))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                SyncService.startIfEnabled(context)
                if (Prefs.token(context) != null) RefreshWorker.schedule(context)
                Alarms.schedule(context)
                FamilyWidget.updateAll(context)
            }
        }
    }
}

/** 常時受信がオフでも、15分おきに最新にする */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Repo.refresh(applicationContext)
        return Result.success()
    }

    companion object {
        private const val NAME = "refresh"
        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
        fun cancel(c: Context) {
            WorkManager.getInstance(c).cancelUniqueWork(NAME)
        }
    }
}
