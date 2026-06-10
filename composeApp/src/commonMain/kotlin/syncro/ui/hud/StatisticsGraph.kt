package syncro.ui.hud

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import syncro.app.game.GameViewModel
import syncro.domain.metrics.PerformanceSnapshot

private const val STATS_VISIBLE_FRACTION = 0.25f
private const val METRICS_SMOOTHING_WINDOW = 10
private const val VELOCITY_DOMAIN_MAX = 5f
private const val DEFAULT_VISIBLE_SAMPLES = 120  // (ticksPerInGameDay * STATS_VISIBLE_FRACTION).toInt()
private const val STATS_DOT_RADIUS_DP = 3.5f
private const val STATS_Y_MARGIN_FRACTION = 0.08f

private data class MetricAxisConfig(val domainFrom: Float, val domainTo: Float? = null)

private data class MetricSeries(
    val label: String,
    val color: Color,
    val extract: (PerformanceSnapshot) -> Float,
)

private val SERIES = listOf(
    MetricSeries("Cars",      HudPalette.StatLines[0]) { it.carCount.toFloat() },
    MetricSeries("Avg speed", HudPalette.StatLines[1]) { it.avgVelocity },
    MetricSeries("Avg queue", HudPalette.StatLines[2]) { it.avgQueueLength },
)

private val AXIS = listOf(
    MetricAxisConfig(domainFrom = 0f),
    MetricAxisConfig(domainFrom = 0f, domainTo = VELOCITY_DOMAIN_MAX),
    MetricAxisConfig(domainFrom = 0f, domainTo = 5f),
)

private fun formatValue(value: Float): String =
    if (abs(value) >= 10f || value == value.roundToInt().toFloat()) {
        value.roundToInt().toString()
    } else {
        ((value * 10f).roundToInt() / 10f).toString()
    }

private fun List<Float>.trailingSma(window: Int): List<Float> = mapIndexed { i, _ ->
    val from = maxOf(0, i - window + 1)
    subList(from, i + 1).average().toFloat()
}

@Composable
fun StatisticsGraph(viewModel: GameViewModel, frameNs: Long, modifier: Modifier = Modifier) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val scrollT = ((frameNs - renderFrame.lastTickNs).toDouble() / renderFrame.tickIntervalNs.toDouble())
        .coerceIn(0.0, 1.0).toFloat()
    val visibleSamples = (renderFrame.nextSnapshot.config.performanceHistorySize * STATS_VISIBLE_FRACTION).toInt()
    StatisticsGraph(
        metricsHistory = renderFrame.nextSnapshot.metricsHistory,
        scrollT = scrollT,
        visibleSamples = visibleSamples,
        modifier = modifier,
    )
}

/** Stateless rendering of the statistics graph for a given [metricsHistory]. */
@Composable
fun StatisticsGraph(
    metricsHistory: List<PerformanceSnapshot>,
    scrollT: Float,
    visibleSamples: Int = DEFAULT_VISIBLE_SAMPLES,
    modifier: Modifier = Modifier,
) {
    val latest = metricsHistory.lastOrNull()

    MaterialTheme(typography = rememberHudTypography()) {
        Column(
            modifier = modifier
                .width(220.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(HudPalette.StatGraphBackground)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            SERIES.forEach { series ->
                val value = latest?.let { series.extract(it) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(series.color),
                    )
                    Text(
                        text = " ${series.label}  ${value?.let { formatValue(it) } ?: "–"}",
                        color = HudPalette.StatGraphText,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            if (metricsHistory.size < 3) {
                Text(
                    text = "Collecting data…",
                    color = HudPalette.StatGraphTextDim,
                    style = MaterialTheme.typography.labelMedium,
                )
            } else {
                Canvas(modifier = Modifier.fillMaxWidth().height(96.dp).padding(top = 4.dp)) {
                    val w = size.width
                    val h = size.height
                    val tickWidthPx = w / visibleSamples

                    // P[N] = metricsHistory.last() is the Catmull-Rom lookahead (tangent only).
                    // Curve is drawn over metricsHistory.dropLast(1) = P[0..N-1].
                    val curveRaw = metricsHistory.dropLast(1)
                    val lookaheadSnap = metricsHistory.last()

                    val clipX = w - tickWidthPx
                    val strokeWidthPx = 2.dp.toPx()
                    val dotRadiusPx = STATS_DOT_RADIUS_DP.dp.toPx()

                    SERIES.indices.forEach { idx ->
                        val series = SERIES[idx]
                        val axis = AXIS[idx]

                        // Raw float values for the full curve series and the lookahead
                        val rawFull = curveRaw.map { series.extract(it) }
                        val rawLookahead = series.extract(lookaheadSnap)

                        // SMA smoothing over the full series; lookahead smoothed into the same window
                        val smoothedFull = rawFull.trailingSma(METRICS_SMOOTHING_WINDOW)
                        val smoothedLookahead = run {
                            val n = rawFull.size
                            val from = maxOf(0, n - METRICS_SMOOTHING_WINDOW + 1)
                            (rawFull.subList(from, n) + rawLookahead).average().toFloat()
                        }

                        // Visible window: last visibleSamples points (may be fewer if history is short)
                        val windowStart = maxOf(0, smoothedFull.size - visibleSamples)
                        val visibleCount = smoothedFull.size - windowStart
                        if (visibleCount < 2) return@forEach

                        // Autoscaling: yMin/yMax derived from visible values, clamped by MetricAxisConfig
                        val visibleSlice = smoothedFull.subList(windowStart, smoothedFull.size)
                        val visMin = visibleSlice.min()
                        val visMax = visibleSlice.max()
                        val yMin = minOf(axis.domainFrom, visMin)
                        val yMax = axis.domainTo?.let { maxOf(it, visMax) } ?: visMax
                        val ySpan = yMax - yMin

                        fun normalize(v: Float): Float =
                            if (ySpan < 1e-6f) 0.5f else ((v - yMin) / ySpan).coerceIn(0f, 1f)

                        // Normalize the full series so tangents at visible-window boundaries use
                        // out-of-window points without distortion
                        val normFull = smoothedFull.map { normalize(it) }
                        val normLookahead = normalize(smoothedLookahead)

                        // Canvas coordinate helpers.
                        // Right-alignment + scroll: head (absolute index smoothedFull.size-1) is at
                        // x = w when scrollT=0, scrolls left to w-tickWidthPx when scrollT=1.
                        // yOf maps [0,1] into [yMarginPx, h-yMarginPx] so the curve never touches
                        // the top or bottom edge.
                        val yMarginPx = h * STATS_Y_MARGIN_FRACTION
                        fun xOf(absK: Int): Float =
                            w - (smoothedFull.size - 1 - absK + scrollT) * tickWidthPx
                        fun yOf(norm: Float): Float =
                            yMarginPx + (h - 2f * yMarginPx) * (1f - norm)

                        // Catmull-Rom tangents in canvas space.
                        // x-component is always tickWidthPx (uniform spacing), half-step for first point.
                        // y-component: T[k].y = 0.5 * (yOf(normFull[k-1]) - yOf(normFull[k+1]))
                        //            = 0.5 * h * (normFull[k-1] - normFull[k+1])
                        fun tangentX(k: Int): Float = if (k == 0) 0.5f * tickWidthPx else tickWidthPx
                        fun tangentY(k: Int): Float = when {
                            k <= 0 ->
                                0.5f * h * (normFull[0] - normFull[1])
                            k >= smoothedFull.size - 1 ->
                                0.5f * h * (normFull[k - 1] - normLookahead)
                            else ->
                                0.5f * h * (normFull[k - 1] - normFull[k + 1])
                        }

                        // Build a cubic Bezier path over the visible segments.
                        // Catmull-Rom → Bezier: CP1 = P[k] + T[k]/3, CP2 = P[k+1] - T[k+1]/3
                        val path = Path()
                        path.moveTo(xOf(windowStart), yOf(normFull[windowStart]))

                        for (i in 0 until visibleCount - 1) {
                            val k = windowStart + i
                            val k1 = k + 1
                            val txK = tangentX(k)
                            val tyK = tangentY(k)
                            val txK1 = tangentX(k1)
                            val tyK1 = tangentY(k1)
                            path.cubicTo(
                                x1 = xOf(k) + txK / 3f,
                                y1 = yOf(normFull[k]) + tyK / 3f,
                                x2 = xOf(k1) - txK1 / 3f,
                                y2 = yOf(normFull[k1]) - tyK1 / 3f,
                                x3 = xOf(k1),
                                y3 = yOf(normFull[k1]),
                            )
                        }

                        // Clip the curve at clipX so the incoming last segment is hidden until it
                        // scrolls into view. The dot below covers the clip boundary.
                        clipRect(right = clipX) {
                            drawPath(path = path, color = series.color, style = Stroke(width = strokeWidthPx))
                        }

                        // Dot at clipX: y is the Bezier value of the last segment at s=scrollT.
                        // Since Bezier x is linear for uniform spacing, s=scrollT corresponds exactly
                        // to x=clipX, so the dot is always on the curve.
                        val lastK  = smoothedFull.size - 2
                        val lastK1 = smoothedFull.size - 1
                        val p0y  = yOf(normFull[lastK])
                        val p1y  = yOf(normFull[lastK1])
                        val cp1y = p0y + tangentY(lastK)  / 3f
                        val cp2y = p1y - tangentY(lastK1) / 3f
                        val s = scrollT; val ms = 1f - s
                        val dotY = ms*ms*ms*p0y + 3f*ms*ms*s*cp1y + 3f*ms*s*s*cp2y + s*s*s*p1y
                        drawCircle(color = series.color, radius = dotRadiusPx, center = Offset(clipX, dotY))
                    }
                }
            }
        }
    }
}
