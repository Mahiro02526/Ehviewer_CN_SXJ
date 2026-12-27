package com.hippo.ehviewer.enhancements.source.nhentai

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * Color helper shared across all latency visualizations and toolbar pills.
 */
object LatencyColorPalette {
    const val COLOR_IDLE = 0xFF9E9E9E.toInt()
    const val COLOR_EXCELLENT = 0xFF00C853.toInt() // emerald green
    const val COLOR_GOOD = 0xFF26A69A.toInt()      // teal
    const val COLOR_FAIR = 0xFFFFB300.toInt()      // amber
    const val COLOR_SLOW = 0xFFFF5252.toInt()      // coral red
    const val COLOR_DNS = 0xFF00BCD4.toInt()       // cyan
    const val COLOR_TCP = 0xFF448AFF.toInt()       // blue
    const val COLOR_TLS = 0xFFAB47BC.toInt()       // purple
    const val COLOR_TTFB = 0xFFFFB300.toInt()      // amber

    fun forQuality(quality: ConnectionQuality): Int = when (quality) {
        ConnectionQuality.IDLE -> COLOR_IDLE
        ConnectionQuality.EXCELLENT -> COLOR_EXCELLENT
        ConnectionQuality.GOOD -> COLOR_GOOD
        ConnectionQuality.FAIR -> COLOR_FAIR
        ConnectionQuality.SLOW, ConnectionQuality.DEGRADED -> COLOR_SLOW
    }

    fun forLatencyMs(ms: Long, success: Boolean = true): Int {
        if (!success) return COLOR_SLOW
        if (ms < 0L) return COLOR_IDLE
        return when {
            ms < 150L -> COLOR_EXCELLENT
            ms < 350L -> COLOR_GOOD
            ms < 700L -> COLOR_FAIR
            else -> COLOR_SLOW
        }
    }
}

/**
 * Animated route visualizer showing live hop path:
 *   Device ──(DNS+TCP/TLS)──▶ Edge/H2 ──(TTFB)──▶ nhentai/CDN
 * with a glowing traveling pulse whose speed and color reflect real-time latency.
 */
class RoutePathView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = 0x44888888
        strokeCap = Paint.Cap.ROUND
    }
    private val activeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = LatencyColorPalette.COLOR_EXCELLENT
        strokeCap = Paint.Cap.ROUND
    }
    private val nodeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val nodeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(11.5f)
        color = 0xFFBBBBBB.toInt()
    }
    private val metricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(11f)
        isFakeBoldText = true
        color = LatencyColorPalette.COLOR_EXCELLENT
    }
    private val nodeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(10.5f)
        isFakeBoldText = true
        color = Color.WHITE
    }

    private var pulseFraction: Float = 0f
    private var handshakeLabel: String = "--"
    private var ttfbLabel: String = "--"
    private var protocolBadge: String = "H2"
    private var targetHostLabel: String = "nhentai.net"
    private var accentColor: Int = LatencyColorPalette.COLOR_IDLE
    private var animator: ValueAnimator? = null

    fun updateFromSummary(summary: LatencySummary) {
        val sample = summary.latestSample
        accentColor = LatencyColorPalette.forQuality(summary.quality)
        activeLinePaint.color = accentColor
        metricPaint.color = accentColor

        if (sample == null) {
            handshakeLabel = "--"
            ttfbLabel = "--"
            protocolBadge = "H2"
            targetHostLabel = "nhentai.net"
            stopPulse()
        } else {
            val hs = sample.dnsMs + sample.tcpMs + sample.tlsMs
            handshakeLabel = if (sample.reusedConnection) "0ms (warm)" else "${hs}ms"
            ttfbLabel = if (sample.success) "${sample.ttfbMs.coerceAtLeast(1L)}ms" else "ERR"
            protocolBadge = when {
                sample.protocol.contains("h2", ignoreCase = true) -> "H2"
                sample.protocol.contains("h3", ignoreCase = true) -> "H3"
                else -> "1.1"
            }
            targetHostLabel = sample.host.removeSuffix(".nhentai.net").let {
                if (it == "nhentai.net" || it.isBlank()) "nhentai.net" else "$it.nh"
            }
            val durationMs = when (summary.quality) {
                ConnectionQuality.EXCELLENT -> 1100L
                ConnectionQuality.GOOD -> 1600L
                ConnectionQuality.FAIR -> 2200L
                else -> 3000L
            }
            startPulse(durationMs)
        }
        invalidate()
    }

    private fun startPulse(durationMs: Long) {
        if (animator?.isRunning == true && animator?.duration == durationMs) return
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                pulseFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        animator?.cancel()
        animator = null
        pulseFraction = 0f
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padX = dp(38f)
        val cy = h * 0.52f
        val r = dp(17f)

        val x0 = padX
        val x1 = w * 0.5f
        val x2 = w - padX

        // Track lines
        canvas.drawLine(x0 + r, cy, x1 - r, cy, trackPaint)
        canvas.drawLine(x1 + r, cy, x2 - r, cy, trackPaint)

        // Active glowing pulse along full route
        if (animator != null) {
            val px = x0 + (x2 - x0) * pulseFraction
            pulsePaint.color = (accentColor and 0x00FFFFFF) or 0x44000000
            canvas.drawCircle(px, cy, dp(9f), pulsePaint)
            pulsePaint.color = accentColor
            canvas.drawCircle(px, cy, dp(4.5f), pulsePaint)
        }

        // Segment latency labels above wires
        canvas.drawText(handshakeLabel, (x0 + x1) / 2f, cy - dp(12f), metricPaint)
        canvas.drawText(ttfbLabel, (x1 + x2) / 2f, cy - dp(12f), metricPaint)

        // Draw 3 nodes: Device -> Edge/TLS -> Target
        drawNode(canvas, x0, cy, r, "APP", "Device", 0xFF3949AB.toInt())
        drawNode(canvas, x1, cy, r, protocolBadge, "TLS/Edge", accentColor)
        drawNode(canvas, x2, cy, r, "CDN", targetHostLabel, 0xFF00897B.toInt())
    }

    private fun drawNode(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        badge: String,
        caption: String,
        color: Int
    ) {
        nodeFillPaint.color = color
        canvas.drawCircle(cx, cy, r, nodeFillPaint)
        nodeRingPaint.color = (color and 0x00FFFFFF) or 0x66000000
        canvas.drawCircle(cx, cy, r + dp(3f), nodeRingPaint)
        canvas.drawText(badge, cx, cy + dp(4f), nodeTextPaint)
        canvas.drawText(caption, cx, cy + r + dp(15f), labelPaint)
    }
}

/**
 * Smooth gradient-filled real-time latency sparkline with p50 / p95 dashed guide lines.
 */
class LatencySparklineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = LatencyColorPalette.COLOR_EXCELLENT
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = 0x55888888
        pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10.5f)
        color = 0xFF999999.toInt()
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(13f)
        color = 0xFF999999.toInt()
    }

    private var samples: List<LatencySample> = emptyList()
    private var p50Ms: Long = -1L
    private var p95Ms: Long = -1L
    private var emptyMessage: String = "Tap Race All Nodes or Live Pulse to measure latency"

    fun setData(recentSamples: List<LatencySample>, summary: LatencySummary, emptyHint: String? = null) {
        samples = recentSamples.takeLast(40)
        p50Ms = summary.p50Ms
        p95Ms = summary.p95Ms
        if (!emptyHint.isNullOrBlank()) emptyMessage = emptyHint
        linePaint.color = LatencyColorPalette.forQuality(summary.quality)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (samples.isEmpty()) {
            canvas.drawText(emptyMessage, w / 2f, h / 2f + dp(4f), emptyPaint)
            return
        }

        val padLeft = dp(10f)
        val padRight = dp(48f)
        val padTop = dp(14f)
        val padBottom = dp(14f)
        val chartW = (w - padLeft - padRight).coerceAtLeast(1f)
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

        val maxVal = max(
            120L,
            (samples.maxOf { it.effectiveRttMs } * 1.15f).toLong()
        ).toFloat()

        fun yFor(ms: Long): Float {
            val ratio = (ms.coerceAtLeast(0L).toFloat() / maxVal).coerceIn(0f, 1f)
            return padTop + chartH * (1f - ratio)
        }

        // Draw p50 and p95 dashed guide lines
        if (p50Ms > 0L) {
            val y50 = yFor(p50Ms)
            canvas.drawLine(padLeft, y50, w - padRight, y50, guidePaint)
            canvas.drawText("p50 ${p50Ms}ms", w - padRight + dp(4f), y50 + dp(3.5f), textPaint)
        }
        if (p95Ms > 0L && p95Ms != p50Ms) {
            val y95 = yFor(p95Ms)
            canvas.drawLine(padLeft, y95, w - padRight, y95, guidePaint)
            canvas.drawText("p95 ${p95Ms}ms", w - padRight + dp(4f), y95 + dp(3.5f), textPaint)
        }

        val linePath = Path()
        val fillPath = Path()
        val stepX = if (samples.size <= 1) 0f else chartW / (samples.size - 1).toFloat()

        samples.forEachIndexed { i, s ->
            val x = if (samples.size == 1) padLeft + chartW / 2f else padLeft + stepX * i
            val y = yFor(s.effectiveRttMs)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, padTop + chartH)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            if (i == samples.lastIndex) {
                fillPath.lineTo(x, padTop + chartH)
                fillPath.close()
            }
        }

        val baseColor = linePaint.color
        fillPaint.shader = LinearGradient(
            0f,
            padTop,
            0f,
            padTop + chartH,
            (baseColor and 0x00FFFFFF) or 0x55000000,
            (baseColor and 0x00FFFFFF) or 0x05000000,
            Shader.TileMode.CLAMP
        )
        if (samples.size >= 2) {
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)
        }

        // Draw individual colored sample dots
        samples.forEachIndexed { i, s ->
            val x = if (samples.size == 1) padLeft + chartW / 2f else padLeft + stepX * i
            val y = yFor(s.effectiveRttMs)
            dotPaint.color = LatencyColorPalette.forLatencyMs(s.effectiveRttMs, s.success)
            val radius = if (i == samples.lastIndex) dp(4.2f) else dp(2.8f)
            canvas.drawCircle(x, y, radius, dotPaint)
        }
    }
}

/**
 * Stacked horizontal waterfall breakdown bar showing DNS + TCP + TLS + TTFB proportions.
 */
class PhaseBreakdownBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x33888888
    }
    private val clipPath = Path()
    private val barRect = RectF()

    private var dnsMs: Long = 0L
    private var tcpMs: Long = 0L
    private var tlsMs: Long = 0L
    private var ttfbMs: Long = 0L

    fun setPhases(dns: Long, tcp: Long, tls: Long, ttfb: Long) {
        dnsMs = dns.coerceAtLeast(0L)
        tcpMs = tcp.coerceAtLeast(0L)
        tlsMs = tls.coerceAtLeast(0L)
        ttfbMs = ttfb.coerceAtLeast(0L)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val radius = min(h / 2f, dp(8f))
        barRect.set(0f, 0f, w, h)
        canvas.drawRoundRect(barRect, radius, radius, bgPaint)

        val total = dnsMs + tcpMs + tlsMs + ttfbMs
        if (total <= 0L) return

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(barRect, radius, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)

        var x = 0f
        val segments = listOf(
            dnsMs to LatencyColorPalette.COLOR_DNS,
            tcpMs to LatencyColorPalette.COLOR_TCP,
            tlsMs to LatencyColorPalette.COLOR_TLS,
            ttfbMs to LatencyColorPalette.COLOR_TTFB
        )
        for ((value, color) in segments) {
            if (value <= 0L) continue
            val segW = (value.toFloat() / total.toFloat()) * w
            barPaint.color = color
            canvas.drawRect(x, 0f, x + segW, h, barPaint)
            x += segW
        }
        canvas.restore()
    }
}
