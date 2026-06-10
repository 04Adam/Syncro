package syncro.ui.hud

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import ir.ehsannarmani.compose_charts.LineChart
import ir.ehsannarmani.compose_charts.models.AnimationMode
import ir.ehsannarmani.compose_charts.models.DividerProperties
import ir.ehsannarmani.compose_charts.models.DotProperties
import ir.ehsannarmani.compose_charts.models.DrawStyle
import ir.ehsannarmani.compose_charts.models.GridProperties
import ir.ehsannarmani.compose_charts.models.HorizontalIndicatorProperties
import ir.ehsannarmani.compose_charts.models.LabelHelperProperties
import ir.ehsannarmani.compose_charts.models.LabelProperties
import ir.ehsannarmani.compose_charts.models.Line
import ir.ehsannarmani.compose_charts.models.PopupProperties
import kotlin.math.abs
import kotlin.math.roundToInt
import syncro.app.game.GameViewModel
import syncro.domain.metrics.PerformanceSnapshot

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

/** Compact value formatter: integers print plain, small values keep one decimal. */
private fun formatValue(value: Float): String =
    if (abs(value) >= 10f || value == value.roundToInt().toFloat()) {
        value.roundToInt().toString()
    } else {
        ((value * 10f).roundToInt() / 10f).toString()
    }

/**
 * Toggleable HUD overlay graphing the three live traffic metrics from
 * [GameState.metricsHistory]. Each series is normalised independently to [0, 1] over the
 * visible window so lines with very different magnitudes stay readable on a single overlaid
 * plot. Raw latest values appear in the legend. Kept minimal — no axes, grid, dots, or popups.
 */
@Composable
fun StatisticsGraph(viewModel: GameViewModel, modifier: Modifier = Modifier) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    StatisticsGraph(metricsHistory = renderFrame.nextSnapshot.metricsHistory, modifier = modifier)
}

/** Stateless rendering of the statistics graph for a given [metricsHistory]. */
@Composable
fun StatisticsGraph(metricsHistory: List<PerformanceSnapshot>, modifier: Modifier = Modifier) {
    val latest = metricsHistory.lastOrNull()
    // Stable per-series stroke/gradient progress, pinned at full (1f). Every update builds
    // a fresh Line; the library defaults its progress to Animatable(0f) and only snaps it
    // back to 1f from a LaunchedEffect, which leaves one empty frame per update — the
    // "flash". Reusing animatables that start at 1f means the curve is always fully drawn,
    // so each new state appears smoothly with no blink.
    val progress = remember {
        SERIES.associate { it.label to (Animatable(1f) to Animatable(1f)) }
    }
    val lines = SERIES.mapNotNull { series ->
        val values = metricsHistory.map { series.extract(it) }
        if (values.size < 2) return@mapNotNull null
        val min = values.min()
        val max = values.max()
        val span = max - min
        val normalised = values.map { v ->
            if (span <= 1e-6f) 0.5 else ((v - min) / span).toDouble().coerceIn(0.0, 1.0)
        }
        val (stroke, gradient) = progress.getValue(series.label)
        Line(
            label = series.label,
            values = normalised,
            color = SolidColor(series.color),
            drawStyle = DrawStyle.Stroke(width = 2.dp),
            curvedEdges = true,
            strokeProgress = stroke,
            gradientProgress = gradient,
        )
    }

    MaterialTheme(typography = rememberHudTypography()) {
        Column(
            modifier = modifier
                .width(220.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(HudPalette.StatGraphBackground)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            // Legend stacked vertically: one statistic per row so a label never wraps onto a
            // second line, regardless of value length or panel width.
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

            if (lines.isEmpty()) {
                Text(
                    text = "Collecting data…",
                    color = HudPalette.StatGraphTextDim,
                    style = MaterialTheme.typography.labelMedium,
                )
            } else {
                LineChart(
                    modifier = Modifier.fillMaxWidth().height(96.dp).padding(top = 4.dp),
                    data = lines,
                    curvedEdges = true,
                    animationMode = AnimationMode.None,
                    minValue = 0.0,
                    maxValue = 1.0,
                    gridProperties = GridProperties(enabled = false),
                    dividerProperties = DividerProperties(enabled = false),
                    indicatorProperties = HorizontalIndicatorProperties(enabled = false),
                    labelHelperProperties = LabelHelperProperties(enabled = false),
                    labelProperties = LabelProperties(enabled = false),
                    popupProperties = PopupProperties(enabled = false),
                    dotsProperties = DotProperties(enabled = false),
                )
            }
        }
    }
}
