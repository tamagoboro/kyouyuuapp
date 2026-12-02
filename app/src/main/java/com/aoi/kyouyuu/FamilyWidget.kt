package com.aoi.kyouyuu

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.compose.ui.graphics.toArgb

/** 大きいウィジェット：家族の今どこ・伝言の一覧（スクロール）・書く・定型ボタン3つ */
class FamilyWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
    }

    override fun onEnabled(context: Context) {
        if (Prefs.token(context) != null) RefreshWorker.schedule(context)
    }

    companion object {
        fun updateAll(c: Context) = Widgets.updateAll(c)

        fun render(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, FamilyWidget::class.java))
            if (ids.isNotEmpty()) render(c, m, ids)
        }

        /** 名前を人ごとの色・太字にする */
        fun SpannableStringBuilder.appendName(id: String?, name: String): SpannableStringBuilder {
            val start = length
            append(name)
            setSpan(ForegroundColorSpan(MemberLook.color(id).toArgb()), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return this
        }

        fun peopleText(f: Feed): CharSequence {
            val sb = SpannableStringBuilder()
            f.members.forEachIndexed { i, mb ->
                if (i > 0) sb.append("　")
                sb.appendName(mb.id, mb.name)
                sb.append(" ").append(mb.status ?: "—")
                if (mb.status != null && mb.statusAt > 0) sb.append(" ").append(TimeFmt.short(mb.statusAt))
            }
            return sb
        }

        private fun render(c: Context, manager: AppWidgetManager, ids: IntArray) {
            val loggedIn = Prefs.token(c) != null
            val f = if (loggedIn) Repo.cachedFeed(c) else null
            for (id in ids) {
                val v = RemoteViews(c.packageName, R.layout.widget)
                v.setTextViewText(R.id.title, if (loggedIn) "🏠 " + (f?.groupName ?: Prefs.groupName(c)) else "🏠 おうち伝言板")
                v.setOnClickPendingIntent(R.id.title, Notifier.openAppIntent(c, 2))
                v.setOnClickPendingIntent(R.id.people, Notifier.openAppIntent(c, 2))
                v.setOnClickPendingIntent(R.id.btn_refresh, ActionReceiver.refreshIntent(c))
                v.setOnClickPendingIntent(R.id.btn_write, QuickActivity.writeIntent(c))
                v.setViewVisibility(R.id.buttons, if (loggedIn) View.VISIBLE else View.GONE)
                v.setViewVisibility(R.id.btn_write, if (loggedIn) View.VISIBLE else View.GONE)

                // 今どこ
                if (f != null && f.members.isNotEmpty()) {
                    v.setViewVisibility(R.id.people, View.VISIBLE)
                    v.setTextViewText(R.id.people, peopleText(f))
                } else {
                    v.setViewVisibility(R.id.people, View.GONE)
                }

                // 伝言の一覧（スクロールできる）
                val svc = Intent(c, WidgetListService::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
                @Suppress("DEPRECATION")
                v.setRemoteAdapter(R.id.list, svc)
                v.setEmptyView(R.id.list, R.id.empty)
                v.setTextViewText(R.id.empty, if (loggedIn) "まだ伝言はありません" else "タップしてアプリで家族に参加してください")
                v.setOnClickPendingIntent(R.id.empty, Notifier.openAppIntent(c, 2))
                v.setPendingIntentTemplate(R.id.list, QuickActivity.messageTemplate(c))

                // 定型ボタン（1〜3番目）
                val presets = f?.presets ?: Kinds.defaultPresets
                val slots = listOf(R.id.btn_home, R.id.btn_nomeal, R.id.btn_p3)
                slots.forEachIndexed { i, slot ->
                    val p = presets.getOrNull(i)
                    if (p == null) {
                        v.setViewVisibility(slot, View.GONE)
                    } else {
                        v.setViewVisibility(slot, View.VISIBLE)
                        v.setTextViewText(slot, "${p.emoji} ${p.label}")
                        v.setOnClickPendingIntent(slot, ActionReceiver.postIntent(c, p, 10 + i))
                    }
                }

                // 買い物・ご飯・予定
                val info = if (f == null) "" else buildList {
                    val open = f.openItems
                    if (open.isNotEmpty()) add("🛒 " + open.take(3).joinToString("・") { it.name } + if (open.size > 3) " ほか${open.size - 3}" else "")
                    val no = f.members.count { f.meals[it.id] == "no" }
                    val late = f.members.count { f.meals[it.id] == "late" }
                    if (no + late > 0) add("🍚 ${f.members.size - no}人分" + (if (late > 0) "（遅れ$late）" else ""))
                    f.upcomingEvents().firstOrNull()?.let { (d, e) ->
                        if (!d.isAfter(f.today.plusDays(1))) add("📅 " + (if (d == f.today) "今日" else "明日") + " " + e.title)
                    }
                }.joinToString("  ")
                v.setViewVisibility(R.id.info, if (info.isEmpty()) View.GONE else View.VISIBLE)
                v.setTextViewText(R.id.info, info)
                v.setOnClickPendingIntent(R.id.info, Notifier.openAppIntent(c, 2))

                val status = Prefs.widgetStatus(c)
                    ?: Prefs.updatedAt(c).takeIf { it > 0 }?.let { "更新 " + TimeFmt.short(it) }
                    ?: ""
                v.setTextViewText(R.id.status, status)

                manager.updateAppWidget(id, v)
            }
            @Suppress("DEPRECATION")
            manager.notifyAppWidgetViewDataChanged(ids, R.id.list)
        }
    }
}

class WidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(val c: Context) : RemoteViewsFactory {
        private var feed: Feed? = null
        private var rows: List<Message> = emptyList()

        override fun onCreate() {}
        override fun onDataSetChanged() {
            feed = if (Prefs.token(c) != null) Repo.cachedFeed(c) else null
            rows = feed?.messages?.sortedWith(compareByDescending<Message> { it.pinned }.thenByDescending { it.id })?.take(20)
                ?: emptyList()
        }
        override fun onDestroy() {}
        override fun getCount(): Int = rows.size
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = rows.getOrNull(position)?.id ?: position.toLong()
        override fun hasStableIds(): Boolean = true

        override fun getViewAt(position: Int): RemoteViews {
            val v = RemoteViews(c.packageName, R.layout.widget_row)
            val m = rows.getOrNull(position) ?: return v
            val f = feed ?: return v
            val head = SpannableStringBuilder()
            if (m.pinned) head.append("📌")
            head.append(m.icon).append(" ")
            with(FamilyWidget) { head.appendName(m.memberId, f.nameOf(m.memberId)) }
            head.append("  ").append(TimeFmt.short(m.at))
            v.setTextViewText(R.id.row_head, head)
            var body = m.body
            if (m.kind == "poll" && m.options.isNotEmpty()) body += "\n" + m.options.joinToString(" / ")
            if (m.hasPhoto) body = "📷 $body"
            v.setTextViewText(R.id.row_body, body)
            val reacts = m.reactions.groupBy { it.r }.entries.joinToString("  ") { (r, l) ->
                r + l.joinToString("・") { f.nameOf(it.memberId) }
            }
            val mine = m.memberId == f.me
            val waiting = if (mine) f.members.filter { it.id != f.me && m.reactionOf(it.id) == null }.map { it.name } else emptyList()
            val line = listOf(reacts, if (waiting.isNotEmpty()) "まだ：" + waiting.joinToString("・") else "",
                if (!mine && m.reactionOf(f.me) == null) "タップで返事" else "")
                .filter { it.isNotEmpty() }.joinToString("  ")
            v.setViewVisibility(R.id.row_react, if (line.isEmpty()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.row_react, line)
            v.setOnClickFillInIntent(R.id.row_root, Intent().putExtra(QuickActivity.EXTRA_MESSAGE, m.id))
            return v
        }
    }
}
