package syncro.ui.hud

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import syncro.app.game.GameViewModel

@Composable
fun HUDLayer (
    viewModel : GameViewModel,
    modifier : Modifier = Modifier
    ){

    // HUD statistics overlay —  each Box placed on top of the other in each of two columns

    BoxWithConstraints( modifier = modifier ) {
        val paddingMultiplier = 0.02f
        val widthPadding = minOf(maxWidth * paddingMultiplier, 12.dp)
        val heightPadding = minOf(maxHeight * paddingMultiplier, 6.dp)
        val statsWidth = maxWidth / 4

        // Clock — top-left.
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = widthPadding, vertical = heightPadding),
        ) {
            Clock(
                viewModel = viewModel,
                modifier = Modifier.padding(vertical = heightPadding),
            )
        }
    }
}
