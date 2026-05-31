# Feature Spec: Traffic Light Simulation

**Branch**: `feat/traffic-lights`
**Created**: 2026-05-31
**Status**: In progress
**Scope**: Signal-phase simulation — `domain/` (primary), `app/` (`SimulationEngineImpl`).

## Implementation Progress

| § | Description | Status |
|---|---|---|
| 1 | `TopologyBuilder` multi-phase construction + `TopologyIntersection` hint fields + `BalanceConfig` signal constants | ⬜ Pending |
| 2 | `SignalController` — advance intersection phase state each tick | ⬜ Pending |
| 3 | `VehicleMovementEngine` signal-phase gate + go-on-red rule | ⬜ Pending |
| 4 | `SimulationEngineImpl` wiring — insert `SignalController` into tick pipeline | ⬜ Pending |

**Merge ordering constraint**: §1 → §2 → §4 → §3. §3 (gating) must be the last merge because it gates on `currentPhaseIndex` which stays 0 until §2+§4 are both live; merging §3 before §4 would permanently block E–W traffic on every X-intersection.

§2 and §4 may be combined into a single PR (`domain` + `app` = 2 modules, within the PR constitution limit) to avoid an intermediate state where phases advance but nothing reads them.

---

## Context

Traffic lights exist in data (`SignalPhase`, `SignalTier`, `TopologyIntersection.currentPhaseIndex`) but do nothing. `TopologyBuilder` assigns every intersection one placeholder `SignalPhase` containing all internal paths with a hardcoded `greenDurationTicks = 70`. `VehicleMovementEngine.computeGap()` has two clearly-marked TODOs at the intersection-entry point (`cell == 0`) where phase-gating logic should go. Phase indices never advance.

This branch activates the signal layer end-to-end — correct phase sets per tile type, a domain component that advances phase state each tick, and vehicle admission gated on the active phase — while leaving player controls, greenway coordination, yellow lights, and anticipatory braking as explicitly hooked future work.

---

## Delta: What Changes

### § 1 — TopologyBuilder multi-phase construction

**Files**: `domain/.../city/TopologyBuilder.kt`, `domain/.../city/Topology.kt`, `domain/.../simulation/BalanceConfig.kt`

Replace the stub single-phase block in `TopologyBuilder.build()` (currently lines 217–226) with correct per-type phase construction. The three types follow different rules.

#### IntersectionX — 2 phases

| Phase | id suffix | `greenPaths` |
|---|---|---|
| NS | `"_ns"` | all internal edges whose `from` node has `direction ∈ {N, S}` |
| EW | `"_ew"` | all internal edges whose `from` node has `direction ∈ {E, W}` |

Validity: by the chord-crossing rule in `pathsConflict()`, two NS-input paths share an arm or form the same chord and never alternate strictly around the 4-arm CCW circle. Cross-axis paths (e.g. N→E vs W→S) do alternate, confirming the two phases are the maximally-non-conflicting partition. Turns and right-turns within a phase that land at the same output node are handled by `cellConflicts`, not by signal phases.

Default durations: each phase gets `config.defaultCycleLengthTicks / 2` ticks.

#### IntersectionT — 2 phases

The through axis is the pair of arms directly opposite each other on the full 4-arm circle:

| `missingArm` | Through axis | Through phase `greenPaths` | Junction phase `greenPaths` |
|---|---|---|---|
| N or S | E ↔ W | internal edges with `from.direction ∈ {E, W}` and `to.direction` = opposite arm | all remaining internal edges |
| E or W | N ↔ S | internal edges with `from.direction ∈ {N, S}` and `to.direction` = opposite arm | all remaining internal edges |

Through phase: straight-through traffic on the major axis only. Junction phase: all turns, all paths involving the minor arm.

Default durations: through phase = `config.defaultCycleLengthTicks * config.defaultThroughPhaseFraction` ticks; junction = remainder.

#### Roundabout — 1 phase

`SignalPhase(id = "<col>_<row>_ring", greenPaths = internalPaths, greenDurationTicks = Int.MAX_VALUE / 2)`. All ring paths always green. `SignalController` is a no-op for roundabouts.

#### `TopologyIntersection` additions

Add three fields to `TopologyIntersection` in `Topology.kt`:

```kotlin
data class TopologyIntersection(
    // ... existing fields unchanged ...
    val currentPhaseIndex: Int = 0,
    val phaseElapsedTicks: Int = 0,
    // New:
    val nextPhaseIndex: Int = 0,           // hint only — consumers must tolerate stale values
    val nextPhaseIn: Int = Int.MAX_VALUE,  // hint only — ticks until current phase ends
    val cachedDemand: List<Float> = emptyList(), // TrafficCamera: last computed demand per phase
)
```

`nextPhaseIndex` and `nextPhaseIn` are **hints**. `VehicleMovementEngine` MUST NOT use them for admission decisions. They exist for future features (yellow lights, time counters, anticipatory braking via #19).

#### `BalanceConfig` additions

```kotlin
val defaultCycleLengthTicks: Int = 60,         // 60 ticks ≈ 30 real seconds at 2 ticks/sec
val defaultThroughPhaseFraction: Float = 0.6f,  // T-intersection through phase share
val trafficCameraUpdateIntervalTicks: Int = 5,  // ticks between TrafficCamera split recalculation
val minPhaseHoldTicks: Int = 5,                // minimum ticks before InductiveLoop may skip
val goOnRedVelocityThreshold: Int = 2,         // velocity − gap threshold for go-on-red
```

**Behavioural impact of §1**: none. Phase sets exist in `TopologyGraph` and the hint fields default to 0/MAX_VALUE, but nothing reads or advances them yet.

---

### § 2 — SignalController

**Files**: `domain/.../traffic/SignalController.kt` (new), `domain/.../traffic/SignalControllerImpl.kt` (new)

New stateless domain component that advances all intersection signal states by one tick. All persistent state lives in `SessionState` via `TopologyIntersection.currentPhaseIndex` and `phaseElapsedTicks`; `SignalController` itself holds no mutable fields.

```kotlin
interface SignalController {
    // Pure: same SessionState + TopologyGraph → same output.
    fun tick(state: SessionState, topology: TopologyGraph): SessionState
}
```

**Algorithm** (per intersection, per tick):

```
phaseIdx = intersection.currentPhaseIndex
elapsed  = intersection.phaseElapsedTicks

if tier is ManualControl or Roundabout → no-op (return intersection unchanged)

phaseDuration = computePhaseDuration(intersection, phaseIdx, state)

if elapsed >= phaseDuration:
    newPhaseIdx = (phaseIdx + 1) % phases.size
    // For InductiveLoop: keep advancing if newPhase has no demand AND we're past minPhaseHoldTicks
    newElapsed  = 0
else:
    newPhaseIdx = phaseIdx
    newElapsed  = elapsed + 1

nextPhaseIn = phaseDuration - newElapsed
nextPhaseIdx = (newPhaseIdx + 1) % phases.size

return intersection.copy(
    currentPhaseIndex = newPhaseIdx,
    phaseElapsedTicks = newElapsed,
    nextPhaseIndex = nextPhaseIdx,
    nextPhaseIn = nextPhaseIn,
    cachedDemand = updatedDemandIfCamera,
)
```

**`computePhaseDuration` per tier**:

| Tier | Phase duration |
|---|---|
| FixedTime | `phaseDurationOverrides[phase.id] ?: phase.greenDurationTicks` |
| InductiveLoop | `split[phaseIdx] * config.defaultCycleLengthTicks`, clamped to `[minPhaseHoldTicks, defaultCycleLengthTicks]`; split recomputed every tick from vehicle presence |
| TrafficCamera | same formula; split recomputed only every `trafficCameraUpdateIntervalTicks` ticks using `cachedDemand`; demand refreshed at tick boundaries |

**Demand computation** (InductiveLoop and TrafficCamera):

For each phase of the intersection:
1. Collect `from` nodes of all edges in `phase.greenPaths`.
2. Find all road-lane edges in `topology.edges` whose `to` node is in that set (the approach roads for this phase).
3. Count `Moving` vehicles in `state.vehicles` whose `position.edgeId` is one of those approach edges.
4. InductiveLoop: `demand[phase] = if (count > 0) 1f else 0f`.
5. TrafficCamera: `demand[phase] = count.toFloat()`.

Normalise: `split[i] = demand[i] / demand.sum()`. If `demand.sum() == 0f`, fall back to equal split.

**Continuity on demand change**: when split changes mid-phase, clamp remaining duration to prevent thrashing:
```
remainingTicks = max(config.minPhaseHoldTicks, newPhaseDuration - elapsed)
```
The phase is held for at least `minPhaseHoldTicks` even if demand drops to zero.

**Behavioural impact of §2 alone** (before §4 wires it in): phases advance in `SignalControllerImpl` but the call is not yet inserted into `SimulationEngineImpl.tick()`. No behavioural change.

---

### § 3 — VehicleMovementEngine signal-phase gate + go-on-red

**File**: `domain/.../simulation/VehicleMovementEngineImpl.kt`

Fill the first TODO in `computeGap()` at `cell == 0` of an internal path (`// TODO: signal-phase check (signalisation branch)`):

```kotlin
if (cell == 0) {
    val iid = topology.nodes[edge.from]?.intersectionId
    val intersection = iid?.let { topology.intersections[it] }
    if (intersection != null) {
        val currentPhase = intersection.phases.getOrNull(intersection.currentPhaseIndex)
        if (currentPhase != null && edgeId !in currentPhase.greenPaths) {
            // Red light. Apply go-on-red exception if vehicle is committed.
            if (moving.velocity - gap < config.goOnRedVelocityThreshold) {
                return gap  // vehicle stops before cell 0
            }
            // else: vehicle is physically committed — fall through and enter anyway
        }
    }

    // TODO: greenway conflict-matrix check — implement in greenway branch.
}
```

**Go-on-red rule**: `velocity − gap_to_red ≥ config.goOnRedVelocityThreshold` means the vehicle cannot stop in time and enters despite the red phase. Default threshold = 2 (a vehicle at velocity 3 with gap 1 to the stopline enters; at velocity 2 with gap 1 it stops). The threshold is in `BalanceConfig` for tuning.

The gate applies **only at `cell == 0`**. Vehicles already inside (cell ≥ 1) are unaffected; their movement is governed by `cellConflicts` alone, as before.

**Behavioural impact of §3** (assuming §1 + §2 + §4 are already merged): vehicles now stop at red lights and pass on green. Queues form on approach roads. Go-on-red produces occasional committed vehicles passing through a late-turning red.

The second TODO (`// TODO: conflict-matrix check`) remains a stub with its existing comment.

---

### § 4 — SimulationEngineImpl wiring

**File**: `app/.../game/SimulationEngineImpl.kt`

Insert `SignalController.tick()` between departure application and `VehicleMovementEngine.tick()`:

```
Per tick — updated ordering:
  1. DayCycleOrchestrator.onTick()       (existing)
  2. VehicleDepartureScheduler            (existing)
  3. SignalController.tick()              ← NEW
  4. VehicleMovementEngine.tick()         (existing — now reads tick-N phase state)
  5. computeMetrics()                     (existing)
```

`SignalController` is injected into `SimulationEngineImpl` the same way as `VehicleMovementEngine` — constructor injection, no global state.

**Why §4 before §3**: after §4, phases advance each tick and `currentPhaseIndex` changes correctly. After §3, `VehicleMovementEngine` reads `currentPhaseIndex` to gate admission. Merging §3 while `currentPhaseIndex` is always 0 (before §4) would permanently block E–W traffic.

**Behavioural impact of §4 alone** (before §3): phases now correctly advance each tick; `nextPhaseIn` hints are populated and visible in `SessionState`. No change in vehicle movement because the gate in `computeGap()` is still a TODO.

---

## Research

### Phase set validity proof (IntersectionX)

`TopologyBuilder.pathsConflict(from1, to1, from2, to2)` returns true when the CCW arm indices alternate around the 4-arm circle (N=0, W=1, S=2, E=3). Two paths in the NS phase have `from ∈ {0, 2}`. For any such pair:
- Same from-arm (`from1 == from2`): function returns false immediately.
- Opposite from-arms (N vs S): chord (0,x) and chord (2,y). For these to alternate, x and y must lie strictly between 0 and 2 on the CCW circle — only positions 1 (W). But `to ∈ {0,1,2,3}`; if x=1 and y=1, both chords share an endpoint so they don't alternate. No pair produces alternation.

Similarly for EW. Cross-axis pairs (e.g. from=N, to=S vs from=E, to=W: chord (0,2) vs chord (3,1)) strictly alternate (3 is between 0 and 2 going CCW: (3-0)%4=3, (2-0)%4=2, 3<2? No… wait, actually let me check: a=0,b=2,c=3,d=1. strictlyBetweenCCW(3,0,2): (3-0)%4=3, (2-0)%4=2, 3>0 but 3<2? No. strictlyBetweenCCW(1,0,2): (1-0)%4=1, 1>0 and 1<2? Yes. Different results → crossing. ✓) confirming that phases must be separated.

### Demand counting via approach road edges

The approach roads for a phase are road-lane edges (`isIntersectionPath == false`) whose `to` node is an input node (`isInput == true`) of the intersection, and whose input node's direction matches one of the `from` directions of the paths in `phase.greenPaths`. The count is O(vehicles × approach-edges-per-phase). For a city with N_v vehicles and K phases, worst-case is O(N_v × K) per intersection per tick. With small K (2) and fast HashSet lookups on edge IDs, this is acceptable within the ≤ 8 ms tick budget.

### Why `minPhaseHoldTicks` prevents oscillation

Without a minimum hold, InductiveLoop with oscillating demand (a vehicle on NS approach that moves away each tick) would flip the phase every tick. `minPhaseHoldTicks = 5` guarantees each phase holds for at least 5 ticks ≈ 2.5 real seconds before yielding, preventing visible flickering and giving vehicles time to enter the intersection after the green begins.

### Go-on-red threshold calibration

At `vMax = 5` and `cellsRoadStraight = 3`:
- A vehicle at velocity 5 with gap 2 to the stopline has `diff = 3` — enters on red (committed 3 cells past its stopping point).
- A vehicle at velocity 3 with gap 2 has `diff = 1` — stops.
- `threshold = 2` means only vehicles that are more than 1 cell/tick "over-committed" go on red.

Setting threshold too low (0 or 1) causes most high-speed vehicles to run reds. Setting it too high (≥ vMax) eliminates the rule entirely. `threshold = 2` is a moderate realism default; tunable via `BalanceConfig`.

---

## Test Specifications

### `TopologyGraphTest.kt` (additions to existing file)

**T-TB-015: X-intersection has exactly 2 phases**
```kotlin
// For every IntersectionX in HardCodedCityGenerator city:
assert(intersection.phases.size == 2)
assert(intersection.phases[0].greenPaths.all { eid ->
    topology.nodes[topology.edges[eid]!!.from]!!.direction in setOf(CardinalDir.N, CardinalDir.S)
})
assert(intersection.phases[1].greenPaths.all { eid ->
    topology.nodes[topology.edges[eid]!!.from]!!.direction in setOf(CardinalDir.E, CardinalDir.W)
})
```

**T-TB-016: T-intersection has exactly 2 phases; through phase is straight only**
```kotlin
// For every IntersectionT: phases.size == 2
// Through phase edges have from.direction and to.direction on opposite arms
```

**T-TB-017: Roundabout has 1 phase with all paths green**
```kotlin
assert(intersection.phases.size == 1)
assert(intersection.phases[0].greenPaths == intersection.internalPaths)
```

**T-TB-018: Phases partition internal paths (no overlap, no gap)**
```kotlin
val allPhaseEdges = intersection.phases.flatMap { it.greenPaths }.toSet()
assert(allPhaseEdges == intersection.internalPaths)
val grouped = intersection.phases.flatMap { p -> p.greenPaths.map { it to p.id } }
    .groupBy { it.first }
assert(grouped.values.all { it.size == 1 })
```

### New file: `domain/.../traffic/SignalControllerTest.kt`

**T-SC-001: FixedTime advances phase at correct tick**
```kotlin
// NS phase 30 ticks, EW 30 ticks.
// After 29 ticks: currentPhaseIndex == 0. After 30: currentPhaseIndex == 1, phaseElapsedTicks == 0.
// After 60: currentPhaseIndex == 0 (wrap).
```

**T-SC-002: Roundabout — currentPhaseIndex never changes**
```kotlin
// After 200 ticks: currentPhaseIndex == 0.
```

**T-SC-003: ManualControl — currentPhaseIndex never changes**
```kotlin
// After 200 ticks: currentPhaseIndex == 0.
```

**T-SC-004: InductiveLoop skips zero-demand phase after minPhaseHoldTicks**
```kotlin
// No vehicles on NS approach roads. After minPhaseHoldTicks ticks with NS active:
// currentPhaseIndex advances to EW phase.
```

**T-SC-005: InductiveLoop holds phase while demand > 0**
```kotlin
// Vehicles present on NS approach. NS stays active past defaultCycleLengthTicks / 2.
```

**T-SC-006: TrafficCamera split proportional to vehicle counts**
```kotlin
// 3 vehicles approaching NS, 1 approaching EW.
// After updateInterval ticks: NS phaseDuration ≈ 0.75 * defaultCycleLengthTicks.
```

**T-SC-007: nextPhaseIn counts down correctly**
```kotlin
// FixedTime 30-tick phase. After tick 1: nextPhaseIn == 29. After tick 29: nextPhaseIn == 1.
// After phase transition: nextPhaseIn == duration_of_new_phase - 1.
```

**T-SC-008: Determinism**
```kotlin
val a = controller.tick(state, topology)
val b = controller.tick(state, topology)
assert(a == b)
```

### `VehicleMovementEngineTest.kt` (additions)

**T-VM-010: Vehicle stops at red**
```kotlin
// X-intersection in EW phase (phase index 1). Vehicle approaching NS path (from N input).
// Vehicle is 1 cell before cell 0 of the internal edge. After one tick: velocity == 0.
```

**T-VM-011: Vehicle proceeds on green**
```kotlin
// NS phase active (index 0). Vehicle approaching N→S path. After one tick: vehicle inside intersection.
```

**T-VM-012: Go-on-red at threshold**
```kotlin
// Red phase for target path. velocity = 3, gap to red cell 0 = 0. diff = 3 >= threshold(2).
// After tick: vehicle has entered cell 0 (proceeded on red).
//
// velocity = 2, gap = 1. diff = 1 < threshold(2). After tick: vehicle at gap-1 position, stopped.
```

**T-VM-013: Vehicle inside intersection is not re-gated on phase change**
```kotlin
// Vehicle at cell 1 of a 3-cell internal path. Phase changes to red this tick.
// computeGap starts at cell+1=2; never hits cell==0 gate. Vehicle continues unimpeded.
```

**T-VM-014: Gate applies only at cell == 0**
```kotlin
// Verify: for a vehicle currently on a road edge approaching the intersection,
// no gate fires. Gate fires only when the next candidate cell is cell 0 of an internal edge.
```

---

## Edge Cases

- **All-zero InductiveLoop demand**: when no vehicles are anywhere in the city, all demands are zero. Fall back to equal split. The current phase cycles normally through equal durations — no freezing.
- **Single-phase intersection (Roundabout)**: `(0 + 1) % 1 == 0`. `nextPhaseIndex` stays 0. `nextPhaseIn` stays `Int.MAX_VALUE / 2`. No special case needed.
- **FixedTime with `phaseDurationOverrides` set to 0**: clamp to 1 tick minimum inside `computePhaseDuration` to prevent division by zero and infinite phase-advance loops.
- **Go-on-red while cell conflict blocks mid-intersection**: a vehicle that enters on red may still be blocked at cells 1+ by `cellConflicts`. It sits mid-intersection with velocity = 0. This is intentional — it can cause a temporary blockage at the intersection, adding realism and incentive for players to avoid red-running.
- **Phase change on the same tick as departure**: `SignalController` runs before `VehicleMovementEngine` (§4 ordering), so a newly-spawned vehicle sees the current tick's phase state immediately on its first NS pass.

---

## Future Hooks

These are not implemented here. Each hook is a specific field or TODO left intentionally:

| Future feature | Hook |
|---|---|
| Issue #19 (anticipatory braking) | `TopologyIntersection.nextPhaseIn` — VME can check if light will turn green before vehicle arrives |
| Yellow lights | `nextPhaseIn <= yellowWindowTicks` (new BalanceConfig) — VME treats as yellow; no SignalController change |
| Time counter rendering | `nextPhaseIn` flows through `SessionState` → `GameState` → UI unchanged |
| Greenway phase offsets | `SignalPhase.phaseOffset` + `IntersectionAutomation.GreenwayNode` (both already on the types); second TODO in `computeGap()` |
| Player `cycleLength` slider | `PlayerAction.SetPhaseDuration` (already in core_architecture) + `phaseDurationOverrides` in `FixedTime` |
| ManualControl player toggle | New `PlayerAction.SetActivePhase` — no SignalController changes; app handler sets `currentPhaseIndex` directly |

---

## Out of Scope

- **Player controls** for `cycleLength` and `split`: no new `PlayerAction` variants, no UI sliders. Player interactions with signal timing are a separate branch after this one.
- **Greenway phase coordination**: `SignalPhase.phaseOffset` and `GreenwayNode` automations are already typed but unused. The second TODO in `computeGap()` stays a comment.
- **Yellow light vehicle behaviour**: deferred — requires consensus on `yellowWindowTicks` balance.
- **Anticipatory velocity planning (#19)**: `nextPhaseIn` is the hook; the VME look-ahead logic is a separate domain branch.
- **Any `composeApp` changes**: no UI, no rendering.

---

## Files Changed

| File | Change |
|---|---|
| `domain/.../city/TopologyBuilder.kt` | Replace stub 1-phase block with type-specific phase construction (§1) |
| `domain/.../city/Topology.kt` | Add `nextPhaseIndex`, `nextPhaseIn`, `cachedDemand` fields to `TopologyIntersection` (§1) |
| `domain/.../simulation/BalanceConfig.kt` | Add 5 signal-timing constants (§1) |
| `domain/.../traffic/SignalController.kt` | New interface (§2) |
| `domain/.../traffic/SignalControllerImpl.kt` | New implementation — all tiers, demand computation (§2) |
| `domain/.../simulation/VehicleMovementEngineImpl.kt` | Fill signal-phase TODO; add go-on-red rule (§3) |
| `app/.../game/SimulationEngineImpl.kt` | Inject and call `SignalController` between departures and VME (§4) |
| `domain/.../city/TopologyGraphTest.kt` | Add T-TB-015 to T-TB-018 (§1) |
| `domain/.../traffic/SignalControllerTest.kt` | New file: T-SC-001 to T-SC-008 (§2) |
| `domain/.../simulation/VehicleMovementEngineTest.kt` | Add T-VM-010 to T-VM-014 (§3) |
