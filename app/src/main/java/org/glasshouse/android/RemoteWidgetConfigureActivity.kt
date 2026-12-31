package org.glasshouse.android

import android.app.Dialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Picks the TV a Remote widget opens, when it is placed or reconfigured. */
class RemoteWidgetConfigureActivity : AppCompatActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val info = try {
            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
        } catch (e: SecurityException) {
            null
        }
        if (info?.provider != ComponentName(this, RemoteWidgetProvider::class.java)) {
            finish()
            return
        }
        setResult(RESULT_CANCELED, resultIntent())
        if (savedInstanceState == null) {
            TvSelectionDialogFragment.newInstance(appWidgetId)
                .show(supportFragmentManager, TAG_CHOOSE_TV)
        }
    }

    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)

    /** Dialog presenting the list of saved TVs to attach to the widget. */
    class TvSelectionDialogFragment : DialogFragment() {

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val context = requireContext()
            val appWidgetId = arguments?.getInt(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
            val tvs = TvStore(context).all()
            val builder = MaterialAlertDialogBuilder(context).setTitle(R.string.widget_choose_tv)
            if (tvs.isEmpty()) {
                builder
                    .setMessage(R.string.widget_no_tvs)
                    .setPositiveButton(R.string.widget_open_app) { _, _ ->
                        startActivity(Intent(context, MainActivity::class.java))
                    }
                    .setNegativeButton(R.string.cancel, null)
            } else {
                val choices = tvs.map {
                    getString(R.string.widget_tv_option, it.name, it.link.label)
                }.toTypedArray()
                builder
                    .setItems(choices) { _, which ->
                        RemoteWidgetStore(context).set(appWidgetId, tvs[which])
                        RemoteWidgetProvider.update(context, appWidgetId)
                        val activity = activity as? RemoteWidgetConfigureActivity
                        activity?.setResult(RESULT_OK, activity.resultIntent())
                        activity?.finish()
                    }
                    .setNegativeButton(R.string.cancel, null)
            }
            return builder.create()
        }

        override fun onDismiss(dialog: DialogInterface) {
            super.onDismiss(dialog)
            val activity = activity
            if (activity != null && !activity.isChangingConfigurations) {
                activity.finish()
            }
        }

        companion object {
            fun newInstance(appWidgetId: Int): TvSelectionDialogFragment {
                return TvSelectionDialogFragment().apply {
                    arguments = Bundle().apply {
                        putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG_CHOOSE_TV = "choose_tv"
    }
}
