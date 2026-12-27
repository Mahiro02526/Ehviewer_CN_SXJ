package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.ui.EhActivity
import java.util.concurrent.Executors

/**
 * Interactive Connection & Latency Monitor for nhentai.net:
 * - Animated Device -> TLS/Edge -> CDN route visualizer
 * - Real-time latency sparkline with p50 / p95 guides + jitter readout
 * - Stacked DNS / TCP / TLS / TTFB waterfall phase breakdown bar
 * - Concurrent Multi-CDN Node Race + 1-tap Shard Pinning (or Auto Fastest)
 * - Continuous Live Pulse heartbeat toggle, Cache/Stats reset & Copy Diagnostics Report
 */
class NhentaiNetworkMonitorActivity : EhActivity(), NetworkLatencyTracker.Listener {

    private enum class NodeCategory { ORIGIN, IMAGE_CDN, THUMB_CDN }

    private data class NodeRow(
        val host: String,
        val category: NodeCategory,
        val snapshot: HostHealthSnapshot,
        val isFastestInGroup: Boolean,
        val isPinned: Boolean
    )

    private lateinit var client: NhentaiClient
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pulseExecutor = Executors.newSingleThreadExecutor()

    private lateinit var bigRttView: TextView
    private lateinit var qualityBadge: TextView
    private lateinit var reuseBadge: TextView
    private lateinit var routePathView: RoutePathView
    private lateinit var sparklineView: LatencySparklineView
    private lateinit var statsStrip: TextView
    private lateinit var phaseBar: PhaseBreakdownBarView
    private lateinit var phaseLegend: TextView
    private lateinit var raceBtn: Button
    private lateinit var pulseBtn: Button
    private lateinit var resetBtn: Button
    private lateinit var dnsBtn: Button
    private lateinit var nodesRecycler: RecyclerView

    private val nodeRows = ArrayList<NodeRow>()
    private lateinit var nodeAdapter: NodeAdapter

    private var isRacing: Boolean = false
    private var livePulseEnabled: Boolean = false

    private val pulseRunnable = object : Runnable {
        override fun run() {
            if (!livePulseEnabled || isFinishing) return
            val targetHost = NhentaiClient.hostRanker.rankHosts(
                NhentaiParser.IMAGE_CDN_HOSTS,
                System.currentTimeMillis(),
                NhentaiClient.hostRanker.pinnedImageHost
            ).firstOrNull() ?: "nhentai.net"
            val path = NhentaiClient.defaultProbePathForHost(targetHost)
            pulseExecutor.execute {
                client.probeHost(targetHost, path)
            }
            mainHandler.postDelayed(this, LIVE_PULSE_INTERVAL_MS)
        }
    }

    override fun getThemeResId(theme: Int): Int = when (theme) {
        Settings.THEME_DARK -> R.style.AppTheme_Main_Dark
        Settings.THEME_BLACK -> R.style.AppTheme_Main_Black
        else -> R.style.AppTheme_Main
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.enh_activity_nhentai_network)

        client = NhentaiClient(this)

        val toolbar = findViewById<Toolbar>(R.id.enh_nh_net_toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.enh_nhentai_net_title)
        toolbar.setNavigationOnClickListener { finish() }

        findViewById<Button>(R.id.enh_nh_net_copy_report).setOnClickListener { copyDiagnosticsReport() }

        bigRttView = findViewById(R.id.enh_nh_net_big_rtt)
        qualityBadge = findViewById(R.id.enh_nh_net_quality_badge)
        reuseBadge = findViewById(R.id.enh_nh_net_reuse_badge)
        routePathView = findViewById(R.id.enh_nh_net_route_view)
        sparklineView = findViewById(R.id.enh_nh_net_sparkline)
        statsStrip = findViewById(R.id.enh_nh_net_stats_strip)
        phaseBar = findViewById(R.id.enh_nh_net_phase_bar)
        phaseLegend = findViewById(R.id.enh_nh_net_phase_legend)
        raceBtn = findViewById(R.id.enh_nh_net_race_btn)
        pulseBtn = findViewById(R.id.enh_nh_net_pulse_btn)
        resetBtn = findViewById(R.id.enh_nh_net_reset_btn)
        dnsBtn = findViewById(R.id.enh_nh_net_dns_btn)
        nodesRecycler = findViewById(R.id.enh_nh_net_nodes_recycler)

        nodesRecycler.layoutManager = LinearLayoutManager(this)
        nodeAdapter = NodeAdapter()
        nodesRecycler.adapter = nodeAdapter

        raceBtn.setOnClickListener { startNodeRace() }
        pulseBtn.setOnClickListener { toggleLivePulse() }
        resetBtn.setOnClickListener {
            NhentaiClient.clearAllCachesAndStats()
            NhentaiClient.setPinnedImageHost(this, null)
            NhentaiClient.setPinnedThumbHost(this, null)
            refreshAllUi()
            Toast.makeText(this, R.string.enh_nhentai_net_reset_done, Toast.LENGTH_SHORT).show()
        }
        dnsBtn.setOnClickListener {
            val nextMode = (EnhancementSettings.getNhentaiDnsMode(this) + 1) % 3
            NhentaiClient.setDnsMode(this, nextMode)
            updateDnsButtonLabel()
            startNodeRace()
        }
        updateDnsButtonLabel()

        NhentaiClient.latencyTracker.addListener(this)
        refreshAllUi()

        // Automatically run an initial node race if no samples have been recorded yet
        if (NhentaiClient.latencyTracker.getSummary().sampleCount == 0) {
            startNodeRace()
        }
    }

    override fun onPause() {
        super.onPause()
        if (livePulseEnabled) {
            setLivePulse(false)
        }
    }

    override fun onDestroy() {
        setLivePulse(false)
        NhentaiClient.latencyTracker.removeListener(this)
        pulseExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onLatencyUpdated(sample: LatencySample, summary: LatencySummary) {
        mainHandler.post {
            if (!isFinishing) {
                refreshAllUi()
            }
        }
    }

    private fun updateDnsButtonLabel() {
        val labelRes = when (EnhancementSettings.getNhentaiDnsMode(this)) {
            EnhancementSettings.NHENTAI_DNS_CLOUDFLARE_DOH -> R.string.enh_nhentai_net_dns_cloudflare
            EnhancementSettings.NHENTAI_DNS_GOOGLE_DOH -> R.string.enh_nhentai_net_dns_google
            else -> R.string.enh_nhentai_net_dns_system
        }
        dnsBtn.text = getString(labelRes)
    }

    private fun startNodeRace() {
        if (isRacing) return
        isRacing = true
        raceBtn.isEnabled = false
        raceBtn.text = getString(R.string.enh_nhentai_net_racing)
        client.raceAllNodes(
            onNodeCompleted = { _, _, _ ->
                if (!isFinishing) refreshNodesList()
            },
            onAllDone = {
                if (!isFinishing) {
                    isRacing = false
                    raceBtn.isEnabled = true
                    raceBtn.text = getString(R.string.enh_nhentai_net_race_all)
                    refreshAllUi()
                }
            }
        )
    }

    private fun toggleLivePulse() {
        setLivePulse(!livePulseEnabled)
    }

    private fun setLivePulse(enabled: Boolean) {
        livePulseEnabled = enabled
        mainHandler.removeCallbacks(pulseRunnable)
        pulseBtn.text = getString(
            if (enabled) R.string.enh_nhentai_net_live_pulse_on
            else R.string.enh_nhentai_net_live_pulse_off
        )
        if (enabled) {
            mainHandler.post(pulseRunnable)
        }
    }

    private fun copyDiagnosticsReport() {
        val ranker = NhentaiClient.hostRanker
        val report = NetworkLatencyTracker.formatDiagnosticsReport(
            summary = NhentaiClient.latencyTracker.getSummary(),
            originSnapshot = ranker.getSnapshot("nhentai.net"),
            imageSnapshots = ranker.getSnapshots(NhentaiParser.IMAGE_CDN_HOSTS),
            thumbSnapshots = ranker.getSnapshots(NhentaiParser.THUMB_CDN_HOSTS),
            pinnedImageHost = ranker.pinnedImageHost,
            pinnedThumbHost = ranker.pinnedThumbHost
        )
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("nhentai_diagnostics", report))
        Toast.makeText(this, R.string.enh_nhentai_net_report_copied, Toast.LENGTH_SHORT).show()
    }

    private fun refreshAllUi() {
        val summary = NhentaiClient.latencyTracker.getSummary()
        val recent = NhentaiClient.latencyTracker.getRecentSamples()
        val color = LatencyColorPalette.forQuality(summary.quality)

        bigRttView.text = if (summary.latestMs > 0L) "${summary.latestMs} ms" else "-- ms"
        bigRttView.setTextColor(color)

        qualityBadge.text = summary.quality.name
        qualityBadge.background = GradientDrawable().apply {
            cornerRadius = 18f * resources.displayMetrics.density
            setColor(color)
        }

        reuseBadge.text = if (summary.sampleCount > 0) {
            getString(
                R.string.enh_nhentai_net_reuse_format,
                summary.latestProtocol.ifBlank { "h2" }.uppercase(),
                summary.reuseRatePct,
                summary.successRatePct
            )
        } else {
            ""
        }

        routePathView.updateFromSummary(summary)
        sparklineView.setData(
            recentSamples = recent,
            summary = summary,
            emptyHint = getString(R.string.enh_nhentai_net_sparkline_empty)
        )

        statsStrip.text = if (summary.p50Ms > 0L) {
            getString(
                R.string.enh_nhentai_net_stats_format,
                summary.minMs,
                summary.p50Ms,
                summary.p95Ms,
                summary.jitterMs,
                summary.sampleCount
            )
        } else {
            getString(R.string.enh_nhentai_net_stats_empty)
        }

        phaseBar.setPhases(summary.avgDnsMs, summary.avgTcpMs, summary.avgTlsMs, summary.avgTtfbMs)
        phaseLegend.text = getString(
            R.string.enh_nhentai_net_phase_legend_format,
            summary.avgDnsMs,
            summary.avgTcpMs,
            summary.avgTlsMs,
            summary.avgTtfbMs
        )

        refreshNodesList()
    }

    private fun refreshNodesList() {
        val ranker = NhentaiClient.hostRanker
        val now = System.currentTimeMillis()
        nodeRows.clear()

        // Origin
        val originSnap = ranker.getSnapshot("nhentai.net")
        nodeRows.add(NodeRow("nhentai.net", NodeCategory.ORIGIN, originSnap, false, false))

        // Image CDN shards sorted by rank
        val rankedImg = ranker.rankHosts(NhentaiParser.IMAGE_CDN_HOSTS, now, ranker.pinnedImageHost)
        val fastestImg = rankedImg.firstOrNull {
            val s = ranker.getSnapshot(it)
            s.ewmaMs > 0L && !s.isQuarantined(now)
        }
        for (h in rankedImg) {
            val s = ranker.getSnapshot(h)
            nodeRows.add(
                NodeRow(
                    host = h,
                    category = NodeCategory.IMAGE_CDN,
                    snapshot = s,
                    isFastestInGroup = h == fastestImg,
                    isPinned = h.equals(ranker.pinnedImageHost, ignoreCase = true)
                )
            )
        }

        // Thumb CDN shards sorted by rank
        val rankedThumb = ranker.rankHosts(NhentaiParser.THUMB_CDN_HOSTS, now, ranker.pinnedThumbHost)
        val fastestThumb = rankedThumb.firstOrNull {
            val s = ranker.getSnapshot(it)
            s.ewmaMs > 0L && !s.isQuarantined(now)
        }
        for (h in rankedThumb) {
            val s = ranker.getSnapshot(h)
            nodeRows.add(
                NodeRow(
                    host = h,
                    category = NodeCategory.THUMB_CDN,
                    snapshot = s,
                    isFastestInGroup = h == fastestThumb,
                    isPinned = h.equals(ranker.pinnedThumbHost, ignoreCase = true)
                )
            )
        }

        nodeAdapter.notifyDataSetChanged()
    }

    private inner class NodeAdapter : RecyclerView.Adapter<NodeVH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NodeVH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.enh_item_nhentai_node, parent, false)
            return NodeVH(view)
        }

        override fun getItemCount(): Int = nodeRows.size

        override fun onBindViewHolder(holder: NodeVH, position: Int) {
            val row = nodeRows[position]
            val snap = row.snapshot
            val now = System.currentTimeMillis()
            val quarantined = snap.isQuarantined(now)

            val roleTag = when (row.category) {
                NodeCategory.ORIGIN -> "Origin / API"
                NodeCategory.IMAGE_CDN -> "Image CDN"
                NodeCategory.THUMB_CDN -> "Thumb CDN"
            }
            holder.hostText.text = row.host

            val rttVal = snap.ewmaMs
            val color = when {
                quarantined -> LatencyColorPalette.COLOR_SLOW
                rttVal > 0L -> LatencyColorPalette.forLatencyMs(rttVal, true)
                else -> LatencyColorPalette.COLOR_IDLE
            }
            holder.rttText.text = if (rttVal > 0L) "${rttVal} ms" else "-- ms"
            holder.rttText.setTextColor(color)

            holder.bar.progressTintList = ColorStateList.valueOf(color)
            holder.bar.progress = if (rttVal > 0L) rttVal.toInt().coerceIn(20, 1000) else 0

            val badgeText = when {
                row.isPinned -> "PINNED"
                quarantined -> "COOLDOWN"
                row.isFastestInGroup -> "FASTEST"
                else -> null
            }
            if (badgeText != null) {
                holder.badge.visibility = View.VISIBLE
                holder.badge.text = badgeText
                holder.badge.background = GradientDrawable().apply {
                    cornerRadius = 10f * resources.displayMetrics.density
                    setColor(
                        when {
                            row.isPinned -> 0xFF3949AB.toInt()
                            quarantined -> LatencyColorPalette.COLOR_SLOW
                            else -> LatencyColorPalette.COLOR_EXCELLENT
                        }
                    )
                }
            } else {
                holder.badge.visibility = View.GONE
            }

            val total = snap.successCount + snap.failureCount
            val metaText = if (total > 0) {
                "$roleTag  •  last ${snap.lastMs}ms  •  ${snap.successRatePct()}% ok ($total)"
            } else {
                "$roleTag  •  not probed yet"
            }
            holder.metaText.text = metaText

            holder.itemView.setOnClickListener {
                when (row.category) {
                    NodeCategory.IMAGE_CDN -> {
                        val next = if (row.isPinned) null else row.host
                        NhentaiClient.setPinnedImageHost(this@NhentaiNetworkMonitorActivity, next)
                        Toast.makeText(
                            this@NhentaiNetworkMonitorActivity,
                            if (next != null) getString(R.string.enh_nhentai_net_pinned_toast, next)
                            else getString(R.string.enh_nhentai_net_auto_toast),
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshNodesList()
                    }
                    NodeCategory.THUMB_CDN -> {
                        val next = if (row.isPinned) null else row.host
                        NhentaiClient.setPinnedThumbHost(this@NhentaiNetworkMonitorActivity, next)
                        Toast.makeText(
                            this@NhentaiNetworkMonitorActivity,
                            if (next != null) getString(R.string.enh_nhentai_net_pinned_toast, next)
                            else getString(R.string.enh_nhentai_net_auto_toast),
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshNodesList()
                    }
                    NodeCategory.ORIGIN -> {
                        pulseExecutor.execute { client.probeHost("nhentai.net", "/favicon.ico") }
                    }
                }
            }
        }
    }

    private class NodeVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val hostText: TextView = itemView.findViewById(R.id.enh_nh_node_host)
        val badge: TextView = itemView.findViewById(R.id.enh_nh_node_badge)
        val rttText: TextView = itemView.findViewById(R.id.enh_nh_node_rtt)
        val bar: ProgressBar = itemView.findViewById(R.id.enh_nh_node_bar)
        val metaText: TextView = itemView.findViewById(R.id.enh_nh_node_meta)
    }

    companion object {
        private const val LIVE_PULSE_INTERVAL_MS = 2500L

        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, NhentaiNetworkMonitorActivity::class.java)
    }
}
