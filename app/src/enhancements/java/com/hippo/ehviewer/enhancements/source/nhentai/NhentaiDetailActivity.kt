package com.hippo.ehviewer.enhancements.source.nhentai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.ui.EhActivity
import com.hippo.ehviewer.ui.GalleryActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Phase 1 nhentai.net Gallery Detail & Preview Grid screen.
 *
 * Launches KomaFlow's Modern Reader ([GalleryActivity] with [GalleryActivity.ACTION_NHENTAI])
 * at page 0 or any tapped preview page, and supports clicking any tag to search nhentai.
 */
class NhentaiDetailActivity : EhActivity(), NhentaiDownloadManager.Listener {

    private lateinit var client: NhentaiClient
    private lateinit var libraryStore: NhentaiLibraryStore
    private lateinit var downloadManager: NhentaiDownloadManager
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var scrollView: NestedScrollView
    private lateinit var coverView: ImageView
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var metaView: TextView
    private lateinit var readBtn: Button
    private lateinit var favBtn: Button
    private lateinit var downloadBtn: Button
    private lateinit var tagsContainer: LinearLayout
    private lateinit var previewsHeader: TextView
    private lateinit var previewsRecycler: RecyclerView
    private lateinit var stateGroup: View
    private lateinit var stateText: TextView
    private lateinit var verifyBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var loadingView: ProgressBar

    private var galleryId: Long = 0L
    private var loadedDetail: NhentaiGalleryDetail? = null
    private var lastCloudflareUrl: String = "${NhentaiParser.BASE_URL}/"

    private val webViewLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            loadDetail()
        }
    }

    override fun getThemeResId(theme: Int): Int = when (theme) {
        Settings.THEME_DARK -> R.style.AppTheme_Main_Dark
        Settings.THEME_BLACK -> R.style.AppTheme_Main_Black
        else -> R.style.AppTheme_Main
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.enh_activity_nhentai_detail)

        galleryId = intent.getLongExtra(EXTRA_GALLERY_ID, 0L)
        if (galleryId <= 0L) {
            finish()
            return
        }
        lastCloudflareUrl = "${NhentaiParser.BASE_URL}/g/$galleryId/"
        client = NhentaiClient(this)
        libraryStore = NhentaiLibraryStore.getInstance(this)
        downloadManager = NhentaiDownloadManager.getInstance(this)
        downloadManager.addListener(this)

        val toolbar = findViewById<Toolbar>(R.id.enh_nh_detail_toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = intent.getStringExtra(EXTRA_TITLE_HINT)?.takeIf { it.isNotBlank() } ?: "#$galleryId"
        toolbar.setNavigationOnClickListener { finish() }

        scrollView = findViewById(R.id.enh_nh_detail_scroll)
        coverView = findViewById(R.id.enh_nh_detail_cover)
        titleView = findViewById(R.id.enh_nh_detail_title)
        subtitleView = findViewById(R.id.enh_nh_detail_subtitle)
        metaView = findViewById(R.id.enh_nh_detail_meta)
        readBtn = findViewById(R.id.enh_nh_detail_read_btn)
        favBtn = findViewById(R.id.enh_nh_detail_fav_btn)
        downloadBtn = findViewById(R.id.enh_nh_detail_download_btn)
        tagsContainer = findViewById(R.id.enh_nh_detail_tags_container)
        previewsHeader = findViewById(R.id.enh_nh_detail_previews_header)
        previewsRecycler = findViewById(R.id.enh_nh_detail_previews_recycler)
        stateGroup = findViewById(R.id.enh_nh_detail_state_group)
        stateText = findViewById(R.id.enh_nh_detail_state_text)
        verifyBtn = findViewById(R.id.enh_nh_detail_verify_btn)
        retryBtn = findViewById(R.id.enh_nh_detail_retry_btn)
        loadingView = findViewById(R.id.enh_nh_detail_loading)

        val userCols = EnhancementSettings.getPreviewColumnCount(this)
        val previewCols = if (userCols in 2..5) userCols else 3
        previewsRecycler.layoutManager = GridLayoutManager(this, previewCols)

        readBtn.setOnClickListener {
            val resumePage = libraryStore.getHistoryEntry(galleryId)?.lastPage ?: 0
            openReaderAt(resumePage)
        }
        favBtn.setOnClickListener {
            val detail = loadedDetail ?: return@setOnClickListener
            libraryStore.toggleFavorite(detail)
            refreshActionButtons()
        }
        downloadBtn.setOnClickListener {
            val detail = loadedDetail ?: return@setOnClickListener
            val existing = downloadManager.getDownload(detail.id)
            when (existing?.status) {
                NhentaiDownloadStatus.DOWNLOADING, NhentaiDownloadStatus.QUEUED -> {
                    downloadManager.cancelDownload(detail.id)
                }
                NhentaiDownloadStatus.COMPLETED -> {
                    openReaderAt(libraryStore.getHistoryEntry(detail.id)?.lastPage ?: 0)
                }
                else -> {
                    downloadManager.enqueueDownload(detail)
                    Toast.makeText(this, R.string.enh_nhentai_download_started, Toast.LENGTH_SHORT).show()
                }
            }
            refreshActionButtons()
        }
        verifyBtn.setOnClickListener {
            webViewLauncher.launch(NhentaiWebViewActivity.createIntent(this, lastCloudflareUrl))
        }
        retryBtn.setOnClickListener { loadDetail() }

        loadDetail()
    }

    override fun onResume() {
        super.onResume()
        refreshActionButtons()
    }

    override fun onDestroy() {
        downloadManager.removeListener(this)
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onDownloadUpdated(entry: NhentaiDownloadEntry) {
        if (entry.id == galleryId) {
            refreshActionButtons()
        }
    }

    override fun onDownloadRemoved(galleryId: Long) {
        if (galleryId == this.galleryId) {
            refreshActionButtons()
        }
    }

    private fun refreshActionButtons() {
        val detail = loadedDetail ?: return
        val hist = libraryStore.getHistoryEntry(detail.id)
        readBtn.text = if (hist != null && hist.lastPage > 0) {
            getString(R.string.enh_nhentai_read_continue, hist.lastPage + 1)
        } else {
            getString(R.string.enh_nhentai_read)
        }

        favBtn.text = getString(
            if (libraryStore.isFavorite(detail.id)) R.string.enh_nhentai_favorite_added
            else R.string.enh_nhentai_favorite_add
        )

        val dl = downloadManager.getDownload(detail.id)
        downloadBtn.text = when (dl?.status) {
            NhentaiDownloadStatus.COMPLETED -> getString(R.string.enh_nhentai_downloaded_label)
            NhentaiDownloadStatus.DOWNLOADING -> getString(
                R.string.enh_nhentai_downloading_progress,
                dl.downloadedPages,
                dl.totalPages
            )
            NhentaiDownloadStatus.QUEUED -> getString(R.string.enh_nhentai_download_queued)
            else -> getString(R.string.enh_nhentai_download_btn)
        }
    }

    private fun loadDetail() {
        scrollView.visibility = View.GONE
        stateGroup.visibility = View.GONE
        loadingView.visibility = View.VISIBLE

        ioExecutor.execute {
            val offlineFallback = downloadManager.loadOfflineDetail(galleryId)
            try {
                val detail = client.fetchDetail(galleryId)
                mainHandler.post {
                    if (isFinishing) return@post
                    loadingView.visibility = View.GONE
                    bindDetail(detail)
                }
            } catch (cf: NhentaiCloudflareException) {
                mainHandler.post {
                    if (isFinishing) return@post
                    loadingView.visibility = View.GONE
                    if (offlineFallback != null) {
                        bindDetail(offlineFallback)
                        return@post
                    }
                    lastCloudflareUrl = cf.targetUrl.ifBlank { "${NhentaiParser.BASE_URL}/g/$galleryId/" }
                    showError(getString(R.string.enh_nhentai_cloudflare_required), showVerify = true)
                }
            } catch (e: Throwable) {
                mainHandler.post {
                    if (isFinishing) return@post
                    loadingView.visibility = View.GONE
                    if (offlineFallback != null) {
                        bindDetail(offlineFallback)
                        return@post
                    }
                    showError(e.message ?: getString(R.string.error_unknown), showVerify = true)
                }
            }
        }
    }

    private fun bindDetail(detail: NhentaiGalleryDetail) {
        loadedDetail = detail
        supportActionBar?.title = "#${detail.id}"
        scrollView.visibility = View.VISIBLE
        stateGroup.visibility = View.GONE

        titleView.text = detail.displayTitle
        val secondary = detail.secondaryTitle
        if (secondary.isNotBlank()) {
            subtitleView.visibility = View.VISIBLE
            subtitleView.text = secondary
        } else {
            subtitleView.visibility = View.GONE
        }

        val metaParts = ArrayList<String>()
        metaParts.add("#${detail.id}")
        metaParts.add(getString(R.string.enh_nhentai_pages_count, detail.numPages))
        if (detail.numFavorites > 0) {
            metaParts.add(getString(R.string.enh_nhentai_favorites_count, detail.numFavorites))
        }
        if (detail.uploadDateEpochSec > 0L) {
            val formatted = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(Date(detail.uploadDateEpochSec * 1000L))
            metaParts.add(formatted)
        }
        metaView.text = metaParts.joinToString("  •  ")

        val dl = downloadManager.getDownload(detail.id)
        if (dl != null) {
            downloadManager.loadOfflineCoverInto(dl, coverView)
        } else {
            NhentaiClient.loadThumb(client, coverView, detail.coverUrl)
        }
        refreshActionButtons()
        bindTagGroups(detail.tags)

        previewsHeader.text = getString(R.string.enh_nhentai_previews_header, detail.numPages)
        previewsRecycler.adapter = PreviewAdapter(detail)
    }

    private fun bindTagGroups(tags: List<NhentaiTag>) {
        tagsContainer.removeAllViews()
        if (tags.isEmpty()) return

        val order = listOf("parody", "character", "tag", "artist", "group", "language", "category")
        val grouped = tags.groupBy { it.type }
        val orderedTypes = order.filter { grouped.containsKey(it) } +
            grouped.keys.filter { it !in order }

        for (type in orderedTypes) {
            val groupTags = grouped[type] ?: continue
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 6, 0, 6)
            }
            val label = TextView(this).apply {
                text = type.replaceFirstChar { it.uppercase(Locale.ROOT) }
                textSize = 12f
                setPadding(0, 0, 0, 4)
            }
            row.addView(label)

            val hScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (tag in groupTags) {
                val chip = Chip(this).apply {
                    text = if (tag.count > 0) "${tag.name} (${tag.count})" else tag.name
                    isCheckable = false
                    setOnClickListener {
                        startActivity(
                            NhentaiBrowseActivity.createIntent(this@NhentaiDetailActivity, tag.toSearchToken())
                        )
                    }
                }
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 10 }
                chipRow.addView(chip, lp)
            }
            hScroll.addView(chipRow)
            row.addView(hScroll)
            tagsContainer.addView(row)
        }
    }

    private fun openReaderAt(pageIndex: Int) {
        val detail = loadedDetail ?: return
        val json = NhentaiParser.serializeDetail(detail)
        val intent = Intent(this, GalleryActivity::class.java).apply {
            action = GalleryActivity.ACTION_NHENTAI
            putExtra(GalleryActivity.KEY_NHENTAI_DETAIL_JSON, json)
            putExtra(GalleryActivity.KEY_PAGE, pageIndex.coerceIn(0, (detail.numPages - 1).coerceAtLeast(0)))
        }
        startActivity(intent)
    }

    private fun showError(message: String, showVerify: Boolean) {
        scrollView.visibility = View.GONE
        stateGroup.visibility = View.VISIBLE
        stateText.text = message
        verifyBtn.visibility = if (showVerify) View.VISIBLE else View.GONE
    }

    private inner class PreviewAdapter(
        private val detail: NhentaiGalleryDetail
    ) : RecyclerView.Adapter<PreviewVH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PreviewVH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.enh_item_nhentai_preview, parent, false)
            return PreviewVH(view)
        }

        override fun getItemCount(): Int = detail.pages.size

        override fun onBindViewHolder(holder: PreviewVH, position: Int) {
            val spec = detail.pages[position]
            holder.pageNum.text = spec.pageNumber.toString()
            val thumbUrl = spec.directThumbUrl
                ?: NhentaiParser.buildPageThumbUrl(detail.mediaId, spec.pageNumber, spec.extension)
            NhentaiClient.loadThumb(client, holder.image, thumbUrl)
            holder.itemView.setOnClickListener { openReaderAt(position) }
        }
    }

    private class PreviewVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val image: ImageView = itemView.findViewById(R.id.enh_nh_preview_img)
        val pageNum: TextView = itemView.findViewById(R.id.enh_nh_preview_num)
    }

    companion object {
        const val EXTRA_GALLERY_ID = "extra_gallery_id"
        const val EXTRA_TITLE_HINT = "extra_title_hint"

        @JvmStatic
        fun createIntent(context: Context, galleryId: Long, titleHint: String? = null): Intent =
            Intent(context, NhentaiDetailActivity::class.java).apply {
                putExtra(EXTRA_GALLERY_ID, galleryId)
                if (!titleHint.isNullOrBlank()) {
                    putExtra(EXTRA_TITLE_HINT, titleHint)
                }
            }
    }
}
