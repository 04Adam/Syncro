package syncro

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import syncro.app.game.DefaultGameViewModel
import syncro.app.game.GameLoop
import syncro.app.game.SimulationEngineImpl
import syncro.app.game.initialGameState
import syncro.app.game.initialSessionState
import syncro.ui.game.GameScreen

fun main() = application {
    val session = initialSessionState()
    val viewModel = DefaultGameViewModel(initialGameState(session))
    val loop = GameLoop(viewModel, SimulationEngineImpl(), session)
    loop.start()

    Window(
        onCloseRequest = {
            loop.stop()
            viewModel.close()
            exitApplication()
        },
        title = "Syncro",
        state = rememberWindowState(width = 1280.dp, height = 800.dp),
    ) {
        GameScreen(viewModel)
    }
}
