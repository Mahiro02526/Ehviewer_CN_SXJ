package com.hippo.ehviewer.enhancements.download

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings

/**
 * Mihon-inspired "Scan & Sync Folders" dialog.
 *
 * Lets the user either:
 * 1. Scan KomaFlow's configured Download Location with one tap (re-indexing existing EhViewer
 *    downloads, local manga folders, and .cbz/.zip archives).
 * 2. Pick any custom folder via Android SAF (`ACTION_OPEN_DOCUMENT_TREE`) — e.g. an old EhViewer
 *    download directory, a Mihon `local/` folder, or an SD card manga folder — and sync it with
 *    zero file copying.
 */
object FolderSyncDialog {

    private var pendingRemoveMissingForPicker: Boolean = false

    @JvmStatic
    fun show(
        activity: Activity,
        customFolderPickerLauncher: ActivityResultLauncher<Intent>?,
        onSyncCompleted: Runnable?
    ) {
        val dp = activity.resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val smallPad = (8 * dp).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, smallPad, pad, smallPad)
        }

        val currentDir = Settings.getDownloadLocation()
        val pathSummary = currentDir?.uri?.toString()
            ?: activity.getString(R.string.settings_download_invalid_download_location)

        val descriptionView = TextView(activity).apply {
            text = activity.getString(R.string.enh_folder_sync_description, pathSummary)
            setPadding(0, 0, 0, (12 * dp).toInt())
        }
        container.addView(descriptionView)

        val removeMissingCheck = CheckBox(activity).apply {
            text = activity.getString(R.string.enh_folder_sync_remove_missing)
            isChecked = false
        }
        container.addView(removeMissingCheck)

        val builder = AlertDialog.Builder(activity)
            .setTitle(R.string.enh_folder_sync_title)
            .setView(container)
            .setPositiveButton(R.string.enh_folder_sync_scan_default) { _, _ ->
                runScan(
                    activity = activity,
                    customTreeUri = null,
                    removeMissing = removeMissingCheck.isChecked,
                    onSyncCompleted = onSyncCompleted
                )
            }
            .setNegativeButton(android.R.string.cancel, null)

        if (customFolderPickerLauncher != null) {
            builder.setNeutralButton(R.string.enh_folder_sync_pick_folder) { _, _ ->
                pendingRemoveMissingForPicker = removeMissingCheck.isChecked
                launchCustomFolderPicker(activity, customFolderPickerLauncher)
            }
        }

        builder.show()
    }

    @JvmStatic
    fun launchCustomFolderPicker(
        activity: Activity,
        launcher: ActivityResultLauncher<Intent>
    ) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        }
        try {
            launcher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(activity, R.string.error_cant_find_activity, Toast.LENGTH_SHORT).show()
        }
    }

    @JvmStatic
    fun handlePickedCustomFolder(
        activity: Activity,
        result: ActivityResult,
        onSyncCompleted: Runnable?
    ) {
        if (result.resultCode != Activity.RESULT_OK) return
        val treeUri = result.data?.data ?: return

        try {
            activity.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Proceed if provider returned a transient grant; scan will report clearly if inaccessible.
        } catch (_: Exception) {
            // Ignore non-persistable providers.
        }

        val removeMissing = pendingRemoveMissingForPicker
        pendingRemoveMissingForPicker = false
        runScan(
            activity = activity,
            customTreeUri = treeUri,
            removeMissing = removeMissing,
            onSyncCompleted = onSyncCompleted
        )
    }

    private fun runScan(
        activity: Activity,
        customTreeUri: Uri?,
        removeMissing: Boolean,
        onSyncCompleted: Runnable?
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        val dp = activity.resources.displayMetrics.density
        val pad = (20 * dp).toInt()

        val progressLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, pad, pad, pad)
        }
        val spinner = ProgressBar(activity).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (16 * dp).toInt()
            }
        }
        val statusText = TextView(activity).apply {
            text = activity.getString(R.string.enh_folder_sync_scanning)
        }
        progressLayout.addView(spinner)
        progressLayout.addView(statusText)

        val progressDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.enh_folder_sync_title)
            .setView(progressLayout)
            .setCancelable(false)
            .show()

        Thread {
            val result = try {
                if (customTreeUri != null) {
                    FolderSyncManager.scanCustomTreeUri(
                        context = activity.applicationContext,
                        treeUri = customTreeUri,
                        removeMissingEntries = removeMissing
                    ) { progress ->
                        mainHandler.post {
                            if (!activity.isFinishing && progressDialog.isShowing) {
                                statusText.text = activity.getString(
                                    R.string.enh_folder_sync_scanning_progress,
                                    progress.scannedItems,
                                    progress.currentName
                                )
                            }
                        }
                    }
                } else {
                    FolderSyncManager.scanDownloadLocation(
                        context = activity.applicationContext,
                        removeMissingEntries = removeMissing
                    ) { progress ->
                        mainHandler.post {
                            if (!activity.isFinishing && progressDialog.isShowing) {
                                statusText.text = activity.getString(
                                    R.string.enh_folder_sync_scanning_progress,
                                    progress.scannedItems,
                                    progress.currentName
                                )
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                FolderSyncManager.SyncResult(
                    addedCount = 0,
                    updatedCount = 0,
                    skippedCount = 0,
                    removedMissingCount = 0,
                    missingCount = 0,
                    scannedFolders = 0,
                    errorMessage = t.message ?: t.javaClass.simpleName
                )
            }

            mainHandler.post {
                if (progressDialog.isShowing) {
                    try {
                        progressDialog.dismiss()
                    } catch (_: IllegalArgumentException) {
                    }
                }
                if (activity.isFinishing || activity.isDestroyed) return@post

                onSyncCompleted?.run()

                if (result.errorMessage != null) {
                    AlertDialog.Builder(activity)
                        .setTitle(R.string.enh_folder_sync_title)
                        .setMessage(activity.getString(R.string.enh_folder_sync_error, result.errorMessage))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                } else {
                    val summary = buildString {
                        append(
                            activity.getString(
                                R.string.enh_folder_sync_result_summary,
                                result.addedCount,
                                result.updatedCount,
                                result.skippedCount
                            )
                        )
                        if (result.removedMissingCount > 0) {
                            append("\n")
                            append(
                                activity.getString(
                                    R.string.enh_folder_sync_result_removed,
                                    result.removedMissingCount
                                )
                            )
                        } else if (result.missingCount > 0) {
                            append("\n")
                            append(
                                activity.getString(
                                    R.string.enh_folder_sync_result_missing_hint,
                                    result.missingCount
                                )
                            )
                        }
                    }

                    AlertDialog.Builder(activity)
                        .setTitle(R.string.enh_folder_sync_done_title)
                        .setMessage(summary)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }.start()
    }
}
