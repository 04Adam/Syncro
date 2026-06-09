package syncro.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import syncro.app.game.GameViewModel

// Dark halo behind the glyphs so the figure stays legible over the city, matching the
// clock's treatment (no opaque background box).
private val WALLET_HALO = Shadow(color = HudPalette.TextHalo, offset = Offset.Zero, blurRadius = 5f)

/**
 * HUD wallet widget. Subscribes to the game state and renders the player's current
 * currency balance. Like the [Clock] it reads from the latest snapshot, so it freezes
 * naturally while the game is paused.
 */
@Composable
fun Wallet(viewModel: GameViewModel, modifier: Modifier = Modifier) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    Wallet(currency = renderFrame.nextSnapshot.inventory.currency, modifier = modifier)
}

/** Stateless rendering of the wallet for a given [currency] balance. */
@Composable
fun Wallet(currency: Float, modifier: Modifier = Modifier) {
    MaterialTheme(typography = rememberHudTypography()) {
        Row(
            modifier = modifier
                .alpha(0.75f)
                .background(Color.Transparent, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "§",
                color = HudPalette.MoneyGreen,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge.copy(shadow = WALLET_HALO),
            )
            Text(
                text = formatCurrency(currency),
                color = HudPalette.MoneyGreen,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge.copy(shadow = WALLET_HALO),
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/**
 * Formats a currency amount as a whole number with thousands separators
 * (e.g. 12345.6 -> "12,345"). Done manually because `String.format` with grouping
 * is not available in `commonMain`.
 */
private fun formatCurrency(amount: Float): String {
    val whole = amount.roundToInt().coerceAtLeast(0)
    val digits = whole.toString()
    val sb = StringBuilder()
    for ((i, c) in digits.withIndex()) {
        if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
        sb.append(c)
    }
    return sb.toString()
}
