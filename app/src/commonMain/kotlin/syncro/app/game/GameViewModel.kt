package syncro.app.game

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import syncro.domain.simulation.GameState
import syncro.domain.simulation.PlayerAction

abstract class GameViewModel {
    abstract val gameState: StateFlow<GameState>
    abstract val feedback: SharedFlow<UserFeedback>
    abstract fun dispatch(action: PlayerAction)
}

class DefaultGameViewModel(
    initialState: GameState,
    val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
) : GameViewModel() {

    internal val mutableGameState: MutableStateFlow<GameState> = MutableStateFlow(initialState)
    internal val mutableFeedback: MutableSharedFlow<UserFeedback> =
        MutableSharedFlow(replay = 0, extraBufferCapacity = 8)
    internal val actionChannel: Channel<PlayerAction> = Channel(Channel.UNLIMITED)

    override val gameState: StateFlow<GameState> = mutableGameState.asStateFlow()
    override val feedback: SharedFlow<UserFeedback> = mutableFeedback.asSharedFlow()

    override fun dispatch(action: PlayerAction) {
        actionChannel.trySend(action)
    }

    fun close() {
        actionChannel.close()
        scope.cancel()
    }
}
