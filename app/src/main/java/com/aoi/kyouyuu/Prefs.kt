package com.aoi.kyouyuu

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("kyouyuu", Context.MODE_PRIVATE)

    fun token(c: Context): String? = sp(c).getString("token", null)
    fun channel(c: Context): String? = sp(c).getString("channel", null)
    fun memberId(c: Context): String? = sp(c).getString("member_id", null)
    fun groupName(c: Context): String = sp(c).getString("group_name", "") ?: ""

    fun saveSession(c: Context, o: JSONObject) {
        sp(c).edit()
            .putString("token", o.getString("token"))
            .putString("member_id", o.optString("member_id"))
            .putString("channel", o.optString("channel"))
            .putString("group_name", o.optString("group_name"))
            .remove("feed")
            .putLong("last_notified", 0L)
            .putLong("last_nudge", 0L)
            .apply()
    }

    fun clearSession(c: Context) {
        sp(c).edit()
            .remove("token").remove("member_id").remove("channel")
            .remove("group_name").remove("feed").remove("last_notified")
            .apply()
    }

    fun feedJson(c: Context): String? = sp(c).getString("feed", null)
    fun setFeedJson(c: Context, raw: String, channel: String, groupName: String) {
        sp(c).edit().putString("feed", raw).putString("channel", channel)
            .putString("group_name", groupName).putLong("updated_at", System.currentTimeMillis()).apply()
    }
    fun updatedAt(c: Context): Long = sp(c).getLong("updated_at", 0L)

    fun lastNotified(c: Context): Long = sp(c).getLong("last_notified", 0L)
    fun setLastNotified(c: Context, id: Long) = sp(c).edit().putLong("last_notified", id).apply()

    fun lastNudge(c: Context): Long = sp(c).getLong("last_nudge", 0L)
    fun setLastNudge(c: Context, v: Long) = sp(c).edit().putLong("last_nudge", v).apply()

    fun eventReminder(c: Context): Boolean = sp(c).getBoolean("event_reminder", true)
    fun setEventReminder(c: Context, v: Boolean) = sp(c).edit().putBoolean("event_reminder", v).apply()

    /** その日にもう出したお知らせ（"routineId@yyyy-mm-dd"） */
    fun firedKey(c: Context): String = sp(c).getString("fired", "") ?: ""
    fun setFiredKey(c: Context, v: String) = sp(c).edit().putString("fired", v).apply()

    fun gcalIds(c: Context): Set<Long> =
        (sp(c).getString("gcal_ids", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }.toSet()
    fun setGcalIds(c: Context, ids: Set<Long>) = sp(c).edit().putString("gcal_ids", ids.joinToString(",")).apply()

    fun lastSeenMsg(c: Context): Long = sp(c).getLong("last_seen_msg", 0L)
    fun setLastSeenMsg(c: Context, v: Long) = sp(c).edit().putLong("last_seen_msg", v).apply()

    fun onboarded(c: Context): Boolean = sp(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context, v: Boolean) = sp(c).edit().putBoolean("onboarded", v).apply()
    fun joinedByCode(c: Context): Boolean = sp(c).getBoolean("joined_by_code", false)
    fun setJoinedByCode(c: Context, v: Boolean) = sp(c).edit().putBoolean("joined_by_code", v).apply()

    /** 買い物で入れたことのある名前と回数（候補用） */
    fun itemHistory(c: Context): Map<String, Int> {
        val o = try { JSONObject(sp(c).getString("item_hist", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        return o.keys().asSequence().associateWith { o.optInt(it) }
    }
    fun addItemHistory(c: Context, names: List<String>) {
        val m = itemHistory(c).toMutableMap()
        names.forEach { m[it] = (m[it] ?: 0) + 1 }
        val top = m.entries.sortedByDescending { it.value }.take(60)
        val o = JSONObject(); top.forEach { o.put(it.key, it.value) }
        sp(c).edit().putString("item_hist", o.toString()).apply()
    }

    fun alwaysOn(c: Context): Boolean = sp(c).getBoolean("always_on", true)
    fun setAlwaysOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("always_on", v).apply()

    fun widgetStatus(c: Context): String? = sp(c).getString("widget_status", null)
    fun setWidgetStatus(c: Context, s: String?) = sp(c).edit().putString("widget_status", s).apply()
}
