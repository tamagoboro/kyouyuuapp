package com.aoi.kyouyuu

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** くり返しのお知らせと「明日の予定」を、決まった時刻に端末で出す */
object Alarms {
    private const val EVENT_HOUR = 20

    private fun pi(c: Context): PendingIntent =
        PendingIntent.getBroadcast(
            c, 70, Intent(c, AlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun toMs(t: LocalDateTime): Long = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun schedule(c: Context, feed: Feed? = null) {
        val app = c.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val f = feed ?: Repo.cachedFeed(app)
        if (f == null || Prefs.token(app) == null) {
            am.cancel(pi(app))
            return
        }
        val now = LocalDateTime.now()
        val today = LocalDate.now()
        var next: LocalDateTime? = null
        fun consider(t: LocalDateTime) {
            val n = next
            if (t.isAfter(now) && (n == null || t.isBefore(n))) next = t
        }

        for (r in f.routines) {
            for (off in 0..7) {
                val d = today.plusDays(off.toLong())
                if (!r.onDay(d.dayOfWeek)) continue
                val t = d.atTime(r.hour.coerceIn(0, 23), r.minute.coerceIn(0, 59))
                if (t.isAfter(now)) { consider(t); break }
            }
        }
        if (Prefs.eventReminder(app) && (f.events.isNotEmpty() || GCal.enabled(app))) {
            val t = today.atTime(EVENT_HOUR, 0)
            consider(if (t.isAfter(now)) t else t.plusDays(1))
        }

        val at = next
        if (at == null) {
            am.cancel(pi(app))
            return
        }
        val ms = toMs(at)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi(app))
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi(app))
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi(app))
        }
    }

    private fun wasFired(c: Context, key: String): Boolean = Prefs.firedKey(c).split(",").contains(key)
    private fun markFired(c: Context, key: String) {
        val list = Prefs.firedKey(c).split(",").filter { it.isNotEmpty() }.takeLast(60) + key
        Prefs.setFiredKey(c, list.joinToString(","))
    }

    /** アラームが鳴ったとき：今の時刻に当たるものを全部出す */
    fun fire(c: Context, f: Feed) {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        for (r in f.routines) {
            if (!r.onDay(today.dayOfWeek)) continue
            val t = today.atTime(r.hour.coerceIn(0, 23), r.minute.coerceIn(0, 59))
            val diff = java.time.Duration.between(t, now).toMinutes()
            if (diff < -1 || diff > 30) continue
            val key = "r${r.id}@$today"
            if (wasFired(c, key)) continue
            markFired(c, key)
            if (r.kind == "meal_ask" && f.meals[f.me] != null) continue // もう答えてある
            Notifier.routine(c, r)
        }
        if (Prefs.eventReminder(c) && now.hour == EVENT_HOUR && now.minute < 30) {
            val key = "ev@$today"
            if (!wasFired(c, key)) {
                markFired(c, key)
                val tomorrow = today.plusDays(1)
                val list = GCal.merged(c, f).filter { it.date == tomorrow }
                    .map { (if (it.time != null) it.time + " " else "") + it.title + if (it.family == null) "（自分のカレンダー）" else "" }
                Notifier.tomorrowEvents(c, list)
            }
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(7_000) { Repo.refresh(app) } // 最新の予定・くり返しにしてから出す
                Repo.cachedFeed(app)?.let { Alarms.fire(app, it) }
                Alarms.schedule(app)
            } finally {
                pending.finish()
            }
        }
    }
}
