package com.aoi.kyouyuu

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifier {
    const val CH_MESSAGES = "messages"
    const val CH_SYNC = "sync"
    const val CH_SOS = "sos"
    const val CH_REMIND = "remind"
    const val SYNC_ID = 1

    fun createChannels(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_MESSAGES, "家族からの伝言", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_REMIND, "くり返し・予定のお知らせ", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SOS, "SOS（大きな音）", NotificationManager.IMPORTANCE_HIGH).apply {
                val alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                setSound(alarm, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 300, 800, 300, 800)
            }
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

    private fun show(c: Context, id: Int, n: android.app.Notification) {
        if (!canNotify(c)) return
        try {
            NotificationManagerCompat.from(c).notify(id, n)
        } catch (e: SecurityException) {
            // 通知が許可されていない
        }
    }

    private fun messageNotification(c: Context, f: Feed, m: Message, again: Boolean): android.app.Notification {
        val who = f.nameOf(m.memberId)
        var text = m.body
        if (m.kind == "shop" && f.openItems.isNotEmpty()) {
            text += "\n買うもの：" + f.openItems.joinToString("、") { it.name }
        }
        if (m.kind == "poll" && m.options.isNotEmpty()) {
            text += "\n" + m.options.joinToString(" / ")
        }
        val sos = m.kind == "sos"
        val b = NotificationCompat.Builder(c, if (sos) CH_SOS else CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle((if (again) "もう一度：" else "") + "${m.icon} $who")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setWhen(if (again && m.nudgedAt > 0) m.nudgedAt else m.at)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setPriority(if (sos) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (sos) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openAppIntent(c))
        if (!sos) b.setGroup("family")
        if (m.kind != "poll") {
            for ((i, r) in Kinds.reactions.take(2).withIndex()) {
                b.addAction(0, "${r.first} ${r.second}", ActionReceiver.reactIntent(c, m.id, r.first, i))
            }
        }
        // 通知から直接返信
        val input = androidx.core.app.RemoteInput.Builder(ActionReceiver.KEY_REPLY).setLabel("返信を書く").build()
        b.addAction(
            NotificationCompat.Action.Builder(0, "↩ 返信", ActionReceiver.replyIntent(c, m.id, m.body))
                .addRemoteInput(input).setAllowGeneratedReplies(true).build()
        )
        return b.build()
    }

    /** 新しく来た他の人の伝言・再通知を通知する */
    fun onFeed(c: Context, f: Feed) {
        val maxId = f.messages.maxOfOrNull { it.id } ?: 0L
        val maxNudge = f.messages.maxOfOrNull { it.nudgedAt } ?: 0L
        val last = Prefs.lastNotified(c)
        val lastNudge = Prefs.lastNudge(c)
        if (maxId > last) Prefs.setLastNotified(c, maxId)
        if (maxNudge > lastNudge) Prefs.setLastNudge(c, maxNudge)

        if (last > 0 && maxId > last) {
            val fresh = f.messages.filter { it.id > last && it.memberId != f.me }.sortedBy { it.id }.takeLast(5)
            for (m in fresh) {
                if (Repo.appVisible && m.kind != "sos") continue
                show(c, msgNotifId(m.id), messageNotification(c, f, m, again = false))
            }
        }
        if (lastNudge > 0 && maxNudge > lastNudge) {
            val nudged = f.messages.filter {
                it.nudgedAt > lastNudge && it.memberId != f.me && it.reactionOf(f.me) == null
            }
            for (m in nudged) show(c, msgNotifId(m.id), messageNotification(c, f, m, again = true))
        } else if (lastNudge == 0L && maxNudge == 0L) {
            Prefs.setLastNudge(c, 1L) // 次から再通知を受け取れるようにする
        }
    }

    fun msgNotifId(id: Long): Int = 1000 + (id % 100000).toInt()

    fun cancelMessages(c: Context) {
        val nm = NotificationManagerCompat.from(c)
        val f = Repo.cachedFeed(c) ?: return
        for (m in f.messages) if (m.kind != "sos") nm.cancel(msgNotifId(m.id))
    }

    /** くり返しのお知らせ（ご飯を聞くときは返事ボタンつき） */
    fun routine(c: Context, r: Routine) {
        val b = NotificationCompat.Builder(c, CH_REMIND)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("${r.icon} ${r.question}")
            .setContentText(when {
                r.kind == "meal_ask" -> "いる人は押さなくてOK。いらない・遅れるときだけ押してください"
                r.answers.isNotEmpty() -> "ボタンで答えると、家族に伝わります"
                else -> "おうち伝言板のくり返し"
            })
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppIntent(c, 3))
        if (r.kind == "meal_ask") {
            b.addAction(0, "🙅 いらない", ActionReceiver.mealIntent(c, "nomeal", r.id))
            b.addAction(0, "🌙 遅くなる", ActionReceiver.mealIntent(c, "late", r.id))
        } else {
            r.answers.forEachIndexed { i, a -> b.addAction(0, a, ActionReceiver.answerIntent(c, r, a, i)) }
        }
        show(c, routineNotifId(r.id), b.build())
    }

    fun routineNotifId(id: Long): Int = 500 + (id % 400).toInt()

    /** 前の日の夜に「明日の予定」 */
    fun tomorrowEvents(c: Context, list: List<String>) {
        if (list.isEmpty()) return
        val text = list.joinToString("\n")
        val n = NotificationCompat.Builder(c, CH_REMIND)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("📅 明日の予定（${list.size}件）")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(c, 4))
            .build()
        show(c, 900, n)
    }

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
