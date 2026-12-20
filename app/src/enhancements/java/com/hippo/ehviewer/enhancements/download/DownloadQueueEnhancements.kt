package com.hippo.ehviewer.enhancements.download

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.hippo.ehviewer.R
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.download.DownloadService
import com.hippo.lib.yorozuya.collect.LongList

/**
 * Isolated download queue convenience helpers (batch retry failed downloads, etc.).
 */
object DownloadQueueEnhancements {

    @JvmStatic
    fun collectFailedDownloadGids(items: List<DownloadInfo>?): LongList {
        val gids = LongList()
        if (items.isNullOrEmpty()) return gids
        for (info in items) {
            if (info.state == DownloadInfo.STATE_FAILED && info.archiveUri == null) {
                gids.add(info.gid)
            }
        }
        return gids
    }

    @JvmStatic
    fun retryAllFailed(context: Context, items: List<DownloadInfo>?): Int {
        val failedGids = collectFailedDownloadGids(items)
        val count = failedGids.size()
        if (count <= 0) {
            Toast.makeText(context, R.string.enh_download_no_failed, Toast.LENGTH_SHORT).show()
            return 0
        }

        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START_RANGE
            putExtra(DownloadService.KEY_GID_LIST, failedGids)
        }
        context.startService(intent)
        Toast.makeText(
            context,
            context.getString(R.string.enh_download_retrying_failed, count),
            Toast.LENGTH_SHORT
        ).show()
        return count
    }
}
