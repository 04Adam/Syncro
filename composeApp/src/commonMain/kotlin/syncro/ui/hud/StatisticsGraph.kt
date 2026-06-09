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
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import syncro.app.game.GameViewModel
import syncro.domain.metrics.PerformanceSnapshot

private data class MetricSeries(
    val label: String,
    val color: androidx.compose.ui.graphics.Color,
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

@Composable
fun StatisticsGraph(viewModel: GameViewModel, frameNs: Long, modifier: Modifier = Modifier) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    StatisticsGraph(
        metricsHistory = renderFrame.nextSnapshot.metricsHistory,
        frameNs = frameNs,
        modifier = modifier,
    )
}

/** Stateless rendering of the statistics graph for a given [metricsHistory]. */
@Composable
fun StatisticsGraph(
    metricsHistory: List<PerformanceSnapshot>,
    frameNs: Long,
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
                    // §5b: full Catmull-Rom rolling chart rendered here
                }
            }
        }
    }
}
