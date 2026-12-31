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

/** A home screen widget that opens one TV's remote, or the list if that TV is gone or none was chosen. */
class RemoteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        renderAll(context, appWidgetManager, appWidgetIds)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val widgetStore = RemoteWidgetStore(context)
        appWidgetIds.forEach { widgetStore.clear(it) }
    }

    companion object {
        /** Re-renders every widget after a TV is renamed or removed. */
        fun refresh(context: Context, tvs: List<Tv> = TvStore(context).all()) {
            val tvsById = tvs.associateBy { it.id }
            RemoteWidgetStore(context).keepOnly(tvsById.keys)
            val manager = AppWidgetManager.getInstance(context)
            val appWidgetIds = manager.getAppWidgetIds(ComponentName(context, RemoteWidgetProvider::class.java))
            renderAll(context, manager, appWidgetIds, tvsById)
        }

        /** Renders one widget, once its TV has been chosen or changed. */
        fun update(context: Context, appWidgetId: Int) {
            renderAll(context, AppWidgetManager.getInstance(context), intArrayOf(appWidgetId))
        }

        private fun renderAll(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            tvsById: Map<String, Tv> = TvStore(context).all().associateBy { it.id },
        ) {
            val widgetStore = RemoteWidgetStore(context)
            appWidgetIds.forEach { render(context, manager, it, widgetStore, tvsById) }
        }

        private fun render(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            widgetStore: RemoteWidgetStore,
            tvsById: Map<String, Tv>,
        ) {
            val tvId = widgetStore.tvId(appWidgetId)
            val tv = tvId?.let { tvsById[it] }
            if (tvId != null && tv == null) widgetStore.clear(appWidgetId)
            val views = RemoteViews(context.packageName, R.layout.widget_remote)
            views.setContentDescription(
                R.id.widget_root,
                tv?.let { context.getString(R.string.tv_remote_named, it.name) },
            )
            views.setTextViewText(R.id.widget_label, tv?.name ?: context.getString(R.string.widget_remote))
            views.setOnClickPendingIntent(R.id.widget_root, click(context, appWidgetId, tv))
            manager.updateAppWidget(appWidgetId, views)
        }

        private fun click(context: Context, appWidgetId: Int, tv: Tv?): PendingIntent {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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
            return TaskStackBuilder.create(context)
                .addParentStack(DashboardActivity::class.java)
                .addNextIntent(remote)
                .getPendingIntent(appWidgetId, flags)
        }
    }
}

/** Which saved TV each home screen widget opens, by app widget id. */
class RemoteWidgetStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun tvId(appWidgetId: Int): String? =
        prefs.getString(key(appWidgetId), null)

    fun set(appWidgetId: Int, tv: Tv) {
        prefs.edit { putString(key(appWidgetId), tv.id) }
    }

    fun clear(appWidgetId: Int) {
        prefs.edit { remove(key(appWidgetId)) }
    }

    /** Drops mappings for TVs that are no longer saved. */
    fun keepOnly(tvIds: Set<String>) {
        val gone = prefs.all.filterValues { it !in tvIds }.keys
        if (gone.isNotEmpty()) {
            prefs.edit { gone.forEach { remove(it) } }
        }
    }

    private fun key(appWidgetId: Int) = "tv_$appWidgetId"

    companion object {
        private const val PREFS = "remote_widget"
    }
}
