package com.aoi.kyouyuu

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.widget.RemoteViews

class FamilyWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
    }

    override fun onEnabled(context: Context) {
        if (Prefs.token(context) != null) RefreshWorker.schedule(context)
    }

    companion object {
        private val lineIds = intArrayOf(R.id.line1, R.id.line2, R.id.line3)

        fun updateAll(c: Context) = Widgets.updateAll(c)

        fun render(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, FamilyWidget::class.java))
            if (ids.isNotEmpty()) render(c, m, ids)
        }

        private fun render(c: Context, manager: AppWidgetManager, ids: IntArray) {
            val v = RemoteViews(c.packageName, R.layout.widget)
            val loggedIn = Prefs.token(c) != null
            val f = if (loggedIn) Repo.cachedFeed(c) else null

            v.setTextViewText(R.id.title, if (loggedIn) "🏠 " + (f?.groupName ?: Prefs.groupName(c)) else "🏠 おうち伝言板")
            v.setOnClickPendingIntent(R.id.root, Notifier.openAppIntent(c, 2))
            v.setOnClickPendingIntent(R.id.btn_refresh, ActionReceiver.refreshIntent(c))
            v.setViewVisibility(R.id.buttons, if (loggedIn) View.VISIBLE else View.GONE)

            val presets = f?.presets ?: Kinds.defaultPresets
            val p1 = presets.getOrNull(0) ?: Kinds.defaultPresets[0]
            val p2 = presets.getOrNull(1)
            v.setTextViewText(R.id.btn_home, "${p1.emoji} ${p1.label}")
            v.setOnClickPendingIntent(R.id.btn_home, ActionReceiver.postIntent(c, p1, 10))
            if (p2 != null) {
                v.setViewVisibility(R.id.btn_nomeal, View.VISIBLE)
                v.setTextViewText(R.id.btn_nomeal, "${p2.emoji} ${p2.label}")
                v.setOnClickPendingIntent(R.id.btn_nomeal, ActionReceiver.postIntent(c, p2, 11))
            } else {
                v.setViewVisibility(R.id.btn_nomeal, View.GONE)
            }

            // 今どこ
            val people = f?.members?.filter { !it.status.isNullOrBlank() }
                ?.joinToString("  ") { it.name + " " + it.status } ?: ""
            v.setViewVisibility(R.id.people, if (people.isEmpty()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.people, people)

            // ピン留めを先頭、その後に新しい順
            val msgs = f?.messages?.sortedWith(compareByDescending<Message> { it.pinned }.thenByDescending { it.id })
                ?.take(3) ?: emptyList()
            for ((i, id) in lineIds.withIndex()) {
                val m = msgs.getOrNull(i)
                if (m == null) {
                    if (i == 0) {
                        v.setViewVisibility(id, View.VISIBLE)
                        v.setTextViewText(id, if (loggedIn) "まだ伝言はありません" else "タップしてアプリで家族に参加してください")
                    } else {
                        v.setViewVisibility(id, View.GONE)
                    }
                } else {
                    v.setViewVisibility(id, View.VISIBLE)
                    val acks = if (m.reactions.isNotEmpty()) "  " + m.reactions.joinToString("") { it.r } else ""
                    val pin = if (m.pinned) "📌" else ""
                    v.setTextViewText(id, "$pin${m.icon} ${f!!.nameOf(m.memberId)}：${m.body}  ${TimeFmt.short(m.at)}$acks")
                }
            }

            // 買い物・ご飯
            val info = if (f == null) "" else buildList {
                val open = f.openItems.size
                if (open > 0) add("🛒 未購入$open")
                val no = f.members.count { f.meals[it.id] == "no" }
                val late = f.members.count { f.meals[it.id] == "late" }
                if (no + late > 0) add("🍚 ${f.members.size - no}人分" + (if (no > 0) "（いらない$no）" else "") +
                    (if (late > 0) "（遅れ$late）" else ""))
                f.upcomingEvents().firstOrNull()?.let { (d, e) ->
                    if (!d.isAfter(f.today.plusDays(1))) add("📅 " + (if (d == f.today) "今日" else "明日") + " " + e.title)
                }
            }.joinToString("  ")
            v.setViewVisibility(R.id.info, if (info.isEmpty()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.info, info)

            val status = Prefs.widgetStatus(c)
                ?: Prefs.updatedAt(c).takeIf { it > 0 }?.let { "更新 " + TimeFmt.short(it) }
                ?: ""
            v.setTextViewText(R.id.status, status)

            for (id in ids) manager.updateAppWidget(id, v)
        }
    }
}
