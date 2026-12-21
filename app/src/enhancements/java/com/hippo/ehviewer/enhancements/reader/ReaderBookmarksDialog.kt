package com.hippo.ehviewer.enhancements.reader

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.hippo.ehviewer.R

/**
 * Dialog listing all bookmarked pages for the active gallery with 1-tap jump,
 * current-page bookmark toggle, and Clear All support.
 */
object ReaderBookmarksDialog {

    @JvmStatic
    fun show(
        context: Context,
        gid: Long,
        currentPageZeroBased: Int,
        totalPages: Int,
        onJumpToPageZeroBased: (Int) -> Unit,
        onBookmarksChanged: () -> Unit,
        onDismiss: (() -> Unit)? = null
    ) {
        if (gid <= 0L) return

        val bookmarks = GalleryReaderPreferencesStore
            .getBookmarks(context, gid)
            .filter { totalPages <= 0 || it in 0 until totalPages }

        val currentlyBookmarked = GalleryReaderPreferencesStore.isBookmarked(context, gid, currentPageZeroBased)
        val toggleLabel = context.getString(
            if (currentlyBookmarked) R.string.enh_bookmark_remove else R.string.enh_bookmark_add
        )

        val builder = AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.enh_bookmarks_title, bookmarks.size))
            .setPositiveButton(toggleLabel) { _, _ ->
                GalleryReaderPreferencesStore.toggleBookmark(context, gid, currentPageZeroBased)
                onBookmarksChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)

        if (bookmarks.isEmpty()) {
            builder.setMessage(R.string.enh_bookmarks_empty)
        } else {
            val labels = bookmarks.map { idx ->
                val base = context.getString(R.string.enh_bookmarks_page_item, idx + 1)
                if (idx == currentPageZeroBased) "$base ★" else base
            }.toTypedArray()

            builder.setItems(labels) { _, which ->
                val target = bookmarks.getOrNull(which) ?: return@setItems
                onJumpToPageZeroBased(target)
            }
            builder.setNeutralButton(R.string.enh_bookmarks_clear_all) { _, _ ->
                GalleryReaderPreferencesStore.clearBookmarks(context, gid)
                onBookmarksChanged()
            }
        }

        val dialog = builder.create()
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.show()
    }
}
