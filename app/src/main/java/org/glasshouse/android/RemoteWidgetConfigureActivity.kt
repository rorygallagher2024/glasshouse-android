package org.glasshouse.android

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Asked for a TV when the Remote widget is placed, or reconfigured: the widget
 * opens that TV's remote, so each one keeps its own choice.
 */
class RemoteWidgetConfigureActivity : AppCompatActivity() {

    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // An arbitrary exported launch is ignored; a null info is left to the launcher.
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
        if ((info != null) && (info.provider != ComponentName(this, RemoteWidgetProvider::class.java))) {
            finish()
            return
        }
        // Backing out leaves the widget unplaced, or an existing one unchanged.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))

        val tvs = TvStore(this).all()
        if (tvs.isEmpty()) {
            dialog = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.widget_choose_tv)
                .setMessage(R.string.widget_no_tvs)
                .setPositiveButton(R.string.widget_open_app) { _, _ ->
                    startActivity(Intent(this, MainActivity::class.java))
                }
                .setNegativeButton(R.string.cancel, null)
                .setOnDismissListener { finish() }
                .show()
            return
        }
        val choices = tvs.map {
            getString(R.string.widget_tv_option, it.name, it.link.label)
        }.toTypedArray()
        dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.widget_choose_tv)
            .setItems(choices) { _, which ->
                RemoteWidgetChoice.set(this, appWidgetId, tvs[which])
                RemoteWidgetProvider.update(this, appWidgetId)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }

    override fun onDestroy() {
        // Clear the listener so a configuration change does not finish the new activity.
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }
}
