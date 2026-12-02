package com.aoi.kyouyuu

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.widget.RemoteViews

object Widgets {
    /** ホーム画面にウィジェットを置く画面を出す。出せなければ false */
    fun requestPin(c: Context, cls: Class<out AppWidgetProvider>): Boolean {
        val m = AppWidgetManager.getInstance(c)
        if (!m.isRequestPinAppWidgetSupported) return false
        return try { m.requestPinAppWidget(ComponentName(c, cls), null, null) } catch (e: Exception) { false }
    }

    fun updateAll(c: Context) {
        FamilyWidget.render(c)
        SmallWidget.render(c)
        StatusWidget.render(c)
    }

    fun ids(c: Context, cls: Class<*>): IntArray =
        AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, cls))

    /** 送れたら短く、失敗したら2回ブルッ */
    fun buzz(c: Context, ok: Boolean) {
        try {
            val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                c.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (v == null || !v.hasVibrator()) return
            val e = if (ok) VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)
            else VibrationEffect.createWaveform(longArrayOf(0, 80, 80, 80), -1)
            v.vibrate(e)
        } catch (e: Exception) {
        }
    }
}

/** 1×1：「今から帰る」だけのボタン */
class SmallWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context)

    companion object {
        fun render(c: Context) {
            val ids = Widgets.ids(c, SmallWidget::class.java)
            if (ids.isEmpty()) return
            val v = RemoteViews(c.packageName, R.layout.widget_small)
            val loggedIn = Prefs.token(c) != null
            val p = (if (loggedIn) Repo.cachedFeed(c)?.presets?.firstOrNull() else null) ?: Kinds.defaultPresets[0]
            v.setTextViewText(R.id.small_emoji, p.emoji)
            v.setTextViewText(R.id.small_label, p.label)
            if (loggedIn) v.setOnClickPendingIntent(R.id.small_root, ActionReceiver.postIntent(c, p, 12))
            else v.setOnClickPendingIntent(R.id.small_root, Notifier.openAppIntent(c, 5))
            AppWidgetManager.getInstance(c).updateAppWidget(ids, v)
        }
    }
}

/** 4×1：家族の今どこ */
class StatusWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context)

    companion object {
        fun render(c: Context) {
            val ids = Widgets.ids(c, StatusWidget::class.java)
            if (ids.isEmpty()) return
            val v = RemoteViews(c.packageName, R.layout.widget_status)
            val f = if (Prefs.token(c) != null) Repo.cachedFeed(c) else null
            val text = when {
                f == null -> "アプリで家族に参加してください"
                else -> f.members.joinToString("   ") { m -> m.name + " " + (m.status ?: "—") }
            }
            v.setTextViewText(R.id.status_text, text)
            v.setViewVisibility(R.id.status_text, View.VISIBLE)
            v.setOnClickPendingIntent(R.id.status_root, Notifier.openAppIntent(c, 6))
            v.setOnClickPendingIntent(R.id.status_refresh, ActionReceiver.refreshIntent(c))
            AppWidgetManager.getInstance(c).updateAppWidget(ids, v)
        }
    }
}
