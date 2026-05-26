# Contract: GameState Flow

**Layer boundary**: `app` (producer) → `ui` (consumer)
**Module**: `app/src/commonMain/kotlin/syncro/app/game/`

## Purpose

`GameViewModel` exposes the live simulation state as a `StateFlow<GameState>` and a
`SharedFlow<UserFeedback>`. The UI layer subscribes; it MUST NOT hold references to any
`app` or `domain` service directly.

## ViewModel interface (consumed by UI)

```kotlin
// app layer — GameViewModel (not exposed as an interface, but this is the contract the UI depends on)
abstract class GameViewModel {

    /** Latest game state. UI collects this for rendering. */
    abstract val gameState: StateFlow<GameState>

    /** One-shot user feedback (errors, notifications). UI collects on Launched​Effect. */
    abstract val feedback: SharedFlow<UserFeedback>

    /** Dispatch a player action. Fire-and-forget from UI; never suspends. */
    abstract fun dispatch(action: PlayerAction)
}
```

## UserFeedback

```kotlin
sealed interface UserFeedback {
    data class ValidationError(val message: String) : UserFeedback
    data class UpgradePurchased(val upgradeName: String, val cost: Int) : UserFeedback
    data class GreenwayApplied(val greenwayId: GreenwayId) : UserFeedback
    data class GreenwayConflict(val conflictingIds: Pair<GreenwayId, GreenwayId>) : UserFeedback
    data class RedevelopmentStarted(val refundedAmount: Int) : UserFeedback
    data class EventTriggered(val event: TrafficEvent) : UserFeedback
    data object GameOverTriggered : UserFeedback
}
```

## Emission guarantees

| Flow | Behaviour |
|------|-----------|
| `gameState` | Conflated `StateFlow` — UI always receives latest, never a queue. |
| `feedback` | `SharedFlow(replay=0, extraBufferCapacity=8)` — transient; missed events are dropped rather than replayed on re-subscription. |

## Threading contract

- `gameState` updates emitted from `Dispatchers.Default` (simulation scope).
- `feedback` events emitted from `Dispatchers.Default`.
- The UI collects both on `Dispatchers.Main` via `collectAsState()` / `LaunchedEffect`.
- `dispatch()` is safe to call from any dispatcher; internally it posts to a `Channel`
  consumed by the simulation scope.
