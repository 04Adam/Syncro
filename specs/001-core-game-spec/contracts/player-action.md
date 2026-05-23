# Contract: PlayerAction

**Layer boundary**: `ui` → `app` (one-way event bus)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`
(defined in domain so both app and ui share the type without a circular dependency)

## Purpose

`PlayerAction` is the sealed interface representing every action the player can take.
The UI layer emits actions; the app layer's `GameViewModel` handles them by producing a
new `SessionState`. No UI logic leaks into the handler; no game logic leaks into the UI.

## Interface

```kotlin
sealed interface PlayerAction {

    // --- Time control ---
    data object Pause : PlayerAction
    data object Resume : PlayerAction
    data object SkipToMorning : PlayerAction       // night phase only

    // --- Intersection upgrades ---
    data class UpgradeSignalTier(
        val intersectionId: IntersectionId,
        val targetTier: SignalTierType             // enum: FIXED_TIME | INDUCTIVE_LOOP | CAMERA
    ) : PlayerAction

    data class AddAutomation(
        val intersectionId: IntersectionId,
        val automation: IntersectionAutomationRequest
    ) : PlayerAction

    data class SetPhaseDuration(
        val intersectionId: IntersectionId,
        val phaseId: String,
        val newDurationTicks: Int
    ) : PlayerAction

    // --- Greenways ---
    // Player draws a greenway through ordered intersection tiles; specific paths resolved by algorithm
    data class DrawGreenway(
        val intersections: List<IntersectionId>
    ) : PlayerAction

    data class DeleteGreenway(
        val greenwayId: GreenwayId
    ) : PlayerAction

    // --- Global & road upgrades ---
    data class PurchaseGlobalUpgrade(
        val upgrade: GlobalUpgrade
    ) : PlayerAction

    // TODO: road edge upgrade semantics (cells/tick advancement rate) TBD
    data class UpgradeEdge(
        val edgeId: EdgeId
    ) : PlayerAction

    // --- Events ---
    data class ActivateAccidentCleaning(
        val eventId: EventId
    ) : PlayerAction

    data class ResolvePriorityConflict(
        val keepGreenwayId: GreenwayId,
        val pauseGreenwayId: GreenwayId
    ) : PlayerAction
}
```

## Validation rules (enforced in app layer before applying)

| Action | Precondition |
|--------|-------------|
| `UpgradeSignalTier` | `inventory.currency >= cost`; target tier is exactly one step above current; upgrade path is `ManualControl → FixedTime → InductiveLoop → TrafficCamera` |
| `AddAutomation` | Intersection already has `FixedTime` or higher signal tier |
| `DrawGreenway` | All intersections are in `FixedTime` or higher automation mode (not `ManualControl`); intersections form a connected path |
| `SkipToMorning` | `time.phase == NIGHT` |
| `PurchaseGlobalUpgrade` | Upgrade not already owned; `inventory.currency >= cost` |
| `ActivateAccidentCleaning` | `GlobalUpgrade.AccidentCleaning` owned |

Violations MUST produce no state change and MUST emit a `UserFeedback.ValidationError`
on a separate `SharedFlow<UserFeedback>` for the UI to display.
