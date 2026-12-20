package com.hippo.ehviewer.enhancements.download

import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.hippo.ehviewer.R

/**
 * Interactive Storage & Cache Inspector dialog accessible from DownloadsScene.
 */
object StorageInspectorDialog {

    @JvmStatic
    fun show(context: Context) {
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.enh_storage_inspector_title)
            .setMessage(R.string.enh_storage_scanning)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(R.string.enh_storage_clear_temp, null)
            .setNeutralButton(R.string.enh_storage_clear_read_cache, null)
            .create()

        dialog.show()

        fun refresh() {
            if (!dialog.isShowing) return
            dialog.setMessage(context.getString(R.string.enh_storage_scanning))
            StorageInspector.scanAsync(context) { snapshot ->
                if (!dialog.isShowing) return@scanAsync
                val summary = context.getString(
                    R.string.enh_storage_breakdown,
                    StorageInspector.formatBytes(snapshot.readImageCacheBytes),
                    StorageInspector.formatBytes(snapshot.thumbCacheBytes),
                    StorageInspector.formatBytes(snapshot.tempAndSharedBytes),
                    StorageInspector.formatBytes(snapshot.httpCacheBytes),
                    StorageInspector.formatBytes(snapshot.downloadsBytes)
                )
                dialog.setMessage(summary)
            }
        }

        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setOnClickListener {
            StorageInspector.clearTempAndSharedAsync(context) {
                Toast.makeText(context, R.string.enh_storage_cleared_toast, Toast.LENGTH_SHORT).show()
                refresh()
            }
        }

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener {
            StorageInspector.clearReadAndThumbCacheAsync(context) {
                Toast.makeText(context, R.string.enh_storage_cleared_toast, Toast.LENGTH_SHORT).show()
                refresh()
            }
        }

        refresh()
    }
}
