# Research: NS Model Vehicle Movement and Rendering

**Branch**: `005-ns-vehicle-movement` | **Date**: 2026-05-25

---

## Decision 1: VehicleState.Moving — Route Storage (Critical Gap)

**Decision**: Add `remainingRoute: List<EdgeId>` to `VehicleState.Moving`.

**Rationale**: `VehicleMovementEngine` must look ahead across edge boundaries to compute the
NS gap (FR-003), and must know which edge comes next when crossing a topology node. No route
field exists anywhere on `Vehicle` or `VehicleState.Moving` today. `DepartureDecision.route`
provides it at departure; it is transferred into `remainingRoute` when the vehicle transitions
from `Parked` to `Moving`. The head (`remainingRoute[0]`) is always the current edge; edges are
dropped one-by-one as nodes are crossed. A vehicle with `remainingRoute.size == 1` is on its
final edge. Added to spec as FR-001a.

**Alternatives considered**:
- Route on `Vehicle` top-level: semantically wrong — Parked vehicles have no route; pollutes
  the common case.
- Separate `Map<VehicleId, List<EdgeId>>` in `SessionState`: adds indirection and breaks the
  self-contained vehicle invariant.

---

## Decision 2: BalanceConfig — No New Fields Required

**Decision**: Use existing `BalanceConfig` fields. No additions needed for spec 005.

| Spec 005 Concept | Existing Field | Default |
|---|---|---|
| NS max velocity | `vMax: Float` | `5f` |
| NS dawdle probability | `dawdlingProbability: Float` | `0.1f` |
| Per-vehicle gridlock threshold | `gridlockVehicleThresholdTicks: Int` | `300` |
| City-level gridlock % | `gridlockCityThresholdPercent: Float` | `0.6f` |

**Rationale**: The clarification session named the per-vehicle threshold `gridlockTimeoutTicks`.
Research confirmed `gridlockVehicleThresholdTicks` already serves this purpose. All spec
references updated to use the existing name. `gridlockCityThresholdTicks: Int = 100` also
exists but is distinct — it tracks how many ticks the city must remain above the percentage
threshold; spec 005 FR-014 only checks the instantaneous per-tick condition so this field is
not used by `VehicleMovementEngine`.

**Alternatives considered**: Adding `gridlockTimeoutTicks` as a new field would be redundant.

---

## Decision 3: SimulationEngine Integration Point

**Decision**: `SimulationEngineImpl.tick()` (app/) is the single wiring point for spec 005.
Current implementation only ticks the clock. Spec 005 expands it to the following sequence
(enforcing FR-035):

```
1. orchestratorResult = dayCycleOrchestrator.onTick(state.time, state.vehicles)
2. state = applyOrchestratorResult(state, orchestratorResult)   // park + create vehicles
3. state = vehicleMovementEngine.tick(state, topology, random)  // NS pass
4. if isGridlocked(state): emit game-over event
5. return state
```

`DayCycleOrchestrator.onTick()` is not called anywhere in production code today — wiring it in
is part of spec 005's app-layer work. `SimulationEngine.isGridlocked()` exists as a stub
returning `false`; spec 005 implements it using `gridlockVehicleThresholdTicks` and
`gridlockCityThresholdPercent`.

**GameLoop** (`start()` on `Dispatchers.Default`, 7 ticks/second) calls `engine.tick()` and
feeds the result to `GameViewModel.onTick()`, which populates `RenderFrame(prevSnapshot,
nextSnapshot, lastTickNs, tickIntervalNs)`. No changes to `GameLoop` are required.

---

## Decision 4: TileLocation and cellPosToTileLocation

**Decision**: Use the existing `TopologyGraph.cellPosToTileLocation(CellPos): TileLocation?`
extension function for the rendering layer (FR-018).

`TileLocation(tilePos: TilePos, edgeId: EdgeId, progression: Float)` — `progression` ∈ (0, 1]
represents the cell's position within its tile.

**Important caveat**: Internal intersection path cells are NOT present in `cellPosIndex` and
return `null`. The renderer must special-case vehicles on internal paths: use the intersection
tile's `TilePos` and derive progression from `cell / edge.cellCount`.

---

## Decision 5: VehicleState.Gridlocked Removal — Affected Sites

**Decision**: Exhaustive removal across domain/ and app/ (FR-001).

Migration map:
- `domain/.../VehicleState.kt` — remove the `Gridlocked` variant
- Any test files in `domain/` or `app/` that pattern-match on `Gridlocked` — replace with
  `Moving(velocity = 0, stationaryTicks = N, remainingRoute = ...)`
- No production app/ code currently constructs `VehicleState.Gridlocked` directly
  (research confirmed: only test usage)
- `DayCycleOrchestrator` midnight force-park logic filters by state; if it pattern-matches
  on `Gridlocked` it must be updated to catch `Moving(velocity = 0, ...)`

---

## Decision 6: Hermite Tangent Scaling

**Decision**: Expose `velocityToTangentScale: Float` in `VehicleRenderConfig` (default 1.0f,
tunable). The renderer scales NS velocity by this constant to get the Hermite tangent magnitude
in tile-grid units.

**Rationale**: Spec notes this as "implementation constant to be determined." The scale ensures
a vehicle at `vMax = 5` cells/tick moves at a visually natural speed. Initial value of 1.0
is a neutral starting point; it can be raised if movement looks sluggish or lowered if jerky.
The exact value does not affect simulation correctness.

---

## Decision 7: LaneGeometry Placement

**Decision**: `LaneGeometry` lives in `composeApp/commonMain` (ui layer), not `domain/`.

**Rationale**: Geometry is purely a rendering concern. It imports `EdgeId` and `TileLocation`
from domain (legal: ui depends on domain via app), but is never consumed by the simulation
engine. Placing it in domain would introduce a rendering concern in a pure-logic module.

`BuildingSideDirection` (LEFT/RIGHT per entrance cell) is also a ui-layer precomputed value,
stored in a `Map<CellPos, BuildingSideDirection>` alongside the `LaneGeometry` cache.

---

## Decision 8: RenderFrame — Already Exists

**Decision**: `VehicleRenderState` from spec 005 maps to the existing `RenderFrame` type in
`GameViewModel`. No new type is needed; the renderer reads from `RenderFrame.prevSnapshot` and
`RenderFrame.nextSnapshot`.

`tickIntervalNs` in `RenderFrame` provides the denominator for computing the real-time
interpolation parameter `t = elapsedSinceLastTickNs / tickIntervalNs`.
