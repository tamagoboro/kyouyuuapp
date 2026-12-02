package com.aoi.kyouyuu

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class DeviceCalendar(val id: Long, val name: String, val account: String, val color: Int, val isGoogle: Boolean)

/** 予定タブに並べる1件（家族の予定 or Googleカレンダー） */
data class CalEntry(
    val date: LocalDate,
    val time: String?,
    val title: String,
    val sub: String,
    val color: Int?,
    val family: Event?,
)

/** スマホに同期されているGoogleカレンダーを読む（この端末だけで表示。家族には送らない） */
object GCal {
    fun hasPermission(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun enabled(c: Context): Boolean = hasPermission(c) && Prefs.gcalIds(c).isNotEmpty()

    fun calendars(c: Context): List<DeviceCalendar> {
        if (!hasPermission(c)) return emptyList()
        val out = ArrayList<DeviceCalendar>()
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
        )
        try {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val type = cur.getString(3) ?: ""
                    out.add(
                        DeviceCalendar(
                            id = cur.getLong(0),
                            name = cur.getString(1) ?: "（名前なし）",
                            account = cur.getString(2) ?: "",
                            color = cur.getInt(4),
                            isGoogle = type == "com.google",
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            return emptyList()
        }
        return out.sortedWith(compareBy({ !it.isGoogle }, { it.account }, { it.name }))
    }

    private val hm = DateTimeFormatter.ofPattern("H:mm")

    /** 今日から days 日先までの予定 */
    fun entries(c: Context, from: LocalDate, days: Long = 60): List<CalEntry> {
        if (!hasPermission(c)) return emptyList()
        val ids = Prefs.gcalIds(c)
        if (ids.isEmpty()) return emptyList()
        val zone = ZoneId.systemDefault()
        val begin = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = from.plusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, begin)
            ContentUris.appendId(it, end)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val sel = CalendarContract.Instances.CALENDAR_ID + " IN (" + ids.joinToString(",") { "?" } + ")"
        val args = ids.map { it.toString() }.toTypedArray()
        val out = ArrayList<CalEntry>()
        try {
            c.contentResolver.query(uri, proj, sel, args, CalendarContract.Instances.BEGIN + " ASC")?.use { cur ->
                while (cur.moveToNext() && out.size < 300) {
                    val start = cur.getLong(1)
                    val allDay = cur.getInt(2) == 1
                    val (date, time) = if (allDay) {
                        Instant.ofEpochMilli(start).atZone(ZoneOffset.UTC).toLocalDate() to null
                    } else {
                        val z = Instant.ofEpochMilli(start).atZone(zone)
                        z.toLocalDate() to z.toLocalTime().format(hm)
                    }
                    if (date.isBefore(from)) continue
                    val loc = cur.getString(6)?.takeIf { it.isNotBlank() }
                    out.add(
                        CalEntry(
                            date = date,
                            time = time,
                            title = cur.getString(0)?.takeIf { it.isNotBlank() } ?: "（タイトルなし）",
                            sub = (cur.getString(5) ?: "Googleカレンダー") + (loc?.let { " ・ $it" } ?: ""),
                            color = cur.getInt(4),
                            family = null,
                        )
                    )
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    /** 家族の予定とGoogleカレンダーをまぜて日付順に */
    fun merged(c: Context, f: Feed): List<CalEntry> {
        val fam = f.upcomingEvents().map { (d, e) ->
            CalEntry(d, e.time, (if (e.yearly) "🎂 " else "") + e.title,
                "${f.nameOf(e.by)} が追加" + if (e.yearly) "・毎年" else "", null, e)
        }
        return (fam + entries(c, f.today)).sortedWith(compareBy({ it.date }, { it.time ?: "" }))
    }
}
