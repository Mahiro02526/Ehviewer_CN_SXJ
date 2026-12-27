package com.hippo.ehviewer.enhancements.source.nhentai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.chip.Chip
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.ui.EhActivity
import java.util.concurrent.Executors

/**
 * Phase 1 nhentai.net Browse & Search screen:
 * - Recent / Popular / Popular Week / Popular Today feeds
 * - Keyword & tag search + direct 6-digit gallery ID / URL jump
 * - Visible in-app WebView Cloudflare verification flow when gated
 */
class NhentaiBrowseActivity : EhActivity(), NetworkLatencyTracker.Listener {

    private lateinit var client: NhentaiClient
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var latencyPill: TextView
    private lateinit var searchInput: EditText
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var stateGroup: View
    private lateinit var stateText: TextView
    private lateinit var verifyBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var loadingView: ProgressBar

    private lateinit var chipRecent: Chip
    private lateinit var chipPopular: Chip
    private lateinit var chipPopularWeek: Chip
    private lateinit var chipPopularToday: Chip

    private val items = ArrayList<NhentaiGallerySummary>()
    private lateinit var adapter: GalleryCardAdapter

    private var currentQuery: String = ""
    private var currentSort: NhentaiSort = NhentaiSort.RECENT
    private var currentPage: Int = 0
    private var totalPages: Int = 1
    private var isLoading: Boolean = false
    private var lastCloudflareUrl: String = "${NhentaiParser.BASE_URL}/"
    private var requestToken: Int = 0

    private val webViewLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            reloadFromFirstPage()
        }
    }

    override fun getThemeResId(theme: Int): Int = when (theme) {
        Settings.THEME_DARK -> R.style.AppTheme_Main_Dark
        Settings.THEME_BLACK -> R.style.AppTheme_Main_Black
        else -> R.style.AppTheme_Main
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.enh_activity_nhentai_browse)

        client = NhentaiClient(this)

        val toolbar = findViewById<Toolbar>(R.id.enh_nh_toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.enh_nhentai_title)
        toolbar.setNavigationOnClickListener { finish() }

        findViewById<Button>(R.id.enh_nh_toolbar_verify).setOnClickListener {
            webViewLauncher.launch(NhentaiWebViewActivity.createIntent(this, lastCloudflareUrl))
        }
        findViewById<Button>(R.id.enh_nh_toolbar_library).setOnClickListener {
            startActivity(NhentaiLibraryActivity.createIntent(this))
        }
        latencyPill = findViewById(R.id.enh_nh_latency_pill)
        latencyPill.setOnClickListener {
            startActivity(NhentaiNetworkMonitorActivity.createIntent(this))
        }
        NhentaiClient.latencyTracker.addListener(this)
        updateLatencyPill(NhentaiClient.latencyTracker.getSummary())
        client.prewarmConnections()

        searchInput = findViewById(R.id.enh_nh_search_input)
        val searchGo = findViewById<Button>(R.id.enh_nh_search_go)
        swipeRefresh = findViewById(R.id.enh_nh_swipe)
        recyclerView = findViewById(R.id.enh_nh_recycler)
        stateGroup = findViewById(R.id.enh_nh_state_group)
        stateText = findViewById(R.id.enh_nh_state_text)
        verifyBtn = findViewById(R.id.enh_nh_verify_btn)
        retryBtn = findViewById(R.id.enh_nh_retry_btn)
        loadingView = findViewById(R.id.enh_nh_loading)

        chipRecent = findViewById(R.id.enh_nh_chip_recent)
        chipPopular = findViewById(R.id.enh_nh_chip_popular)
        chipPopularWeek = findViewById(R.id.enh_nh_chip_popular_week)
        chipPopularToday = findViewById(R.id.enh_nh_chip_popular_today)

        val spanCount = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2
        val gridLayoutManager = GridLayoutManager(this, spanCount)
        recyclerView.layoutManager = gridLayoutManager
        adapter = GalleryCardAdapter()
        recyclerView.adapter = adapter

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoading || currentPage >= totalPages) return
                val lastVisible = gridLayoutManager.findLastVisibleItemPosition()
                if (lastVisible >= items.size - 6) {
                    loadPage(currentPage + 1, reset = false)
                }
            }
        })

        swipeRefresh.setOnRefreshListener { reloadFromFirstPage(bypassCache = true) }

        searchGo.setOnClickListener { submitSearch() }
        searchInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                submitSearch()
                true
            } else {
                false
            }
        }

        val selectSort: (NhentaiSort) -> Unit = { sort ->
            if (currentSort != sort) {
                currentSort = sort
                updateSortChips()
                reloadFromFirstPage()
            } else {
                updateSortChips()
            }
        }
        chipRecent.setOnClickListener { selectSort(NhentaiSort.RECENT) }
        chipPopular.setOnClickListener { selectSort(NhentaiSort.POPULAR) }
        chipPopularWeek.setOnClickListener { selectSort(NhentaiSort.POPULAR_WEEK) }
        chipPopularToday.setOnClickListener { selectSort(NhentaiSort.POPULAR_TODAY) }

        verifyBtn.setOnClickListener {
            webViewLauncher.launch(NhentaiWebViewActivity.createIntent(this, lastCloudflareUrl))
        }
        retryBtn.setOnClickListener { reloadFromFirstPage() }

        val initialQuery = intent.getStringExtra(EXTRA_INITIAL_QUERY)?.trim().orEmpty()
        if (initialQuery.isNotEmpty()) {
            currentQuery = initialQuery
            searchInput.setText(initialQuery)
        }
        updateSortChips()
        reloadFromFirstPage()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val q = intent.getStringExtra(EXTRA_INITIAL_QUERY)?.trim().orEmpty()
        if (q.isNotEmpty()) {
            currentQuery = q
            searchInput.setText(q)
            reloadFromFirstPage()
        }
    }

    override fun onDestroy() {
        NhentaiClient.latencyTracker.removeListener(this)
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onLatencyUpdated(sample: LatencySample, summary: LatencySummary) {
        mainHandler.post {
            if (!isFinishing) {
                updateLatencyPill(summary)
            }
        }
    }

    private fun updateLatencyPill(summary: LatencySummary) {
        val dotColor = LatencyColorPalette.forQuality(summary.quality)
        val msText = if (summary.latestMs > 0L) "${summary.latestMs}ms" else "--ms"
        val ssb = SpannableStringBuilder("● $msText")
        ssb.setSpan(ForegroundColorSpan(dotColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        latencyPill.text = ssb
    }

    private fun updateSortChips() {
        chipRecent.isChecked = currentSort == NhentaiSort.RECENT
        chipPopular.isChecked = currentSort == NhentaiSort.POPULAR
        chipPopularWeek.isChecked = currentSort == NhentaiSort.POPULAR_WEEK
        chipPopularToday.isChecked = currentSort == NhentaiSort.POPULAR_TODAY
    }

    private fun submitSearch() {
        hideKeyboard()
        val raw = searchInput.text?.toString()?.trim().orEmpty()
        val directId = NhentaiParser.extractDirectGalleryId(raw)
        if (directId != null) {
            startActivity(NhentaiDetailActivity.createIntent(this, directId))
            return
        }
        currentQuery = raw
        reloadFromFirstPage()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun reloadFromFirstPage(bypassCache: Boolean = false) {
        currentPage = 0
        totalPages = 1
        loadPage(1, reset = true, bypassCache = bypassCache)
    }

    private fun loadPage(page: Int, reset: Boolean, bypassCache: Boolean = false) {
        val token = ++requestToken
        isLoading = true
        if (reset) {
            stateGroup.visibility = View.GONE
            if (!swipeRefresh.isRefreshing && items.isEmpty()) {
                loadingView.visibility = View.VISIBLE
            }
        }

        val querySnapshot = currentQuery
        val sortSnapshot = currentSort

        ioExecutor.execute {
            try {
                val result = client.fetchList(querySnapshot, sortSnapshot, page, bypassCache = bypassCache)
                mainHandler.post {
                    if (isFinishing || token != requestToken) return@post
                    isLoading = false
                    swipeRefresh.isRefreshing = false
                    loadingView.visibility = View.GONE

                    if (reset) {
                        items.clear()
                    }
                    val existingIds = items.mapTo(HashSet()) { it.id }
                    for (g in result.galleries) {
                        if (existingIds.add(g.id)) {
                            items.add(g)
                        }
                    }
                    currentPage = result.currentPage
                    totalPages = result.totalPages
                    adapter.notifyDataSetChanged()

                    if (items.isEmpty()) {
                        showState(getString(R.string.enh_nhentai_empty), showVerify = false)
                    } else {
                        stateGroup.visibility = View.GONE
                    }
                }
            } catch (cf: NhentaiCloudflareException) {
                mainHandler.post {
                    if (isFinishing || token != requestToken) return@post
                    isLoading = false
                    swipeRefresh.isRefreshing = false
                    loadingView.visibility = View.GONE
                    lastCloudflareUrl = cf.targetUrl.ifBlank { "${NhentaiParser.BASE_URL}/" }
                    if (items.isEmpty() || reset) {
                        items.clear()
                        adapter.notifyDataSetChanged()
                        showState(getString(R.string.enh_nhentai_cloudflare_required), showVerify = true)
                    }
                }
            } catch (e: Throwable) {
                mainHandler.post {
                    if (isFinishing || token != requestToken) return@post
                    isLoading = false
                    swipeRefresh.isRefreshing = false
                    loadingView.visibility = View.GONE
                    if (items.isEmpty() || reset) {
                        items.clear()
                        adapter.notifyDataSetChanged()
                        showState(e.message ?: getString(R.string.error_unknown), showVerify = true)
                    }
                }
            }
        }
    }

    private fun showState(message: String, showVerify: Boolean) {
        stateGroup.visibility = View.VISIBLE
        stateText.text = message
        verifyBtn.visibility = if (showVerify) View.VISIBLE else View.GONE
    }

    private inner class GalleryCardAdapter : RecyclerView.Adapter<GalleryCardVH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GalleryCardVH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.enh_item_nhentai_card, parent, false)
            return GalleryCardVH(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: GalleryCardVH, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            if (!item.languageCode.isNullOrBlank()) {
                holder.lang.visibility = View.VISIBLE
                holder.lang.text = item.languageCode
            } else {
                holder.lang.visibility = View.GONE
            }
            if (item.numPages > 0) {
                holder.pages.visibility = View.VISIBLE
                holder.pages.text = "${item.numPages}P"
            } else {
                holder.pages.visibility = View.GONE
            }
            NhentaiClient.loadThumb(client, holder.thumb, item.thumbUrl)
            holder.itemView.setOnClickListener {
                startActivity(NhentaiDetailActivity.createIntent(this@NhentaiBrowseActivity, item.id, item.title))
            }
        }
    }

    private class GalleryCardVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val thumb: ImageView = itemView.findViewById(R.id.enh_nh_card_thumb)
        val lang: TextView = itemView.findViewById(R.id.enh_nh_card_lang)
        val pages: TextView = itemView.findViewById(R.id.enh_nh_card_pages)
        val title: TextView = itemView.findViewById(R.id.enh_nh_card_title)
    }

    companion object {
        const val EXTRA_INITIAL_QUERY = "extra_initial_query"

        @JvmStatic
        fun createIntent(context: Context, initialQuery: String? = null): Intent =
            Intent(context, NhentaiBrowseActivity::class.java).apply {
                if (!initialQuery.isNullOrBlank()) {
                    putExtra(EXTRA_INITIAL_QUERY, initialQuery)
                }
            }
    }
}
