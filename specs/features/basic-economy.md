# Feature Spec: Basic Economy

**Branch**: `feat/basic-economy`
**Created**: 2026-06-06
**Status**: In progress
**Scope**: `domain/` (primary), `app/` (force-park penalty wiring only), `composeApp/desktopMain` (StderrGameLogger only).

> **Rendering scope**: Economy state is intentionally **not** rendered in any HUD or UI panel in this feature. The player sees economy feedback exclusively through `StderrGameLogger` (stderr output). Presenting wallet state and trip rewards in the game HUD is deferred to a future feature.

---

## Implementation Sections

| § | Description | Status |
|---|---|---|
| 1 | BalanceConfig — strip relic economy constants; add `baseTripReward` + `forceParkPenalty` | ✅ Done |
| 2 | `perfectTravelTime` — new pure domain function | ✅ Done |
| 3 | `VehicleState.Moving` + `DepartureDecision` — add `scheduledPerfectTravelTicks` and `elapsedTicks` | ✅ Done |
| 4 | `GameLogEvent` — modify `DestinationReached`; add `CurrencyEarned` and `ForceParkPenaltyApplied` | ✅ Done |
| 5 | Economy wiring in `VehicleMovementEngineImpl` — compute and apply reward on arrival | ✅ Done |
| 6 | Force-park penalty wiring in app layer — deduct penalty at end of day | ✅ Done |
| 7 | `StderrGameLogger` — handle new events | ✅ Done |

### Implementation decisions & deviations from the draft above

- **§2 — `perfectTravelTime` returns 2 (not 3) for T-PTT-01.** The §2 pseudo-code returns `ticks`
  at the top of the loop *before* the increment; tracing it for the 3-cell `(e,0)→(e,2)` route
  yields **2**, which also matches the real engine's stored `elapsedTicks` at arrival (§5 timing:
  `parkArrivals` does not increment on the parking tick). The "return 3" in the original T-PTT-01
  trace was an off-by-one; the test asserts **2**. (Developer-confirmed.)
- **§2 — `advancePosition` extracted** to a top-level `internal fun` in `TravelTimeCalculator.kt`,
  shared by `perfectTravelTime` and `VehicleMovementEngineImpl` (its private copy was removed).
- **§3 — `VehicleDepartureScheduler` gained `config` via its constructor** (it did not previously
  receive `config`, contrary to the draft note); `scheduledPerfectTravelTicks` is computed in
  `schedule()`.
- **§5 — `elapsedTicks` also increments in `loseConflict`**, not only `applyMove`, so a vehicle that
  loses an output-node conflict still accrues time that tick (satisfies T-ECO-04's "regardless of
  whether the vehicle moved").
- **§6 — penalty wiring lives in `SimulationEngineImpl.applyOrchestratorResult`** (where
  `vehiclesToPark` is actually applied), not `GameLoop`. `SimulationEngineImpl` gained an injected
  `GameLogger` (it had none); `config` is read from `state.config`.

---

## Context

`UpgradeInventory.currency` exists in `SessionState` but nothing writes to it: the game has no
income and no expenses. This branch introduces the first complete pass of the economy loop.

**The economy model is simple**: the only income source is successful vehicle arrivals. A vehicle
that travels in perfect time (no signals, no congestion) earns the full base reward. Every tick of
real travel time above that lowers the payout proportionally. At end of day, vehicles still on the
road are force-parked at a configurable penalty per vehicle (defaulting to 0 so it is inert until
balance work begins).

There is no HUD rendering, no UI panel, and no player-facing economy display in this feature. All
economy feedback goes to `StderrGameLogger`. The wallet (`inventory.currency`) is readable from
`SessionState` and available to the UI layer whenever that work begins.

---

## § 1 — BalanceConfig: economy constants rewrite

**Files**: `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt`

Five constants currently grouped under `// Economy` in `BalanceConfig` are relics from an earlier,
abandoned formula and must be removed:

| Constant | Why it's a relic |
|---|---|
| `metricEfficiencyWeight` | Old formula weighted trip value by live-metric efficiency. New model uses a travel-time ratio instead; metrics are not consulted. |
| `dailyIncomeCap` | Old formula capped daily income to prevent grinding. Not present in the time-ratio model. |
| `escalationDampeningFactor` | Belonged to an unpursued progression-curve idea. No simulation code references it meaningfully. |
| `homeReturnBonus` | Separate home-return bonus not carried into the new model. |
| `rushHourSpawnMultiplier` | Mislabelled as economy; departure pressure is already encoded per-phase in `departureParamsByPhase`. No spawn code references this constant. |

```kotlin
// Before (remove these five):
val baseTripValue: Float = 10f,
val metricEfficiencyWeight: Float = 0.5f,
val dailyIncomeCap: Float = 500f,
val escalationDampeningFactor: Float = 0.8f,
val homeReturnBonus: Float = 5.0f,
val rushHourSpawnMultiplier: Float = 3.0f,

// After (replace the entire economy block with):
// Economy — trip rewards and end-of-day penalties
val baseTripReward: Float = 10f,      // base currency earned per successful vehicle arrival
val forceParkPenalty: Float = 0f,     // currency deducted per vehicle force-parked at end of day
```

`baseTripReward` is `baseTripValue` renamed for clarity. `forceParkPenalty = 0f` is inert by default.

---

## § 2 — `perfectTravelTime`: new pure domain function

**Files**: `domain/src/commonMain/kotlin/syncro/domain/simulation/TravelTimeCalculator.kt` (new)

`perfectTravelTime` simulates a single vehicle traveling a known path with no other traffic and
always-green signals, returning the minimum possible trip time in NS ticks. It will be used for:
economy reward calculation (§5), travel-time statistics, and future greenway ETA estimates.

```kotlin
fun TopologyGraph.perfectTravelTime(
    from: CellPos,
    to: CellPos,
    path: List<EdgeId>,
    config: BalanceConfig,
): Int
```

**Preconditions (caller-guaranteed)**:
- `path.isNotEmpty() && path.first() == from.edgeId && path.last() == to.edgeId`
- `path` is a valid route in the graph (consecutive edges share a node)
- `from.cell` is valid on `path.first()`; `to.cell` is valid on `path.last()`

**Edge case**: `from == to` (same edge, same cell) → return 0 immediately.

**Algorithm** — single-vehicle NS with `p_dawdle = 0`, no occupancy, no signals:

```
position = from, v = 0, ticks = 0
vMaxInt  = config.vMax.toInt()

loop:
    if position == to: return ticks

    edgeVMax     = edges[position.edgeId]?.maxVelocity ?: Int.MAX_VALUE
    effectiveVMax = min(vMaxInt, edgeVMax)

    gap = perfectGap(position, to, path, effectiveVMax)
    //   walks forward along path counting cells to destination;
    //   same speed-limit boundary cap as VehicleMovementEngineImpl.computeGap
    //   but with: occupancy = empty, signal check = skipped

    v = min(v, effectiveVMax)               // 0. cap on edge entry
    if v < effectiveVMax && gap > v: v++    // 1. accelerate
    v = min(v, gap)                         // 2. brake
    // 3. dawdle — skipped (perfect scenario)
    position = advancePosition(position, path, v)   // 4. advance
    ticks++
```

The speed-limit boundary cap from `VehicleMovementEngineImpl.computeGap` applies unchanged: when
the route ahead enters an edge with `maxVelocity < effectiveVMax`, the gap is capped at
`gap + newEdge.maxVelocity` so the vehicle brakes before crossing. This is why roundabout traversal
costs extra ticks in the perfect-time model — the `vMaxRoundabout = 1` cap forces deceleration on
approach, just as it does in real simulation.

This function shares the `advancePosition` stepping logic with `VehicleMovementEngineImpl`. Consider
extracting `advancePosition` to a shared location (`domain/vehicle/` or the same file) to avoid
duplication.

---

## § 3 — `VehicleState.Moving` + `DepartureDecision`: new fields

**Files**: `domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleState.kt`,
`domain/src/commonMain/kotlin/syncro/domain/vehicle/DepartureDecision.kt`,
`domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleDepartureScheduler.kt`

Two new fields are added to `VehicleState.Moving`. Neither affects NS movement; both are carried
through `applyMove` unchanged per tick.

```kotlin
// Before
data class Moving(
    val position: CellPos,
    val velocity: Int = 1,
    val stationaryTicks: Int = 0,
    val remainingRoute: List<EdgeId>,
    val wholeRoute: List<EdgeId>,
) : VehicleState

// After
data class Moving(
    val position: CellPos,
    val velocity: Int = 1,
    val stationaryTicks: Int = 0,
    val remainingRoute: List<EdgeId>,
    val wholeRoute: List<EdgeId>,
    val scheduledPerfectTravelTicks: Int,   // set once at departure; never changes within a trip
    val elapsedTicks: Int = 0,              // incremented every NS tick regardless of movement
) : VehicleState
```

`scheduledPerfectTravelTicks` is computed at departure time by calling
`topology.perfectTravelTime(exitCellPos, destinationCellPos, route, config)`. It is propagated
unchanged by `applyMove` — same pattern as `wholeRoute`.

`elapsedTicks` increments by 1 in `VehicleMovementEngineImpl.applyMove` on every tick, whether
the vehicle moved or not (congestion time counts). It resets to 0 only on reschedule (new
`wholeRoute` reference).

**`DepartureDecision`** gains the computed value so that whichever app-layer code builds
`VehicleState.Moving` from a decision has it available without re-calling `perfectTravelTime`:

```kotlin
// Before
data class DepartureDecision(
    val vehicleId: VehicleId,
    val sourceBuildingId: BuildingId,
    val exitCellPos: CellPos,
    val destinationBuildingId: BuildingId,
    val destinationCellPos: CellPos,
    val route: List<EdgeId>,
)

// After
data class DepartureDecision(
    val vehicleId: VehicleId,
    val sourceBuildingId: BuildingId,
    val exitCellPos: CellPos,
    val destinationBuildingId: BuildingId,
    val destinationCellPos: CellPos,
    val route: List<EdgeId>,
    val scheduledPerfectTravelTicks: Int,   // topology.perfectTravelTime(exitCellPos, destinationCellPos, route, config)
)
```

`VehicleDepartureScheduler.schedule()` already receives `topology` and `config`; it is the right
place to call `perfectTravelTime` and populate this field. This adds one `O(path-length)` call per
departure, which is negligible.

---

## § 4 — `GameLogEvent` additions

**Files**: `domain/src/commonMain/kotlin/syncro/domain/simulation/GameLogEvent.kt`

### `DestinationReached` — add travel-time fields

```kotlin
// Before
data class DestinationReached(
    val vehicleId: VehicleId,
    val destinationBuildingId: BuildingId,
) : GameLogEvent()

// After
data class DestinationReached(
    val vehicleId: VehicleId,
    val destinationBuildingId: BuildingId,
    val perfectTravelTicks: Int,   // scheduledPerfectTravelTicks at arrival
    val elapsedTicks: Int,         // Moving.elapsedTicks at arrival
) : GameLogEvent()
```

### New: `CurrencyEarned`

Emitted once per vehicle arrival, immediately after `DestinationReached`.

```kotlin
data class CurrencyEarned(
    val vehicleId: VehicleId,
    val amount: Float,       // reward added this arrival
    val newTotal: Float,     // wallet value after adding
) : GameLogEvent()
```

### New: `ForceParkPenaltyApplied`

Emitted once at end-of-day force-park. Only emitted when `totalPenalty > 0`.

```kotlin
data class ForceParkPenaltyApplied(
    val vehicleCount: Int,      // number of force-parked vehicles
    val totalPenalty: Float,    // forceParkPenalty × vehicleCount (before clamping)
    val actualDeducted: Float,  // amount actually removed; ≤ totalPenalty; clamped at wallet floor 0
    val newTotal: Float,        // wallet value after deduction
) : GameLogEvent()
```

---

## § 5 — Economy wiring in `VehicleMovementEngineImpl`

**Files**: `domain/src/commonMain/kotlin/syncro/domain/simulation/VehicleMovementEngineImpl.kt`

**Reward formula**:

```
efficiency = min(perfectTravelTicks.toFloat() / elapsedTicks.toFloat(), 1.0f)
reward     = config.baseTripReward × efficiency
newCurrency = inventory.currency + reward
```

`efficiency ∈ (0, 1]`. A vehicle that travels in exactly the minimum time earns `baseTripReward`
in full. Every tick of congestion or signal waiting reduces the payout proportionally. The `min(…, 1.0f)`
guard handles the theoretically impossible case where `elapsedTicks < perfectTravelTicks`; without
it a programming error would silently over-reward.

**Special case** `perfectTravelTicks == 0` (vehicle spawns on its destination cell): treat
efficiency as `1.0f`.

The computation and wallet update belong in `parkArrivals()`, immediately after the vehicle
transitions to `Parked`. Both the arrival state change and the wallet change happen in the same
`parkArrivals` pass, keeping `SessionState` internally consistent. `VehicleMovementEngineImpl`
already holds `config` and `logger` via constructor — no new dependency is needed.

After updating `inventory.currency`, emit `DestinationReached` (with the new travel-time fields)
followed by `CurrencyEarned`. The existing `elapsedTicks` increment happens in `applyMove`, which
runs after `parkArrivals` — so the `elapsedTicks` at arrival is the value already stored in
`Moving.elapsedTicks` when `parkArrivals` reads it.

`inventory.currency` can never go negative from a reward (reward ≥ 0), so no clamping is needed
here.

---

## § 6 — Force-park penalty wiring (app layer)

**Files**: `app/src/commonMain/kotlin/syncro/app/game/` (GameLoop or wherever `vehiclesToPark` is applied)

`DayCycleOrchestrator.onTick()` returns `vehiclesToPark` at midnight. The app-layer code that
applies these force-parks is the right place to deduct the penalty:

```
penalty        = config.forceParkPenalty × vehiclesToPark.size
actualDeducted = min(penalty, state.inventory.currency)
newCurrency    = state.inventory.currency − actualDeducted
```

The wallet floor is 0: `actualDeducted` can never exceed the current balance.

Emit `ForceParkPenaltyApplied` via `logger` only when `penalty > 0`. Since `forceParkPenalty = 0f`
by default, no event is emitted in normal play until balance tuning raises the value.

`GameLoop` already holds a `GameLogger` reference (injected alongside `VehicleMovementEngineImpl`);
the call is added there.

---

## § 7 — StderrGameLogger: new event printing

**Files**: `composeApp/src/desktopMain/kotlin/syncro/StderrGameLogger.kt`

Three cases are added or updated in the `when (event)` block:

**`DestinationReached`** — extend the existing line with efficiency:
```
DEST ✓  #<vehicleId>  <buildingId>  perf=<perfect>t  elapsed=<elapsed>t  eff=<ratio:.2f>
```
(ratio = perfectTravelTicks / elapsedTicks, clamped to 1.0)

**`CurrencyEarned`** — new line, yellow/gold colour:
```
EARN    #<vehicleId>  +<amount:.1f>  total=<newTotal:.1f>
```

**`ForceParkPenaltyApplied`** — new line, red colour:
```
PENALT  <vehicleCount>× force-parked  −<actualDeducted:.1f>  total=<newTotal:.1f>
```

---

## Research

### Why travel-time ratio over metric-efficiency weighting

The abandoned formula weighted trip value by live traffic metrics (average delay, queue length, etc.).
The problem: metrics are averages across the whole city, so a player managing a complex city with one
bad intersection would see their entire income drop even if individual vehicle trips were fast. The
player had no actionable signal — the penalty was systemic, not per-trip.

The travel-time ratio `perfectTicks / elapsedTicks` is per-vehicle and causal: each vehicle's reward
depends exactly on how much the city's signals and congestion delayed that specific trip. Two trips
on the same route in the same session can have different rewards if traffic conditions differ. The
player can improve income on a specific corridor by fixing that corridor's signals — the feedback is
direct.

### Why `perfectTravelTime` ignores dawdling

Dawdling (`p_dawdle = 0.1`) introduces random velocity reductions that are outside the player's
control. Including them in the "perfect" baseline would make the reference time non-deterministic
and would reduce the maximum achievable efficiency below 1.0 on any given trip. The intent is that
a player with perfect signal coordination earns the full base reward; dawdling is a friction the
player cannot eliminate, so it should not penalise the reward ceiling.

---

## Test Specifications

### `TravelTimeCalculatorTest.kt` (new, § 2)

**T-PTT-01**: straight 3-cell edge, `from=(e,0)`, `to=(e,2)`, `vMax=5`.
Trace: tick 1 gap=2 → v=1 → pos=(e,1); tick 2 gap=1 → v=1 → pos=(e,2); next loop iteration sees
`position == to` and returns `ticks` (before any further increment) → **2**.
Assert `perfectTravelTime(...) == 2`. (See decisions table above: the loop returns at the top, and
this matches the real engine's stored `elapsedTicks` at arrival.)

**T-PTT-02**: multi-edge route, `vMax` larger than any single edge's cellCount.
Vehicle accelerates freely; assert result matches a hand-traced NS simulation.

**T-PTT-03**: route passes through an edge with `maxVelocity=1` (roundabout internal path).
Assert result is strictly greater than the result of the same route without the low-maxVelocity edge.

**T-PTT-04**: `from == to` (same cell) → `perfectTravelTime(...) == 0`.

**T-PTT-05**: calling `perfectTravelTime` twice with identical args returns the same value (pure function).

### Economy tests (§ 3–6, in `VehicleMovementEngineTest.kt` or a new `EconomyTest.kt`)

**T-ECO-01**: vehicle travels for exactly `scheduledPerfectTravelTicks` ticks; assert
`CurrencyEarned.amount == config.baseTripReward`.

**T-ECO-02**: vehicle takes 2× perfect travel time; assert
`CurrencyEarned.amount == config.baseTripReward × 0.5f`.

**T-ECO-03**: `DestinationReached.perfectTravelTicks` and `.elapsedTicks` at arrival match the
`Moving` state fields read just before parking.

**T-ECO-04**: `elapsedTicks` increments exactly once per NS tick regardless of whether the vehicle
moved; after N ticks in `Moving` state, `elapsedTicks == N`.

**T-ECO-05**: `scheduledPerfectTravelTicks` is identical across all `applyMove` calls within one
trip (test by asserting equality at tick 1 and at arrival).

**T-ECO-06**: `forceParkPenalty = 5f`; 3 vehicles force-parked; wallet was `8f`.
Assert `actualDeducted == 8f`, `newTotal == 0f`, `ForceParkPenaltyApplied` emitted with
`totalPenalty == 15f` and `actualDeducted == 8f`.

**T-ECO-07**: `forceParkPenalty = 0f`; any vehicles force-parked. Assert no `ForceParkPenaltyApplied`
event is emitted.

**T-ECO-08**: two vehicles arrive in the same tick. Assert two `CurrencyEarned` events emitted and
wallet accumulates both rewards correctly.

---

## Edge Cases

- **`perfectTravelTicks == 0`** (`from == to`): treat efficiency as `1.0f`; vehicle earns `baseTripReward`.
- **`elapsedTicks < scheduledPerfectTravelTicks`**: should not happen under correct NS simulation, but clamp `efficiency` to `1.0f`.
- **Wallet underflow from penalty**: `actualDeducted = min(penalty, currency)` always; `newTotal` is never negative.
- **`ForceParkPenaltyApplied` when `penalty == 0`**: do not emit (avoids log noise at default `forceParkPenalty = 0f`).
- **Vehicle rescheduled mid-trip**: `scheduledPerfectTravelTicks` is recomputed for the new route; `elapsedTicks` resets to 0. This is consistent with `wholeRoute` being a new reference on reschedule.

---

## Future Hooks

| Future feature | Hook |
|---|---|
| Economy HUD panel | `SessionState.inventory.currency` is the source of truth; no structural changes needed |
| Penalty tuning | Raise `BalanceConfig.forceParkPenalty` above 0; `ForceParkPenaltyApplied` events will appear in log immediately |

---

## Out of Scope

- Any HUD, UI panel, or Compose composable for economy display.
- Per-vehicle trip history or daily income summary in `SessionState`.
- Upgrade cost deduction (already implemented in `PlayerActionReducer`; not touched here).
- Emergency vehicle penalty integration with the economy.
- Any change to gridlock detection or the game-over condition.

---

## Files Changed

| File | Change |
|---|---|
| `domain/.../simulation/BalanceConfig.kt` | Remove 5 relic economy constants; add `baseTripReward`, `forceParkPenalty` (§1) |
| `domain/.../simulation/TravelTimeCalculator.kt` | New: `TopologyGraph.perfectTravelTime(...)` (§2) |
| `domain/.../vehicle/VehicleState.kt` | Add `scheduledPerfectTravelTicks`, `elapsedTicks` to `Moving` (§3) |
| `domain/.../vehicle/DepartureDecision.kt` | Add `scheduledPerfectTravelTicks` (§3) |
| `domain/.../vehicle/VehicleDepartureScheduler.kt` | Compute and populate `scheduledPerfectTravelTicks` in schedule() (§3) |
| `domain/.../simulation/GameLogEvent.kt` | Extend `DestinationReached`; add `CurrencyEarned`, `ForceParkPenaltyApplied` (§4) |
| `domain/.../simulation/VehicleMovementEngineImpl.kt` | Compute reward + update wallet + log events in `parkArrivals()`; increment `elapsedTicks` in `applyMove()` (§5) |
| `app/.../game/GameLoop.kt` (or equivalent) | Apply force-park penalty when processing `OrchestratorResult.vehiclesToPark` (§6) |
| `composeApp/.../StderrGameLogger.kt` | Handle `DestinationReached` (new fields), `CurrencyEarned`, `ForceParkPenaltyApplied` (§7) |
| `domain/.../simulation/TravelTimeCalculatorTest.kt` | New: T-PTT-01 to T-PTT-05 (§2) |
| `domain/.../simulation/VehicleMovementEngineTest.kt` | Add T-ECO-01 to T-ECO-08 (§3–6) |
