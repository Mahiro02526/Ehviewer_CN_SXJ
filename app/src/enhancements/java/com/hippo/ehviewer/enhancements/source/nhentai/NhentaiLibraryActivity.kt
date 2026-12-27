package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.ui.EhActivity
import com.hippo.ehviewer.ui.GalleryActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Isolated nhentai Offline Library screen with 3 tabs:
 * - Downloads (offline-first reading, live download progress, retry/cancel/delete)
 * - Favorites (local favorites isolated from EH gid namespace)
 * - History (last-read page resumption + clear history)
 */
class NhentaiLibraryActivity : EhActivity(), NhentaiDownloadManager.Listener {

    private enum class Tab { DOWNLOADS, FAVORITES, HISTORY }

    private lateinit var store: NhentaiLibraryStore
    private lateinit var downloadManager: NhentaiDownloadManager
    private lateinit var client: NhentaiClient

    private lateinit var tabLayout: TabLayout
    private lateinit var clearHistoryBtn: Button
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView

    private var currentTab: Tab = Tab.DOWNLOADS
    private var downloadsList: List<NhentaiDownloadEntry> = emptyList()
    private var favoritesList: List<NhentaiFavoriteEntry> = emptyList()
    private var historyList: List<NhentaiHistoryEntry> = emptyList()

    private lateinit var adapter: LibraryAdapter

    override fun getThemeResId(theme: Int): Int = when (theme) {
        Settings.THEME_DARK -> R.style.AppTheme_Main_Dark
        Settings.THEME_BLACK -> R.style.AppTheme_Main_Black
        else -> R.style.AppTheme_Main
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.enh_activity_nhentai_library)

        store = NhentaiLibraryStore.getInstance(this)
        downloadManager = NhentaiDownloadManager.getInstance(this)
        client = NhentaiClient(this)

        val toolbar = findViewById<Toolbar>(R.id.enh_nh_lib_toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.enh_nhentai_library_title)
        toolbar.setNavigationOnClickListener { finish() }

        clearHistoryBtn = findViewById(R.id.enh_nh_lib_clear_history)
        tabLayout = findViewById(R.id.enh_nh_lib_tabs)
        recyclerView = findViewById(R.id.enh_nh_lib_recycler)
        emptyView = findViewById(R.id.enh_nh_lib_empty)

        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = LibraryAdapter()
        recyclerView.adapter = adapter

        tabLayout.addTab(tabLayout.newTab().setText(R.string.enh_nhentai_tab_downloads))
        tabLayout.addTab(tabLayout.newTab().setText(R.string.enh_nhentai_tab_favorites))
        tabLayout.addTab(tabLayout.newTab().setText(R.string.enh_nhentai_tab_history))
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentTab = when (tab.position) {
                    1 -> Tab.FAVORITES
                    2 -> Tab.HISTORY
                    else -> Tab.DOWNLOADS
                }
                refreshCurrentTab()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        clearHistoryBtn.setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage(R.string.enh_nhentai_clear_history_confirm)
                .setPositiveButton(R.string.clear_all) { _, _ ->
                    store.clearHistory()
                    refreshCurrentTab()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        val initialTab = intent.getIntExtra(EXTRA_INITIAL_TAB, 0).coerceIn(0, 2)
        tabLayout.getTabAt(initialTab)?.select()
        currentTab = when (initialTab) {
            1 -> Tab.FAVORITES
            2 -> Tab.HISTORY
            else -> Tab.DOWNLOADS
        }
        downloadManager.addListener(this)
        refreshCurrentTab()
    }

    override fun onResume() {
        super.onResume()
        refreshCurrentTab()
    }

    override fun onDestroy() {
        downloadManager.removeListener(this)
        super.onDestroy()
    }

    override fun onDownloadUpdated(entry: NhentaiDownloadEntry) {
        if (currentTab == Tab.DOWNLOADS) {
            refreshCurrentTab()
        }
    }

    override fun onDownloadRemoved(galleryId: Long) {
        if (currentTab == Tab.DOWNLOADS) {
            refreshCurrentTab()
        }
    }

    private fun refreshCurrentTab() {
        clearHistoryBtn.visibility = if (currentTab == Tab.HISTORY && store.getHistory().isNotEmpty()) {
            View.VISIBLE
        } else {
            View.GONE
        }
        when (currentTab) {
            Tab.DOWNLOADS -> {
                downloadsList = store.getDownloads()
                emptyView.text = getString(R.string.enh_nhentai_empty_downloads)
                emptyView.visibility = if (downloadsList.isEmpty()) View.VISIBLE else View.GONE
            }
            Tab.FAVORITES -> {
                favoritesList = store.getFavorites()
                emptyView.text = getString(R.string.enh_nhentai_empty_favorites)
                emptyView.visibility = if (favoritesList.isEmpty()) View.VISIBLE else View.GONE
            }
            Tab.HISTORY -> {
                historyList = store.getHistory()
                emptyView.text = getString(R.string.enh_nhentai_empty_history)
                emptyView.visibility = if (historyList.isEmpty()) View.VISIBLE else View.GONE
            }
        }
        adapter.notifyDataSetChanged()
    }

    private fun openOfflineOrDetail(galleryId: Long, titleHint: String?, startPage: Int? = null) {
        val offlineDetail = downloadManager.loadOfflineDetail(galleryId)
        if (offlineDetail != null) {
            val targetPage = startPage ?: store.getHistoryEntry(galleryId)?.lastPage ?: 0
            val intent = Intent(this, GalleryActivity::class.java).apply {
                action = GalleryActivity.ACTION_NHENTAI
                putExtra(GalleryActivity.KEY_NHENTAI_DETAIL_JSON, NhentaiParser.serializeDetail(offlineDetail))
                putExtra(GalleryActivity.KEY_PAGE, targetPage.coerceIn(0, (offlineDetail.numPages - 1).coerceAtLeast(0)))
            }
            startActivity(intent)
        } else {
            startActivity(NhentaiDetailActivity.createIntent(this, galleryId, titleHint))
        }
    }

    private fun showDownloadOptions(entry: NhentaiDownloadEntry) {
        val actions = ArrayList<Pair<String, () -> Unit>>()
        actions.add(getString(R.string.enh_nhentai_action_read_offline) to {
            openOfflineOrDetail(entry.id, entry.title)
        })
        actions.add(getString(R.string.enh_nhentai_action_open_detail) to {
            startActivity(NhentaiDetailActivity.createIntent(this, entry.id, entry.title))
        })
        if (entry.status == NhentaiDownloadStatus.DOWNLOADING || entry.status == NhentaiDownloadStatus.QUEUED) {
            actions.add(getString(R.string.enh_nhentai_action_cancel_download) to {
                downloadManager.cancelDownload(entry.id)
            })
        } else if (entry.status != NhentaiDownloadStatus.COMPLETED) {
            actions.add(getString(R.string.enh_nhentai_action_retry_download) to {
                val detail = downloadManager.loadOfflineDetail(entry.id)
                if (detail != null) {
                    downloadManager.enqueueDownload(detail)
                } else {
                    startActivity(NhentaiDetailActivity.createIntent(this, entry.id, entry.title))
                }
            })
        }
        actions.add(getString(R.string.enh_nhentai_action_delete_download) to {
            downloadManager.deleteDownload(entry.id, deleteFiles = true)
        })

        AlertDialog.Builder(this)
            .setTitle(entry.title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second.invoke()
            }
            .show()
    }

    private inner class LibraryAdapter : RecyclerView.Adapter<LibraryVH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LibraryVH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.enh_item_nhentai_library, parent, false)
            return LibraryVH(view)
        }

        override fun getItemCount(): Int = when (currentTab) {
            Tab.DOWNLOADS -> downloadsList.size
            Tab.FAVORITES -> favoritesList.size
            Tab.HISTORY -> historyList.size
        }

        override fun onBindViewHolder(holder: LibraryVH, position: Int) {
            when (currentTab) {
                Tab.DOWNLOADS -> bindDownload(holder, downloadsList[position])
                Tab.FAVORITES -> bindFavorite(holder, favoritesList[position])
                Tab.HISTORY -> bindHistory(holder, historyList[position])
            }
        }

        private fun bindDownload(holder: LibraryVH, entry: NhentaiDownloadEntry) {
            holder.title.text = entry.title
            val metaParts = ArrayList<String>()
            metaParts.add("#${entry.id}")
            if (!entry.languageCode.isNullOrBlank()) metaParts.add(entry.languageCode)
            if (entry.totalPages > 0) metaParts.add("${entry.totalPages}P")
            holder.meta.text = metaParts.joinToString("  •  ")

            holder.status.visibility = View.VISIBLE
            when (entry.status) {
                NhentaiDownloadStatus.COMPLETED -> {
                    holder.status.text = getString(R.string.enh_nhentai_downloaded_label)
                    holder.progress.visibility = View.GONE
                }
                NhentaiDownloadStatus.DOWNLOADING -> {
                    holder.status.text = getString(
                        R.string.enh_nhentai_downloading_progress,
                        entry.downloadedPages,
                        entry.totalPages
                    )
                    holder.progress.visibility = View.VISIBLE
                    holder.progress.isIndeterminate = entry.totalPages <= 0
                    if (entry.totalPages > 0) {
                        holder.progress.max = entry.totalPages
                        holder.progress.progress = entry.downloadedPages.coerceIn(0, entry.totalPages)
                    }
                }
                NhentaiDownloadStatus.QUEUED -> {
                    holder.status.text = getString(R.string.enh_nhentai_download_queued)
                    holder.progress.visibility = View.VISIBLE
                    holder.progress.isIndeterminate = true
                }
                NhentaiDownloadStatus.CANCELLED -> {
                    holder.status.text = getString(R.string.enh_nhentai_download_cancelled)
                    holder.progress.visibility = View.GONE
                }
                NhentaiDownloadStatus.FAILED -> {
                    holder.status.text = entry.error?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.enh_nhentai_download_failed, entry.downloadedPages, entry.totalPages)
                    holder.progress.visibility = View.GONE
                }
            }

            downloadManager.loadOfflineCoverInto(entry, holder.thumb)
            holder.itemView.setOnClickListener { openOfflineOrDetail(entry.id, entry.title) }
            holder.itemView.setOnLongClickListener {
                showDownloadOptions(entry)
                true
            }
        }

        private fun bindFavorite(holder: LibraryVH, entry: NhentaiFavoriteEntry) {
            holder.title.text = entry.title
            val metaParts = ArrayList<String>()
            metaParts.add("#${entry.id}")
            if (!entry.languageCode.isNullOrBlank()) metaParts.add(entry.languageCode)
            if (entry.numPages > 0) metaParts.add("${entry.numPages}P")
            holder.meta.text = metaParts.joinToString("  •  ")
            holder.status.visibility = View.GONE
            holder.progress.visibility = View.GONE

            val dl = store.getDownload(entry.id)
            if (dl != null) {
                downloadManager.loadOfflineCoverInto(dl, holder.thumb)
            } else {
                NhentaiClient.loadThumb(client, holder.thumb, entry.thumbUrl)
            }
            holder.itemView.setOnClickListener {
                startActivity(NhentaiDetailActivity.createIntent(this@NhentaiLibraryActivity, entry.id, entry.title))
            }
            holder.itemView.setOnLongClickListener {
                AlertDialog.Builder(this@NhentaiLibraryActivity)
                    .setTitle(entry.title)
                    .setItems(arrayOf(getString(R.string.enh_nhentai_action_remove_entry))) { _, _ ->
                        store.removeFavorite(entry.id)
                        refreshCurrentTab()
                    }
                    .show()
                true
            }
        }

        private fun bindHistory(holder: LibraryVH, entry: NhentaiHistoryEntry) {
            holder.title.text = entry.title
            val metaParts = ArrayList<String>()
            metaParts.add("#${entry.id}")
            if (!entry.languageCode.isNullOrBlank()) metaParts.add(entry.languageCode)
            if (entry.lastReadAtMs > 0L) {
                metaParts.add(SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(entry.lastReadAtMs)))
            }
            holder.meta.text = metaParts.joinToString("  •  ")
            holder.status.visibility = View.VISIBLE
            holder.status.text = getString(
                R.string.enh_nhentai_history_page,
                entry.lastPage + 1,
                entry.numPages.coerceAtLeast(entry.lastPage + 1)
            )
            holder.progress.visibility = View.GONE

            val dl = store.getDownload(entry.id)
            if (dl != null) {
                downloadManager.loadOfflineCoverInto(dl, holder.thumb)
            } else {
                NhentaiClient.loadThumb(client, holder.thumb, entry.thumbUrl)
            }
            holder.itemView.setOnClickListener {
                openOfflineOrDetail(entry.id, entry.title, startPage = entry.lastPage)
            }
            holder.itemView.setOnLongClickListener {
                AlertDialog.Builder(this@NhentaiLibraryActivity)
                    .setTitle(entry.title)
                    .setItems(
                        arrayOf(
                            getString(R.string.enh_nhentai_action_open_detail),
                            getString(R.string.enh_nhentai_action_remove_entry)
                        )
                    ) { _, which ->
                        if (which == 0) {
                            startActivity(
                                NhentaiDetailActivity.createIntent(
                                    this@NhentaiLibraryActivity,
                                    entry.id,
                                    entry.title
                                )
                            )
                        } else {
                            store.removeHistory(entry.id)
                            refreshCurrentTab()
                        }
                    }
                    .show()
                true
            }
        }
    }

    private class LibraryVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val thumb: ImageView = itemView.findViewById(R.id.enh_nh_lib_thumb)
        val title: TextView = itemView.findViewById(R.id.enh_nh_lib_title)
        val meta: TextView = itemView.findViewById(R.id.enh_nh_lib_meta)
        val status: TextView = itemView.findViewById(R.id.enh_nh_lib_status)
        val progress: ProgressBar = itemView.findViewById(R.id.enh_nh_lib_progress)
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"

        @JvmStatic
        fun createIntent(context: Context, initialTab: Int = 0): Intent =
            Intent(context, NhentaiLibraryActivity::class.java).putExtra(EXTRA_INITIAL_TAB, initialTab)
    }
}
