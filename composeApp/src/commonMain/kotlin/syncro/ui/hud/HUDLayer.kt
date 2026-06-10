package syncro.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import syncro.app.game.GamePhase
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import syncro.app.game.GameViewModel
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.PlayerAction

@Composable
fun HUDLayer (
    viewModel : GameViewModel,
    modifier : Modifier = Modifier
    ){

    // HUD statistics overlay —  each Box placed on top of the other in each of two columns

    BoxWithConstraints( modifier = modifier ) {
        val paddingMultiplier = 0.02f
        val widthPadding = minOf(maxWidth * paddingMultiplier, 12.dp)
        val heightPadding = minOf(maxHeight * paddingMultiplier, 12.dp)

        val renderFrame by viewModel.renderFrame.collectAsState()
        val gameState = renderFrame.nextSnapshot

        // Clock (and the night-only skip control) — top-left.
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = widthPadding, top = heightPadding),
        ) {
            Clock(
                viewModel = viewModel,
            )
            if (gameState.time.phase == DayPhase.NIGHT) {
                SkipToMorningButton(
                    isActive = gameState.phase == GamePhase.SkippingToMorning,
                    onClick = { viewModel.dispatch(PlayerAction.SkipToMorning) },
                )
            }
        }

        // Wallet balance — top-right.
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = widthPadding, vertical = heightPadding),
        ) {
            Wallet(
                viewModel = viewModel,
                modifier = Modifier.padding(vertical = heightPadding),
            )
        }

        // Statistics graph — bottom-left, behind a minimal toggle so the default
        // view stays uncluttered.
        var showStats by remember { mutableStateOf(false) }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = widthPadding, bottom = heightPadding),
            horizontalAlignment = Alignment.Start,
        ) {
            if (showStats) {
                StatisticsGraph(
                    viewModel = viewModel,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            StatsToggle(expanded = showStats, onToggle = { showStats = !showStats })
        }
    }
}

@Composable
private fun StatsToggle(expanded: Boolean, onToggle: () -> Unit) {
    MaterialTheme(typography = rememberHudTypography()) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(HudPalette.StatToggleBackground)
                .clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            // Same font as the DayPhase label (labelLarge / Figtree). Active state is only a
            // weak ink shift (diminished → default) rather than a strong colour flip.
            Text(
                text = "STATS",
                color = if (expanded) HudPalette.StatGraphText else HudPalette.StatGraphTextDim,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun SkipToMorningButton(isActive: Boolean, onClick: () -> Unit) {
    val alpha = if (isActive) 0.55f else 0.75f
    val label = if (isActive) "Skipping…" else "Skip to Morning →"
    MaterialTheme(typography = rememberHudTypography()) {
        Text(
            text = label,
            color = HudPalette.DefaultFg,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .alpha(alpha)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}
