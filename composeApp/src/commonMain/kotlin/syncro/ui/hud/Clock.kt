package syncro.ui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import syncro.app.game.GameViewModel
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameTime

// Phases during which the city is not running a live day (it's asleep / being
// grown / managed). The clock hides HH and shows the phase name instead.
// Add phases here as new "non-driving" phases are introduced (e.g. an upgrade
// phase); everything else shows the HH clock.
private val PHASES_WITHOUT_CLOCK: Set<DayPhase> = setOf(DayPhase.NIGHT)

/**
 * HUD clock widget. Subscribes to the game state and renders the current day,
 * a friendly phase emoji, and either the HH:MM time or the phase name.
 *
 * While the game is paused the simulation stops advancing `GameTime`, so this
 * widget naturally freezes on the last value with no extra handling required.
 */
@Composable
fun Clock(viewModel: GameViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.gameState.collectAsState()
    Clock(time = state.time, modifier = modifier)
}

/** Stateless rendering of the clock for a given [GameTime]. */
@Composable
fun Clock(time: GameTime, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color(0xCC101418), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Day ${time.day}",
            color = Color(0xFFB7C2CC),
            fontSize = 12.sp,
            style = MaterialTheme.typography.labelMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = time.phase.emoji(), fontSize = 22.sp)
            Text(
                text = if (time.phase in PHASES_WITHOUT_CLOCK) {
                    time.phase.displayName()
                } else {
                    formatClock(time.hourOfDay)
                },
                color = Color.White,
                fontSize = 22.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/** Formats `hourOfDay` (0.0..24.0) as a "HH:MM" string, quantised to the step. */
private fun formatClock(hourOfDay: Float): String {
    val totalMinutes = (hourOfDay * 60f).toInt().coerceIn(0, 24 * 60 - 1)
    var hh = totalMinutes / 60;

    var mm = "AM";
    if ( hh % 24 > 11 ){
        mm = "PM";
    }

    hh %= 12;
    hh ++;

    return "$hh $mm"
}
private fun DayPhase.emoji(): String = when (this) {
    DayPhase.EARLY_MORNING -> "🌅"
    DayPhase.MORNING_RUSH -> "\uD83D\uDE87"
    DayPhase.MIDDAY -> "\uD83C\uDFD9\uFE0F"
    DayPhase.MIDDAY_RUSH -> "🚗"
    DayPhase.AFTERNOON -> "🌇"
    DayPhase.EVENING_RUSH -> "🚙"
    DayPhase.LATE_EVENING -> "🌆"
    DayPhase.NIGHT -> "🌙"
}

private fun DayPhase.displayName(): String = when (this) {
    DayPhase.EARLY_MORNING -> "Early Morning"
    DayPhase.MORNING_RUSH -> "Morning Rush"
    DayPhase.MIDDAY -> "Midday"
    DayPhase.MIDDAY_RUSH -> "Midday Rush"
    DayPhase.AFTERNOON -> "Afternoon"
    DayPhase.EVENING_RUSH -> "Evening Rush"
    DayPhase.LATE_EVENING -> "Late Evening"
    DayPhase.NIGHT -> "Night"
}
