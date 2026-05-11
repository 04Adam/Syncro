package syncro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import syncro.app.game.DefaultGameViewModel
import syncro.app.game.GameLoop
import syncro.app.game.SimulationEngineImpl
import syncro.app.game.initialGameState
import syncro.app.game.initialSessionState
import syncro.ui.game.GameScreen

class MainActivity : ComponentActivity() {

    private lateinit var viewModel: DefaultGameViewModel
    private lateinit var loop: GameLoop

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlatformIOImpl.init(applicationContext)

        val session = initialSessionState()
        viewModel = DefaultGameViewModel(initialGameState(session))
        loop = GameLoop(viewModel, SimulationEngineImpl(), session)
        loop.start()

        setContent { GameScreen(viewModel) }
    }

    override fun onDestroy() {
        loop.stop()
        viewModel.close()
        super.onDestroy()
    }
}
