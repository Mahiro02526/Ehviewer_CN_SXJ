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
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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
 * nhentai.net Browse & Search screen powered by API v2:
 * - Metric sort categories: Recent / Popular All-Time / Popular Month / Popular Week /
 *   Popular Today / Most Favorited (1k+ ♥) / Hall of Fame (5k+ ♥) / Long Reads (50P+)
 * - Curated example tag combination chips + full recipe picker dialog (tap to search, long-press to append)
 * - Keyword & tag search + direct 6-digit gallery ID / URL jump
 * - Live connection latency pill & visible in-app WebView Cloudflare verification flow
 */
class NhentaiBrowseActivity : EhActivity(), NetworkLatencyTracker.Listener {

    private data class TagComboPreset(
        val label: String,
        val query: String,
        val hint: String
    )

    private lateinit var client: NhentaiClient
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var latencyPill: TextView
    private lateinit var searchInput: EditText
    private lateinit var comboRow: LinearLayout
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var stateGroup: View
    private lateinit var stateText: TextView
    private lateinit var verifyBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var loadingView: ProgressBar

    private lateinit var sortChipMap: Map<NhentaiSort, Chip>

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
            reloadFromFirstPage(bypassCache = true)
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
        NhentaiTagTranslator.ensureDatabaseInitialized(this)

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
        val combosBtn = findViewById<Button>(R.id.enh_nh_search_combos_btn)
        comboRow = findViewById(R.id.enh_nh_combo_row)
        swipeRefresh = findViewById(R.id.enh_nh_swipe)
        recyclerView = findViewById(R.id.enh_nh_recycler)
        stateGroup = findViewById(R.id.enh_nh_state_group)
        stateText = findViewById(R.id.enh_nh_state_text)
        verifyBtn = findViewById(R.id.enh_nh_verify_btn)
        retryBtn = findViewById(R.id.enh_nh_retry_btn)
        loadingView = findViewById(R.id.enh_nh_loading)

        sortChipMap = linkedMapOf(
            NhentaiSort.RECENT to findViewById(R.id.enh_nh_chip_recent),
            NhentaiSort.POPULAR to findViewById(R.id.enh_nh_chip_popular),
            NhentaiSort.POPULAR_MONTH to findViewById(R.id.enh_nh_chip_popular_month),
            NhentaiSort.POPULAR_WEEK to findViewById(R.id.enh_nh_chip_popular_week),
            NhentaiSort.POPULAR_TODAY to findViewById(R.id.enh_nh_chip_popular_today),
            NhentaiSort.MOST_FAVORITED to findViewById(R.id.enh_nh_chip_most_favorited),
            NhentaiSort.HALL_OF_FAME to findViewById(R.id.enh_nh_chip_hall_of_fame),
            NhentaiSort.LONG_READS to findViewById(R.id.enh_nh_chip_long_reads)
        )

        populateQuickComboChips()
        combosBtn.setOnClickListener { showTagCombosDialog() }

        val spanCount = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2
        val gridLayoutManager = GridLayoutManager(this, spanCount)
        recyclerView.layoutManager = gridLayoutManager
        adapter = GalleryCardAdapter()
        recyclerView.adapter = adapter

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isLoading || currentPage >= totalPages) return
                val lastVisible = gridLayoutManager.findLastVisibleItemPosition()
                if (lastVisible >= items.size - 8) {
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
        for ((sort, chip) in sortChipMap) {
            chip.setOnClickListener { selectSort(sort) }
        }

        verifyBtn.setOnClickListener {
            webViewLauncher.launch(NhentaiWebViewActivity.createIntent(this, lastCloudflareUrl))
        }
        retryBtn.setOnClickListener { reloadFromFirstPage(bypassCache = true) }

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

    private fun populateQuickComboChips() {
        comboRow.removeAllViews()
        val density = resources.displayMetrics.density
        val label = TextView(this).apply {
            text = getString(R.string.enh_nhentai_tag_combos_inline_prefix)
            textSize = 11f
            setPadding(0, 0, (6 * density).toInt(), 0)
        }
        comboRow.addView(label)

        for (preset in QUICK_TAG_COMBOS) {
            val chip = Chip(this).apply {
                text = preset.label
                textSize = 11.5f
                isCheckable = false
                chipMinHeight = 30f * density
                setEnsureMinTouchTargetSize(false)
                setOnClickListener {
                    applyTagComboQuery(preset.query, append = false)
                }
                setOnLongClickListener {
                    applyTagComboQuery(preset.query, append = true)
                    Toast.makeText(
                        this@NhentaiBrowseActivity,
                        getString(R.string.enh_nhentai_tag_combo_appended, preset.label),
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (6 * density).toInt() }
            comboRow.addView(chip, lp)
        }
    }

    private fun showTagCombosDialog() {
        val labels = ALL_TAG_COMBOS.map { "${it.label}\n  ${it.query}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.enh_nhentai_tag_combos_dialog_title)
            .setItems(labels) { _, which ->
                val preset = ALL_TAG_COMBOS[which]
                applyTagComboQuery(preset.query, append = false)
            }
            .setNeutralButton(R.string.enh_nhentai_search_clear) { _, _ ->
                searchInput.setText("")
                currentQuery = ""
                reloadFromFirstPage()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyTagComboQuery(query: String, append: Boolean) {
        val next = if (append && !searchInput.text.isNullOrBlank()) {
            "${searchInput.text.toString().trim()} $query"
        } else {
            query
        }
        searchInput.setText(next)
        searchInput.setSelection(next.length)
        currentQuery = next
        if (!append) {
            hideKeyboard()
            reloadFromFirstPage()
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
        for ((sort, chip) in sortChipMap) {
            chip.isChecked = currentSort == sort
        }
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
            val favLabel = NhentaiTagTranslator.formatCompactCount(item.numFavorites)
            if (favLabel != null) {
                holder.favs.visibility = View.VISIBLE
                holder.favs.text = "♥ $favLabel"
            } else {
                holder.favs.visibility = View.GONE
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
        val favs: TextView = itemView.findViewById(R.id.enh_nh_card_favs)
        val title: TextView = itemView.findViewById(R.id.enh_nh_card_title)
    }

    companion object {
        const val EXTRA_INITIAL_QUERY = "extra_initial_query"

        private val ALL_TAG_COMBOS = listOf(
            TagComboPreset("中文全彩 · ZH Full Color", "language:chinese \"full color\"", "全彩汉化"),
            TagComboPreset("中文无修 · ZH Uncensored", "language:chinese uncensored", "无修正中文"),
            TagComboPreset("中文纯爱 · ZH Vanilla", "language:chinese \"sole female\" \"sole male\" -netorare", "单女主纯爱"),
            TagComboPreset("高藏中文 (1k+♥)", "language:chinese favorites:>=1000", "高收藏汉化"),
            TagComboPreset("长篇汉化 (50P+)", "language:chinese pages:>=50", "50页以上长篇"),
            TagComboPreset("近7天高分中文", "language:chinese uploaded:<7d favorites:>=200", "一周内高藏新作"),
            TagComboPreset("中文排除重口", "language:chinese -yaoi -guro -scat -netorare", "过滤常见雷点"),
            TagComboPreset("校园制服 · Schoolgirl", "language:chinese \"schoolgirl uniform\"", "女学生制服"),
            TagComboPreset("单行本 · Tankoubon", "language:chinese tankoubon", "中文单行本"),
            TagComboPreset("丝袜/过膝袜 · Stockings", "language:chinese stockings", "长筒袜/丝袜"),
            TagComboPreset("英文全彩高藏 · EN Color", "language:english \"full color\" favorites:>=1000", "高藏英文全彩"),
            TagComboPreset("无字版 · Speechless", "language:speechless favorites:>=500", "无文字高藏")
        )

        private val QUICK_TAG_COMBOS = ALL_TAG_COMBOS.take(7)

        @JvmStatic
        fun createIntent(context: Context, initialQuery: String? = null): Intent =
            Intent(context, NhentaiBrowseActivity::class.java).apply {
                if (!initialQuery.isNullOrBlank()) {
                    putExtra(EXTRA_INITIAL_QUERY, initialQuery)
                }
            }
    }
}
