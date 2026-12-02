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

        fun updateAll(c: Context) {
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
            v.setOnClickPendingIntent(R.id.btn_home, ActionReceiver.postIntent(c, "home", 10))
            v.setOnClickPendingIntent(R.id.btn_nomeal, ActionReceiver.postIntent(c, "nomeal", 11))
            v.setViewVisibility(R.id.buttons, if (loggedIn) View.VISIBLE else View.GONE)

            val msgs = f?.messages?.take(3) ?: emptyList()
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
                    val acks = if (m.acks.isNotEmpty()) "  👍${m.acks.size}" else ""
                    v.setTextViewText(
                        id,
                        "${Kinds.emoji(m.kind)} ${f!!.nameOf(m.memberId)}：${m.body}  ${TimeFmt.short(m.at)}$acks"
                    )
                }
            }

            val status = Prefs.widgetStatus(c)
                ?: Prefs.updatedAt(c).takeIf { it > 0 }?.let { "更新 " + TimeFmt.short(it) }
                ?: ""
            v.setTextViewText(R.id.status, status)

            for (id in ids) manager.updateAppWidget(id, v)
        }
    }
}
