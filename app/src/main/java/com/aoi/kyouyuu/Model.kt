package com.aoi.kyouyuu

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class Member(val id: String, val name: String)

data class Message(
    val id: Long,
    val memberId: String?,
    val kind: String,
    val body: String,
    val at: Long,
    val acks: List<String>,
)

data class Feed(
    val groupName: String,
    val inviteCode: String,
    val channel: String,
    val me: String,
    val members: List<Member>,
    val messages: List<Message>,
) {
    fun nameOf(id: String?): String =
        members.firstOrNull { it.id == id }?.name ?: "（抜けた人）"

    fun ackNames(m: Message): List<String> = m.acks.map { nameOf(it) }

    companion object {
        fun parse(raw: String): Feed {
            val o = JSONObject(raw)
            val g = o.getJSONObject("group")
            val ms = o.optJSONArray("members")
            val members = ArrayList<Member>()
            if (ms != null) for (i in 0 until ms.length()) {
                val m = ms.getJSONObject(i)
                members.add(Member(m.getString("id"), m.optString("name")))
            }
            val arr = o.optJSONArray("messages")
            val messages = ArrayList<Message>()
            if (arr != null) for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val a = m.optJSONArray("acks")
                val acks = ArrayList<String>()
                if (a != null) for (j in 0 until a.length()) acks.add(a.getString(j))
                messages.add(
                    Message(
                        id = m.getLong("id"),
                        memberId = if (m.isNull("member_id")) null else m.getString("member_id"),
                        kind = m.optString("kind", "text"),
                        body = m.optString("body"),
                        at = m.optLong("at"),
                        acks = acks,
                    )
                )
            }
            return Feed(
                groupName = g.optString("name"),
                inviteCode = g.optString("invite_code"),
                channel = g.optString("channel"),
                me = o.optString("me"),
                members = members,
                messages = messages,
            )
        }
    }
}

data class Preset(val kind: String, val emoji: String, val label: String)

object Kinds {
    val presets = listOf(
        Preset("home", "🏠", "今から帰る"),
        Preset("meal", "🍚", "ご飯いる"),
        Preset("nomeal", "🙅", "ご飯いらない"),
        Preset("late", "🌙", "遅くなる"),
    )

    fun emoji(kind: String): String = when (kind) {
        "home" -> "🏠"
        "meal" -> "🍚"
        "nomeal" -> "🙅"
        "late" -> "🌙"
        "buy" -> "🛒"
        else -> "💬"
    }

    fun label(kind: String): String? = presets.firstOrNull { it.kind == kind }?.label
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
}

fun formatInvite(code: String): String =
    if (code.length == 8) code.substring(0, 4) + "-" + code.substring(4) else code
