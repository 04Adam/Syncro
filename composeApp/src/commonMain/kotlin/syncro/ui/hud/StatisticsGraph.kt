package syncro.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    MetricSeries("Cars", Color(0xFF3B82F6)) { it.carCount.toFloat() },
    MetricSeries("Avg speed", Color(0xFF22C55E)) { it.avgVelocity },
    MetricSeries("Avg queue", HudPalette.RushActive) { it.avgQueueLength },
)

/** Compact one-line value formatter: integers print plain, small floats keep one decimal. */
private fun formatValue(value: Float): String =
    if (abs(value) >= 10f || value == value.roundToInt().toFloat()) {
        value.roundToInt().toString()
    } else {
        val scaled = (value * 10f).roundToInt() / 10f
        scaled.toString()
    }

/**
 * Toggleable HUD overlay graphing the three live traffic metrics from
 * [GameState.metricsHistory]. Each series is normalised independently to [0, 1] over the
 * visible window so lines with very different magnitudes (car counts vs. fractional queue
 * lengths) stay readable on a single overlaid plot. Raw latest values appear in the legend.
 * No axes, grid, dots, or popups.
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
    val lines = SERIES.mapNotNull { series ->
        val values = metricsHistory.map { series.extract(it) }
        if (values.size < 2) return@mapNotNull null
        val min = values.min()
        val max = values.max()
        val span = max - min
        val normalised = values.map { v ->
            if (span <= 1e-6f) 0.5 else ((v - min) / span).toDouble().coerceIn(0.0, 1.0)
        }
        Line(
            label = series.label,
            values = normalised,
            color = SolidColor(series.color),
            drawStyle = DrawStyle.Stroke(width = 2.dp),
            curvedEdges = false,
        )
    }

    Column(
        modifier = modifier
            .width(220.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(HudPalette.ClockRim.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SERIES.forEach { series ->
                val value = latest?.let { series.extract(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(series.color),
                    )
                    Text(
                        text = " ${series.label} ${value?.let { formatValue(it) } ?: "–"}",
                        color = HudPalette.ClockFace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (lines.isEmpty()) {
            Text(
                text = "Collecting data…",
                color = HudPalette.ClockFace.copy(alpha = 0.7f),
                fontSize = 11.sp,
            )
        } else {
            LineChart(
                modifier = Modifier.fillMaxWidth().height(96.dp),
                data = lines,
                curvedEdges = false,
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
