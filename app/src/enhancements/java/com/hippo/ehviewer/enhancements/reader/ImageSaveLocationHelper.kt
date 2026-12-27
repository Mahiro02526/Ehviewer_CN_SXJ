package com.hippo.ehviewer.enhancements.reader

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import com.hippo.ehviewer.R
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.unifile.UniFile

/**
 * Settings UI helper for choosing or resetting a custom save folder for individual images
 * (applies to both normal Save and Save original from the reader).
 */
object ImageSaveLocationHelper {

    @JvmStatic
    fun getSummary(context: Context): String {
        val uri = EnhancementSettings.getImageSaveLocationUri(context)
        if (uri.isNullOrBlank()) {
            return context.getString(R.string.enh_image_save_location_default)
        }
        val label = EnhancementSettings.getImageSaveLocationLabel(context)
            ?: GalleryMediaSaver.formatTreeUriDisplayPath(uri)
        return label
    }

    @JvmStatic
    fun showDialog(
        activity: Activity,
        folderPickerLauncher: ActivityResultLauncher<Intent>,
        onUpdated: Runnable?
    ) {
        val hasCustom = !EnhancementSettings.getImageSaveLocationUri(activity).isNullOrBlank()
        val currentSummary = getSummary(activity)
        val builder = AlertDialog.Builder(activity)
            .setTitle(R.string.enh_image_save_location_title)
            .setMessage(activity.getString(R.string.enh_image_save_location_dialog_msg, currentSummary))
            .setPositiveButton(R.string.enh_image_save_location_choose) { _, _ ->
                launchFolderPicker(activity, folderPickerLauncher)
            }
            .setNegativeButton(android.R.string.cancel, null)

        if (hasCustom) {
            builder.setNeutralButton(R.string.enh_image_save_location_reset) { _, _ ->
                EnhancementSettings.clearImageSaveLocation(activity)
                onUpdated?.run()
                Toast.makeText(
                    activity,
                    R.string.enh_image_save_location_reset_done,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        builder.show()
    }

    private fun launchFolderPicker(
        activity: Activity,
        folderPickerLauncher: ActivityResultLauncher<Intent>
    ) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }
        try {
            folderPickerLauncher.launch(intent)
        } catch (_: Throwable) {
            Toast.makeText(activity, R.string.error_cant_find_activity, Toast.LENGTH_SHORT).show()
        }
    }

    @JvmStatic
    fun handlePickedFolder(
        context: Context,
        result: ActivityResult?,
        onUpdated: Runnable?
    ) {
        if (result == null || result.resultCode != Activity.RESULT_OK) return
        val treeUri = result.data?.data ?: return
        val flags = (result.data?.flags ?: 0) and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                if (flags != 0) flags else (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            )
        } catch (_: SecurityException) {
            // Best-effort persistable grant; verify access below
        }

        val dir = UniFile.fromTreeUri(context, treeUri)
        if (dir == null || !dir.exists() || !dir.isDirectory || !dir.canWrite()) {
            Toast.makeText(
                context,
                R.string.enh_image_save_location_invalid,
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val label = GalleryMediaSaver.formatTreeUriDisplayPath(treeUri.toString())
        EnhancementSettings.setImageSaveLocation(context, treeUri.toString(), label)
        onUpdated?.run()
        Toast.makeText(
            context,
            context.getString(R.string.enh_image_save_location_updated, label),
            Toast.LENGTH_SHORT
        ).show()
    }
}
