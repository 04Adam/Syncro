package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import syncro.app.game.GameViewModel

@Composable
fun GameScreen(viewModel: GameViewModel) {
    val state by viewModel.gameState.collectAsState()
    Box(Modifier.fillMaxSize().background(BACKGROUND_COLOR)) {
        // Empty Canvas — Phase 2 skeleton; renderers wire up in T024–T026.
        Canvas(Modifier.fillMaxSize()) {
            // intentionally blank
        }
        @Suppress("UNUSED_EXPRESSION") state // keep collectAsState alive for tick-driven recomposition
    }
}

private val BACKGROUND_COLOR = Color(0xFF101820)
