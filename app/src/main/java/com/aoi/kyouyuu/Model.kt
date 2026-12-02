package com.aoi.kyouyuu

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class Member(val id: String, val name: String, val status: String?, val statusAt: Long)

data class Reaction(val memberId: String, val r: String)

data class Message(
    val id: Long,
    val memberId: String?,
    val kind: String,
    val body: String,
    val emoji: String?,
    val at: Long,
    val acks: List<String>,
    val reactions: List<Reaction> = emptyList(),
    val options: List<String> = emptyList(),
    val votes: Map<String, Int> = emptyMap(),
    val pinned: Boolean = false,
    val nudgedAt: Long = 0,
    val hasPhoto: Boolean = false,
) {
    val icon: String get() = emoji ?: Kinds.emoji(kind)
    fun reactionOf(member: String): String? = reactions.firstOrNull { it.memberId == member }?.r
}

data class Item(val id: Long, val name: String, val addedBy: String?, val doneBy: String?, val doneAt: Long) {
    val done: Boolean get() = doneAt > 0
}

data class Event(
    val id: Long, val day: LocalDate, val time: String?, val title: String, val yearly: Boolean, val by: String?,
) {
    /** 次にくる日（毎年の予定は今年か来年の日付） */
    fun nextDate(today: LocalDate): LocalDate {
        if (!yearly) return day
        var d = safeDate(today.year, day.monthValue, day.dayOfMonth)
        if (d.isBefore(today)) d = safeDate(today.year + 1, day.monthValue, day.dayOfMonth)
        return d
    }

    private fun safeDate(y: Int, m: Int, dd: Int): LocalDate =
        try { LocalDate.of(y, m, dd) } catch (e: Exception) { LocalDate.of(y, m, 28) }
}

data class Routine(val id: Long, val hhmm: String, val days: Int, val kind: String, val body: String) {
    /** 「質問|答え1|答え2」の形で答えボタンを持てる */
    val question: String get() = body.substringBefore("|").trim()
    val answers: List<String> get() = body.split("|").drop(1).map { it.trim() }.filter { it.isNotEmpty() }.take(3)
    val icon: String get() = when {
        kind == "meal_ask" -> "🍚"
        answers.isNotEmpty() -> "❓"
        else -> "⏰"
    }
    val hour: Int get() = hhmm.substringBefore(":").toIntOrNull() ?: 7
    val minute: Int get() = hhmm.substringAfter(":").toIntOrNull() ?: 0
    fun onDay(d: DayOfWeek): Boolean = ((days shr (d.value - 1)) and 1) == 1
    fun daysLabel(): String {
        if ((days and 127) == 127) return "毎日"
        if ((days and 127) == 31) return "平日"
        if ((days and 127) == 96) return "土日"
        val names = listOf("月", "火", "水", "木", "金", "土", "日")
        return names.filterIndexed { i, _ -> ((days shr i) and 1) == 1 }.joinToString("")
    }
}

data class Preset(val kind: String, val emoji: String, val label: String) {
    fun toJson(): JSONObject = JSONObject().put("kind", kind).put("emoji", emoji).put("label", label)
}

data class Feed(
    val groupName: String,
    val inviteCode: String,
    val channel: String,
    val me: String,
    val today: LocalDate,
    val members: List<Member>,
    val messages: List<Message>,
    val presets: List<Preset>,
    val items: List<Item>,
    val meals: Map<String, String>,
    val events: List<Event>,
    val routines: List<Routine>,
) {
    fun nameOf(id: String?): String =
        members.firstOrNull { it.id == id }?.name ?: "（抜けた人）"

    val myName: String get() = nameOf(me)
    val openItems: List<Item> get() = items.filter { !it.done }

    fun upcomingEvents(): List<Pair<LocalDate, Event>> =
        events.map { it.nextDate(today) to it }.filter { !it.first.isBefore(today) }
            .sortedWith(compareBy({ it.first }, { it.second.time ?: "" }))

    companion object {
        private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k)

        fun parse(raw: String): Feed {
            val o = JSONObject(raw)
            val g = o.getJSONObject("group")

            val members = ArrayList<Member>()
            o.optJSONArray("members")?.forEachObj { m ->
                members.add(Member(m.getString("id"), m.optString("name"), m.str("status"), m.optLong("status_at")))
            }

            val messages = ArrayList<Message>()
            o.optJSONArray("messages")?.forEachObj { m ->
                val acks = ArrayList<String>()
                m.optJSONArray("acks")?.let { a -> for (j in 0 until a.length()) acks.add(a.getString(j)) }
                val reactions = ArrayList<Reaction>()
                m.optJSONArray("reactions")?.forEachObj { r -> reactions.add(Reaction(r.getString("m"), r.optString("r", "👍"))) }
                if (reactions.isEmpty()) acks.forEach { reactions.add(Reaction(it, "👍")) }
                val options = ArrayList<String>()
                m.optJSONArray("options")?.let { a -> for (j in 0 until a.length()) options.add(a.getString(j)) }
                val votes = HashMap<String, Int>()
                m.optJSONArray("votes")?.forEachObj { v -> votes[v.getString("m")] = v.optInt("i") }
                messages.add(
                    Message(
                        id = m.getLong("id"),
                        memberId = m.str("member_id"),
                        kind = m.optString("kind", "text"),
                        body = m.optString("body"),
                        emoji = m.str("emoji")?.takeIf { it.isNotBlank() },
                        at = m.optLong("at"),
                        acks = acks,
                        reactions = reactions,
                        options = options,
                        votes = votes,
                        pinned = m.optBoolean("pinned", false),
                        nudgedAt = if (m.isNull("nudged_at")) 0L else m.optLong("nudged_at"),
                        hasPhoto = m.optBoolean("has_photo", false),
                    )
                )
            }

            val presets = ArrayList<Preset>()
            g.optJSONArray("presets")?.forEachObj { p ->
                presets.add(Preset(p.optString("kind", "text"), p.optString("emoji", "💬"), p.optString("label")))
            }
            if (presets.isEmpty() || presets == Kinds.oldDefaultPresets) {
                presets.clear(); presets.addAll(Kinds.defaultPresets)
            }

            val items = ArrayList<Item>()
            o.optJSONArray("items")?.forEachObj { i ->
                items.add(Item(i.getLong("id"), i.optString("name"), i.str("added_by"), i.str("done_by"),
                    if (i.isNull("done_at")) 0L else i.optLong("done_at")))
            }

            val meals = HashMap<String, String>()
            o.optJSONArray("meals")?.forEachObj { ml -> meals[ml.getString("m")] = ml.optString("s") }

            val events = ArrayList<Event>()
            o.optJSONArray("events")?.forEachObj { e ->
                val d = try { LocalDate.parse(e.optString("day")) } catch (x: Exception) { null }
                if (d != null) events.add(Event(e.getLong("id"), d, e.str("time"), e.optString("title"),
                    e.optBoolean("yearly", false), e.str("by")))
            }

            val routines = ArrayList<Routine>()
            o.optJSONArray("routines")?.forEachObj { r ->
                routines.add(Routine(r.getLong("id"), r.optString("hhmm"), r.optInt("days", 127),
                    r.optString("kind", "text"), r.optString("body")))
            }

            val today = try { LocalDate.parse(o.optString("today")) } catch (e: Exception) { LocalDate.now() }

            return Feed(
                groupName = g.optString("name"),
                inviteCode = g.optString("invite_code"),
                channel = g.optString("channel"),
                me = o.optString("me"),
                today = today,
                members = members,
                messages = messages,
                presets = presets,
                items = items,
                meals = meals,
                events = events,
                routines = routines,
            )
        }
    }
}

inline fun JSONArray.forEachObj(block: (JSONObject) -> Unit) {
    for (i in 0 until length()) optJSONObject(i)?.let(block)
}

object Kinds {
    val defaultPresets = listOf(
        Preset("home", "🏠", "今から帰る"),
        Preset("nomeal", "🙅", "ご飯いらない"),
        Preset("late", "🌙", "遅くなる"),
    )

    /** 前の版の初期ボタン（「ご飯いる」入り）。これのままなら新しい初期ボタンに置きかえる */
    val oldDefaultPresets = listOf(
        Preset("home", "🏠", "今から帰る"),
        Preset("meal", "🍚", "ご飯いる"),
        Preset("nomeal", "🙅", "ご飯いらない"),
        Preset("late", "🌙", "遅くなる"),
    )

    /** 返事ボタン */
    val reactions = listOf("👍" to "了解", "🙆" to "OK", "🙅" to "無理", "⏰" to "あとで")

    /** 今どこボタン */
    val statuses = listOf("🏠家", "🏫学校", "💼仕事", "🚶外出中", "🚃帰宅中", "🚃移動中", "📍その他の場所", "🛒買い物中", "😴寝てる")

    fun emoji(kind: String): String = when (kind) {
        "home" -> "🏠"
        "meal" -> "🍚"
        "nomeal" -> "🙅"
        "late" -> "🌙"
        "buy" -> "🛒"
        "shop" -> "🛒"
        "photo" -> "📷"
        "poll" -> "🗳"
        "sos" -> "🆘"
        else -> "💬"
    }

    /** 何も言っていない人は「いる」 */
    fun mealLabel(s: String?): String = when (s) {
        "no" -> "🙅 いらない"
        "late" -> "🌙 遅れて食べる"
        else -> "🍚 いる"
    }
}

object TimeFmt {
    fun short(ms: Long): String {
        if (ms <= 0) return ""
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        val sameDay = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "H:mm" else "M/d H:mm"
        return SimpleDateFormat(pattern, Locale.JAPAN).format(Date(ms))
    }

    /**
     * 打った時刻を "HH:mm" にそろえる。1800 / 18 / 730 / 18:00 / 18時30分 / １８００ / 18.30 などに対応。
     * 時刻として読めなければ null
     */
    fun normalizeHm(input: String): String? {
        val half = input.trim().map { ch -> if (ch in '０'..'９') '0' + (ch - '０') else ch }.joinToString("")
            .replace('：', ':').replace("時半", ":30").replace("時", ":").replace("分", "")
            .replace('.', ':').replace(' ', ':').trimEnd(':')
        if (half.isEmpty()) return null
        val (h, m) = if (half.contains(':')) {
            val p = half.split(':')
            if (p.size != 2) return null
            (p[0].toIntOrNull() ?: return null) to (if (p[1].isEmpty()) 0 else p[1].toIntOrNull() ?: return null)
        } else {
            if (!half.all { it.isDigit() }) return null
            when (half.length) {
                1, 2 -> half.toInt() to 0
                3 -> half.substring(0, 1).toInt() to half.substring(1).toInt()
                4 -> half.substring(0, 2).toInt() to half.substring(2).toInt()
                else -> return null
            }
        }
        if (h !in 0..23 || m !in 0..59) return null
        return "%02d:%02d".format(java.util.Locale.US, h, m)
    }

    private val week = listOf("月", "火", "水", "木", "金", "土", "日")

    fun day(d: LocalDate, today: LocalDate): String {
        val base = "${d.monthValue}/${d.dayOfMonth}（${week[d.dayOfWeek.value - 1]}）"
        return when (d) {
            today -> "今日 $base"
            today.plusDays(1) -> "明日 $base"
            else -> base
        }
    }
}

fun formatInvite(code: String): String =
    if (code.length == 8) code.substring(0, 4) + "-" + code.substring(4) else code
