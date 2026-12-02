package com.aoi.kyouyuu

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifier {
    const val CH_MESSAGES = "messages"
    const val CH_SYNC = "sync"
    const val SYNC_ID = 1

    fun createChannels(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_MESSAGES, "家族からの伝言", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SYNC, "常時受信（表示のみ）", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            }
        )
    }

    fun canNotify(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun openAppIntent(c: Context, req: Int = 0): PendingIntent =
        PendingIntent.getActivity(
            c, req,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /** 新しく来た他の人の伝言を通知する */
    fun onFeed(c: Context, f: Feed) {
        val maxId = f.messages.maxOfOrNull { it.id } ?: 0L
        val last = Prefs.lastNotified(c)
        if (maxId <= last) return
        Prefs.setLastNotified(c, maxId)
        if (last == 0L) return // 初回は過去の分を通知しない
        if (appVisibleNow()) return
        val fresh = f.messages.filter { it.id > last && it.memberId != f.me }.sortedBy { it.id }.takeLast(5)
        if (fresh.isEmpty() || !canNotify(c)) return
        val nm = NotificationManagerCompat.from(c)
        for (m in fresh) {
            val who = f.nameOf(m.memberId)
            val n = NotificationCompat.Builder(c, CH_MESSAGES)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("${Kinds.emoji(m.kind)} $who")
                .setContentText(m.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(m.body))
                .setWhen(m.at)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setGroup("family")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openAppIntent(c))
                .addAction(0, "👍 了解", ActionReceiver.ackIntent(c, m.id))
                .build()
            try {
                nm.notify(msgNotifId(m.id), n)
            } catch (e: SecurityException) {
                // 通知が許可されていない
            }
        }
    }

    fun msgNotifId(id: Long): Int = 1000 + (id % 100000).toInt()

    fun cancelMessages(c: Context) {
        val nm = NotificationManagerCompat.from(c)
        val f = Repo.cachedFeed(c) ?: return
        for (m in f.messages) nm.cancel(msgNotifId(m.id))
    }

    private fun appVisibleNow(): Boolean = Repo.appVisible

    fun syncNotification(c: Context) =
        NotificationCompat.Builder(c, CH_SYNC)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("伝言を受け取れる状態です")
            .setContentText("タップでアプリを開きます（設定でオフにできます）")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openAppIntent(c, 1))
            .build()
}
