package org.glasshouse.android

import android.app.PendingIntent
import android.app.TaskStackBuilder
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.edit

/**
 * A home screen widget that opens one TV's remote: the one chosen when the
 * widget was placed. If that TV is gone, or none was chosen, it opens the
 * list instead; the TV can be changed by reconfiguring the widget from the
 * launcher.
 */
class RemoteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val tvsById = TvStore(context).all().associateBy { it.id }
        appWidgetIds.forEach { render(context, appWidgetManager, it, tvsById) }
    }

    /** A removed widget leaves nothing behind. */
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { RemoteWidgetChoice.clear(context, it) }
    }

    companion object {
        /** Re-renders every widget after a TV is renamed or removed. */
        fun refresh(context: Context, tvs: List<Tv> = TvStore(context).all()) {
            val manager = AppWidgetManager.getInstance(context)
            val appWidgetIds = manager.getAppWidgetIds(ComponentName(context, RemoteWidgetProvider::class.java))
            if (appWidgetIds.isEmpty()) return
            val tvsById = tvs.associateBy { it.id }
            appWidgetIds.forEach { render(context, manager, it, tvsById) }
        }

        /** Renders one widget, once its TV has been chosen or changed. */
        fun update(context: Context, appWidgetId: Int) {
            val tv = RemoteWidgetChoice.tv(context, appWidgetId)
            val tvsById = if (tv != null) mapOf(tv.id to tv) else emptyMap()
            render(context, AppWidgetManager.getInstance(context), appWidgetId, tvsById)
        }

        private fun render(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            tvsById: Map<String, Tv>,
        ) {
            val tv = RemoteWidgetChoice.tvId(context, appWidgetId)?.let { tvsById[it] }
            val views = RemoteViews(context.packageName, R.layout.widget_remote)
            views.setContentDescription(
                R.id.widget_root,
                tv?.let { context.getString(R.string.tv_remote_named, it.name) },
            )
            views.setOnClickPendingIntent(R.id.widget_root, click(context, appWidgetId, tv))
            manager.updateAppWidget(appWidgetId, views)
        }

        /**
         * Each widget gets its own request code, so two widgets on different
         * TVs do not share, and overwrite, one PendingIntent.
         */
        private fun click(context: Context, appWidgetId: Int, tv: Tv?): PendingIntent {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            // No TV chosen, or the chosen one is gone: open the list instead.
            if (tv == null) {
                return PendingIntent.getActivity(
                    context,
                    appWidgetId,
                    Intent(context, MainActivity::class.java),
                    flags,
                )
            }
            val remote = Intent(context, DashboardActivity::class.java)
                .putExtra(DashboardActivity.EXTRA_TV_ID, tv.id)
                .putExtra(DashboardActivity.EXTRA_REMOTE, true)
            // The widget's own stack, so Back goes to the list as the dashboard's does.
            return TaskStackBuilder.create(context)
                .addParentStack(DashboardActivity::class.java)
                .addNextIntent(remote)
                .getPendingIntent(appWidgetId, flags)
        }
    }
}

/** Which saved TV each home screen widget opens, by app widget id. */
object RemoteWidgetChoice {

    private const val PREFS = "remote_widget"

    fun tvId(context: Context, appWidgetId: Int): String? =
        prefs(context).getString("tv_$appWidgetId", null)

    fun tv(context: Context, appWidgetId: Int): Tv? =
        tvId(context, appWidgetId)?.let { TvStore(context).get(it) }

    fun set(context: Context, appWidgetId: Int, tv: Tv) {
        prefs(context).edit { putString("tv_$appWidgetId", tv.id) }
    }

    fun clear(context: Context, appWidgetId: Int) {
        prefs(context).edit { remove("tv_$appWidgetId") }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
