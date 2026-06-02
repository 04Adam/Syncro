# Feature Spec: Traffic Light Simulation

**Branch**: `feat/traffic-lights`
**Created**: 2026-05-31
**Revised**: 2026-05-31
**Status**: In progress
**Scope**: Domain-layer refactor of the entire signal-control architecture + activation of signal
gating in VME. Touches `domain/` (primary) and `app/` (`SimulationEngineImpl`).

> This is a substantial architectural refactor. The prior draft stored signal state in
> `TopologyIntersection`, used phase duration inside `SignalPhase`, and limited X-intersections to
> two phases. All three assumptions are dropped here.

---

## Implementation Sections

| § | Description | Status |
|---|---|---|
| 1 | Structural cleanup: slim `TopologyIntersection`, slim `SignalPhase`, correct per-type phases | ✅ Implemented |
| 1a | Phase redesign: input-priority scheme for X and T intersections | ✅ Implemented |
| 2 | New `SessionState` fields: `IntersectionControl`, `SignalOutput`, `PhaseSchedulerState` | ✅ Implemented |
| 3 | `PhaseScheduler` — cycle-position model, phase advancement, continuity | ✅ Implemented |
| 4 | `SplitProvider` — demand→split computation per tier | ✅ Implemented |
| 5 | `VehicleMovementEngine` — read `SignalOutput`; signal-phase gate + go-on-red | ✅ Implemented |
| 6 | `SimulationEngineImpl` wiring — insert `SplitProvider` → `PhaseScheduler` into tick pipeline | ✅ Implemented |
| 7 | `QueueComputation` — queue-based, route-aware demand; shared queue snapshot for metrics | ✅ Implemented |
| 8 | Phase stability — split averaging for demand tiers + universal minimum green time | 🔲 Planned |

**Merge ordering**: §1 + §2 together (structural, no behavioural impact). §3 + §4 as a single PR
(`domain/` only, two new components in one module). §6 merged before §5 — phases must advance
before VME gates on them.

---

## Context

Traffic lights exist in data but do nothing. The prior spec activated them by storing
`currentPhaseIndex` and `phaseElapsedTicks` inside `TopologyIntersection`. Three problems with
that design:

1. **Topology conflation** — `TopologyIntersection` mixed road geometry (which paths exist, how
   they physically conflict) with mutable runtime signal state. The topology graph should be
   purely structural and immutable after construction.
2. **No cycleLength/split separation** — phase duration lived inside `SignalPhase.greenDurationTicks`,
   making it impossible to change timing without touching the topology.
3. **Wrong phase sets** — X-intersections had two phases; the correct model has four. T-intersections
   had two phases; the correct model has three. Phases were also a strict partition (each internal
   path in exactly one phase); the correct model allows a path to be green in multiple phases.

This branch fixes all three by separating concerns into three independently operating components.

---

## Architecture: Three Independent Components

```
┌──────────────────────────────────────────────────────────────────┐
│ TopologyIntersection  (structural, immutable after City.create()) │
│   id, inputs, outputs, internalPaths,                            │
│   phases: List<SignalPhase>, cellConflicts                       │
│                                                                   │
│ SignalPhase  (comptime-defined per tile type; never changes)      │
│   id: String, greenPaths: Set<EdgeId>  — nothing else            │
└──────────────────────────────────────────────────────────────────┘
           read-only
              ↓
┌──────────────────────────────────────────────────────────────────┐
│ SplitProvider  (domain, stateless except TrafficCamera cache)     │
│   Input: IntersectionControl + live vehicle positions            │
│   Output: (cycleLength: Int, split: List<Float>) per intersection│
│   — one value per phase; split.sum() == 1.0                      │
└──────────────────────────────────────────────────────────────────┘
              ↓
┌──────────────────────────────────────────────────────────────────┐
│ PhaseScheduler  (domain, reads/writes PhaseSchedulerState)        │
│   Input: cycleLength, split, PhaseSchedulerState                 │
│   Output: new PhaseSchedulerState + SignalOutput                 │
│                                                                   │
│ SignalOutput  (VME-facing; one per intersection in SessionState)  │
│   currentPhase: SignalPhase  — direct reference, stable          │
│   nextPhase: SignalPhase?    — hint only; may be stale           │
│   nextPhaseIn: Int           — hint only; may be stale           │
└──────────────────────────────────────────────────────────────────┘
              ↓
┌──────────────────────────────────────────────────────────────────┐
│ VehicleMovementEngine                                             │
│   Reads SignalOutput.currentPhase; gates at cell 0               │
│   Never reads nextPhase or nextPhaseIn (future features only)    │
└──────────────────────────────────────────────────────────────────┘
```

The three components share **no mutable state** with each other. All state lives in `SessionState`
as maps keyed by `IntersectionId`.

---

## Delta: What Changes

### § 1 — Structural cleanup

**Files**: `domain/.../city/Topology.kt`, `domain/.../traffic/SignalPhase.kt`,
`domain/.../city/TopologyBuilder.kt`, `domain/.../simulation/BalanceConfig.kt`

#### `SignalPhase` — structural minimum only

```kotlin
// Before
data class SignalPhase(
    val id: String,
    val greenPaths: Set<EdgeId>,
    val greenDurationTicks: Int,    // ← REMOVED
    val phaseOffset: Int = 0,       // ← REMOVED
)

// After
data class SignalPhase(
    val id: String,
    val greenPaths: Set<EdgeId>,
)
```

Duration is now `cycleLength × split[i]`. Phase offsets for greenways are managed by
`PhaseScheduler`, not stored in `SignalPhase`.

#### `TopologyIntersection` — purely structural

```kotlin
data class TopologyIntersection(
    val id: IntersectionId,
    val inputs: Map<CardinalDir, NodeId>,
    val outputs: Map<CardinalDir, NodeId>,
    val internalPaths: Set<EdgeId>,
    val phases: List<SignalPhase>,                    // comptime-defined by tile type; never changes
    val cellConflicts: Map<CellPos, List<CellPos>>,   // built at construction; never changes
    // REMOVED: signalTier       → moves to SessionState.intersectionControl
    // REMOVED: automations      → moves to SessionState.intersectionControl
    // REMOVED: currentPhaseIndex → moves to SessionState.phaseSchedulerState
    // REMOVED: phaseElapsedTicks → moves to SessionState.phaseSchedulerState
)
```

#### Phase set definitions per tile type

**Invariants**: phases are NOT a strict partition. A path MAY appear in multiple phases (it is
green whenever any of those phases is active). Every internal path MUST appear in at least one
phase (coverage invariant). No two paths within one phase may have crossing chords on the
4-arm CCW circle (N=0, W=1, S=2, E=3).

##### `IntersectionX` — 4 phases, 12 internal paths

**Design rationale**: the old scheme grouped paths by crossing geometry, so a queue on the N
approach had to wait for a phase matching its first car's specific destination. With the
input-priority scheme each phase dedicates all green time to one input direction — every vehicle
on the prioritized approach can proceed regardless of destination, so the queue drains at
full intersection throughput. One bonus right-turn movement is added: the right turn from the
**input on the left** of the prioritized traffic. "On the left" means the CCW-previous arm on
the N=0, W=1, S=2, E=3 circle (the arm a driver at input I sees on their left hand side).
This bonus never conflicts with any own-phase path — see Research for the proof.

| Phase | id suffix | Prioritized input | Own paths | Bonus (right turn from CCW-prev arm) |
|---|---|---|---|---|
| 0 | `"_p0"` | N | N→W, N→S, N→E | E→N |
| 1 | `"_p1"` | W | W→N, W→E, W→S | N→W |
| 2 | `"_p2"` | S | S→W, S→N, S→E | W→S |
| 3 | `"_p3"` | E | E→S, E→W, E→N | S→E |

Coverage (every path appears in at least one phase):

| Path | Phases | | Path | Phases |
|---|---|---|---|---|
| N→W | 0, 1 | | S→W | 2 |
| N→S | 0 | | S→N | 2 |
| N→E | 0 | | S→E | 2, 3 |
| W→N | 1 | | E→S | 3 |
| W→E | 1 | | E→W | 3 |
| W→S | 1, 2 | | E→N | 0, 3 |

The 4 right-turn bonus paths (E→N, N→W, W→S, S→E) each appear in exactly 2 phases (`|I(p)| = 2`).
All other 8 paths are exclusive to their prioritized phase (`|I(p)| = 1`).

##### `IntersectionT` — 3 phases, 6 internal paths

Same input-priority rule as IntersectionX, adapted for the 3 present arms. For each present
input arm `I`:

1. **Own paths**: all paths from `I` to each other present arm (always 2 paths for a T-intersection).
2. **Bonus** — one of two cases, in priority order:
   - If CCW-prev(`I`) **is present**: add the right turn CCW-prev(`I`)→`I` (same as IntersectionX).
   - If CCW-prev(`I`) **is the missing arm**: add opp(`I`)→`I` instead — the reverse
     straight-through from the opposite arm. This is always safe (shared endpoint `I`) and
     always available (opp(`I`) is guaranteed present when CCW-prev is the missing arm, because
     only one arm is missing and it cannot be both CCW-prev and opp of the same arm).

Every phase ends up with exactly 3 paths.

Concrete example for `missingArm = N` (present CCW order: W=1, S=2, E=3):

| Phase | id suffix | Prioritized input | Own paths | CCW-prev arm | Bonus | greenPaths |
|---|---|---|---|---|---|---|
| 1 | `"_p1"` | W | W→S, W→E | N (missing) | E→W (reverse straight-through) | W→S, W→E, E→W |
| 2 | `"_p2"` | S | S→W, S→E | W (present) | W→S (right turn) | S→W, S→E, W→S |
| 3 | `"_p3"` | E | E→W, E→S | S (present) | S→E (right turn) | E→W, E→S, S→E |

Phase id suffix is `_p${armCCW[prioritizedArm]}` — consistent with IntersectionX
(W=1 → `_p1`, S=2 → `_p2`, E=3 → `_p3`).

Coverage for `missingArm = N`:

| Path | Phases | | Path | Phases |
|---|---|---|---|---|
| W→S | 1, 2 | | S→E | 2, 3 |
| W→E | 1 | | E→W | 1, 3 |
| S→W | 2 | | E→S | 3 |

`TopologyBuilder` uses a single `buildIntersectionPhases(pos, presentArms)` function for both
IntersectionX and IntersectionT — no hardcoded tables per variant. The bonus selection is a
two-branch `when`: CCW-prev present → right turn; CCW-prev missing → reverse straight-through.

##### `Roundabout` — 1 phase

```kotlin
SignalPhase(id = "${col}_${row}_ring", greenPaths = internalPaths)
```

All ring paths always green. A single-phase intersection never advances: `PhaseScheduler` with a
`1.0`-split single phase holds `cyclePhase` in `[0, 1.0)` forever.

#### `BalanceConfig` additions

```kotlin
val defaultCycleLengthTicks: Int = 60,
val goOnRedVelocityThreshold: Int = 2,
val trafficCameraUpdateIntervalTicks: Int = 5,
```

**Behavioural impact of §1**: none — topology carries correct phases, nothing reads or uses them.

---

### § 2 — New `SessionState` fields

**Files**: `domain/.../simulation/SessionState.kt`, `domain/.../traffic/IntersectionControl.kt` (new),
`domain/.../traffic/SignalOutput.kt` (new), `domain/.../traffic/PhaseSchedulerState.kt` (new)

#### `SignalTier` — updated

`phaseDurationOverrides` is removed from all tiers. ManualControl carries the active phase index.
FixedTime carries the player-configured split ratios.

```kotlin
sealed interface SignalTier {
    // Player-selected active phase. SplitProvider generates split=[0,...,1,...,0] for activePhaseIndex.
    data class ManualControl(val activePhaseIndex: Int = 0) : SignalTier
    // Automatic cycling. split derived from playerSplit (empty = equal split).
    data class FixedTime(val playerSplit: List<Float> = emptyList()) : SignalTier
    // Automatic; split derived from binary demand (any vehicle on approach = 1; none = 0).
    data object InductiveLoop : SignalTier
    // Automatic; split derived from measured vehicle counts per approach road.
    data object TrafficCamera : SignalTier
}
```

#### `Greenway` — undirected tree model

The existing `implications: List<GreenwayImplication>` model encodes offset constraints but makes the
structure implicit and rejects crossing greenways as conflicts. Replace with an explicit undirected
tree structure:

```kotlin
// One undirected edge in the greenway tree: a road connection between two adjacent member intersections.
// The edge is bidirectional in structure (both intersection sides are described), but the road
// segments in the topology are directed — fromThroughPath covers one direction, toThroughPath the other.
data class GreenwayEdge(
    val from: IntersectionId,
    val to: IntersectionId,          // unordered pair: {from, to} == {to, from} as a set
    val fromThroughPath: EdgeId,     // internal edge at `from` for traffic flowing from→to
    val toThroughPath: EdgeId,       // internal edge at `to` for traffic flowing to→from
    val travelTicks: Int,            // road travel time in ticks; average of both directions rounded to nearest Int.
                                     // Turn tiles are asymmetric (outer=3 cells, inner=2 cells), but using
                                     // per-direction values would make the offset depend on BFS traversal order
                                     // from the root, introducing a hidden directional bias. The average is a
                                     // known, uniform approximation that is consistent regardless of root choice.
)

data class Greenway(
    val id: GreenwayId,
    val edges: Set<GreenwayEdge>,    // forms an undirected acyclic tree; validated at creation
    val root: IntersectionId,        // the intersection whose cyclePhase is not changed when greenway is applied
    val cycleLength: Int,
)
```

`GreenwayImplication`, `GreenwayEdge`, and the old `members: List` are all removed from the model.

**Why undirected tree (not directed list)**: a greenway's semantics are about coordinating cycles
across intersections, not about specifying a direction of travel. A crossing of two corridors — one
E-W and one N-S — produces a tree where both corridors share an intersection node. Rooting the
combined tree at the shared intersection gives consistent `cyclePhase` offsets for all members
simultaneously. A directed list would reject this as a conflict.

**Root selection**: the root determines which intersection is the "phase origin" — its `cyclePhase`
is unchanged, and all other members have their `cyclePhase` computed relative to it. For a simple
path, the optimal root is the middle node (minimises the maximum cyclePhase drift for any member
when `cycleLength` changes). For a tree, the root is the minimum-eccentricity node. For v1: the
player's first-clicked intersection is the root; optimal-root selection is a future improvement.

**Crossing greenways** (two previously separate greenways share an intersection): for v1, this is
rejected as a conflict (`UserFeedback.GreenwayConflict`). Future feature: merge the two greenway
trees at the shared node, recompute offsets from the new combined root.

`IntersectionAutomation.GreenwayNode.phaseOffset: Int` is renamed to `travelTicksFromRoot: Int`
(cumulative road travel time from the tree root to this intersection; computed by BFS over the
greenway edge tree at creation time):

```kotlin
data class GreenwayNode(
    val greenwayId: GreenwayId,
    val travelTicksFromRoot: Int,   // cumulative travel ticks from root; used to recompute cyclePhase offset on cycleLength change
) : IntersectionAutomation
```

These are `core_architecture.md` changes; see the change list at the end of this spec.

#### `IntersectionControl`

```kotlin
data class IntersectionControl(
    val signalTier: SignalTier,
    val automations: Set<IntersectionAutomation>,
    val cycleLength: Int,   // player-configured cycle length; for greenway members, must equal Greenway.cycleLength
)
```

Roundabout intersections always have `ManualControl(activePhaseIndex = 0)` and `cycleLength = Int.MAX_VALUE / 2`.
The SignalTier for roundabouts is never changed by player actions.

**City growth lifecycle**: when `CityGenerator.generateExpansion()` adds new intersection tiles,
`SimulationEngineImpl` initialises new entries in `intersectionControl`, `signalOutput`, and
`phaseSchedulerState` for those `IntersectionId`s, using defaults (`ManualControl`,
`defaultCycleLengthTicks`). Existing intersection entries are preserved unchanged — player
upgrades and configurations survive nightly expansions. If an expansion ever removes an
intersection (future feature), its entry is deleted from all three maps, and any greenway
containing it is dissolved before removal.

#### `SignalOutput`

```kotlin
// The VME-facing signal data for one intersection. Produced by PhaseScheduler each tick.
data class SignalOutput(
    val currentPhase: SignalPhase,   // direct reference to TopologyIntersection.phases[i]; stable for City lifetime
    val nextPhase: SignalPhase?,     // hint only; VME MUST NOT use for admission decisions
    val nextPhaseIn: Int,            // hint only; ticks until current phase ends (approximate)
)
```

`currentPhase` is a reference to one of `TopologyIntersection.phases`. On serialisation, store
`currentPhase.id`; on load resolve via `intersection.phases.first { it.id == savedId }`.

#### `PhaseSchedulerState`

```kotlin
// Internal state of the phase cycle for one intersection.
data class PhaseSchedulerState(
    val cyclePhase: Float,                // normalised position in [0.0, 1.0); see §3 for semantics
    val cameraState: CameraObservationState = CameraObservationState(),
)

// Only meaningful for TrafficCamera tier intersections; ignored for all others.
data class CameraObservationState(
    val cachedPhaseDemand: List<Float> = emptyList(),
    val ticksSinceUpdate: Int = 0,
)
```

#### `SessionState` additions

```kotlin
data class SessionState(
    // ... existing fields unchanged ...
    val intersectionControl: Map<IntersectionId, IntersectionControl>,
    val signalOutput: Map<IntersectionId, SignalOutput>,
    val phaseSchedulerState: Map<IntersectionId, PhaseSchedulerState>,
)
```

**Initialisation** at city creation:
- `intersectionControl`: `ManualControl(0)` + `defaultCycleLengthTicks` for every intersection.
- `signalOutput`: `currentPhase = phases[0]`, `nextPhase = phases.getOrNull(1)`, `nextPhaseIn = Int.MAX_VALUE`.
- `phaseSchedulerState`: `cyclePhase = 0f`, `cameraState = CameraObservationState()`.

**Behavioural impact of §2**: none — fields default to phase 0 and nothing advances them.

#### `Greenway` — add cycleLength constraint

The existing `Greenway.cycleLength` field is now the **single authoritative source** for the
cycle length of all member intersections. All greenway members must satisfy
`intersectionControl[id].cycleLength == greenway.cycleLength` at all times.

When `DrawGreenway` executes, all member intersections are reset to `config.defaultCycleLengthTicks`
(regardless of their individual current values). The player then adjusts the shared value via a
per-greenway slider (future `PlayerAction.SetGreenwayCycleLength`). Non-greenway intersections
use their own `IntersectionControl.cycleLength`, adjusted via `PlayerAction.SetCycleLength`
(out of scope for this branch).

---

### § 3 — `PhaseScheduler`

**Files**: `domain/.../traffic/PhaseScheduler.kt` (new), `domain/.../traffic/PhaseSchedulerImpl.kt` (new)

```kotlin
interface PhaseScheduler {
    // Pure: same inputs → same output.
    fun tick(
        intersection: TopologyIntersection,
        cycleLength: Int,
        split: List<Float>,              // split[i] ∈ [0,1]; split.sum() == 1.0; one entry per phase
        state: PhaseSchedulerState,
    ): Pair<PhaseSchedulerState, SignalOutput>
}
```

`PhaseScheduler` does not receive `IntersectionControl`. It only cares about
`(cycleLength, split, state)`. The tier-specific logic lives entirely in `SplitProvider`.

#### The cycle-position model

The key insight: instead of counting elapsed ticks in the current phase (`ticksInPhase`), store
a **normalised position in the whole cycle** (`cyclePhase ∈ [0.0, 1.0)`). Phase boundaries are
cumulative split sums. The current phase is whichever boundary interval `cyclePhase` falls in.

```
phase boundaries:
  boundary[0] = 0.0
  boundary[i+1] = boundary[i] + split[i]
  (boundary[phases.size] == 1.0 by construction)

currentPhaseIdx = last i such that cyclePhase >= boundary[i]
```

**`cyclePhase` advances by `1 / cycleLength` each tick**, wrapping at 1.0:

```
newCyclePhase = (cyclePhase + 1f / cycleLength) % 1f
```

**Why this is robust to mid-tick changes in either parameter:**

- *split changes*: `cyclePhase` is unchanged. The boundary computation uses the new split, so the
  active phase is immediately re-derived from the current position. No remapping needed. If the
  new split allocates zero to the current phase, `cyclePhase` is already past that boundary and
  the next phase becomes active on this tick.
- *cycleLength changes*: `cyclePhase` is a fraction — it is already scale-independent. A change
  from 60 to 120 ticks does not shift the normalised position at all. The only effect is that
  each subsequent tick advances `cyclePhase` by a smaller amount (`1/120` instead of `1/60`).
  The phase the player was in remains active; the remaining time within it doubles. This is the
  natural "continuation" behaviour.

Both of these properties hold simultaneously. Continuous split changes (as in `InductiveLoop` and
`TrafficCamera`) produce smooth, non-oscillating phase selection because the position marches
forward monotonically regardless of how the boundaries move around it.

#### `nextPhaseIn` computation

```kotlin
val nextBoundary = cumulativeSplitBoundaries[currentPhaseIdx + 1]  // boundary where current phase ends
val fractionalRemaining = nextBoundary - cyclePhase
val nextPhaseIn = (fractionalRemaining * cycleLength).roundToInt().coerceAtLeast(0)
```

#### Full tick algorithm

```
phases = intersection.phases
newCyclePhase = (state.cyclePhase + 1f / cycleLength) % 1f

boundaries = cumulativeSplitBoundaries(split)   // [0.0, s0, s0+s1, ..., 1.0]
currentIdx = indexOfPhaseAt(newCyclePhase, boundaries)
nextIdx = (currentIdx + 1) % phases.size

nextBoundary = boundaries[currentIdx + 1]
nextPhaseIn = round((nextBoundary - newCyclePhase) * cycleLength).coerceAtLeast(0)

newState = PhaseSchedulerState(
    cyclePhase = newCyclePhase,
    cameraState = unchanged  // SplitProvider manages this; PhaseScheduler passes it through
)
output = SignalOutput(
    currentPhase = phases[currentIdx],
    nextPhase    = phases[nextIdx],
    nextPhaseIn  = nextPhaseIn,
)
return newState to output
```

For single-phase intersections (`phases.size == 1`, split = `[1.0]`), `currentIdx` is always 0,
`nextPhase = phases[0]` (same phase), and `nextPhaseIn = Int.MAX_VALUE` (never changes).

Zero-duration phases (`split[i] = 0`) are valid. The `lastIndexWhere { boundaries[i] ≤ cyclePhase }`
algorithm naturally skips zero-width boundary windows — `cyclePhase` never activates them. No
minimum-fraction floor is applied anywhere.

---

### § 4 — `SplitProvider`

**Files**: `domain/.../traffic/SplitProvider.kt` (new), `domain/.../traffic/SplitProviderImpl.kt` (new)

```kotlin
interface SplitProvider {
    // Stateless except for TrafficCamera cache, which is read from and written to PhaseSchedulerState.
    // Returns (cycleLength, split, updatedCameraState) for each intersection.
    fun compute(
        state: SessionState,
        topology: TopologyGraph,
    ): Map<IntersectionId, Triple<Int, List<Float>, CameraObservationState>>
}
```

Per intersection, `compute()` calls the appropriate tier-specific split function and returns the
result directly — no floor is applied. Zero-split phases are valid and handled by `PhaseScheduler`.

The only normalisation constraint: `split.sum() == 1.0` (renormalize if floating-point drift).
If all raw split values are zero (no demand, equal-split fallback applies), return equal split.

#### Per-tier split computation

| Tier | cycleLength | split |
|---|---|---|
| `ManualControl(activePhaseIndex = k)` | `Int.MAX_VALUE / 2` | all 0 except `split[k] = 1.0` |
| `FixedTime(playerSplit)` | `control.cycleLength` | `playerSplit` if non-empty; else equal |
| `InductiveLoop` | `control.cycleLength` | demand-proportional, binary demand; 0 for zero-demand phases |
| `TrafficCamera` | `control.cycleLength` | demand-proportional, count demand (cached); 0 for zero-demand phases |

#### Queue computation (shared concept)

Demand is derived from the **queue** in front of each intersection input, not from raw vehicle
counts on approach edges. Queue data is computed once per tick in `SimulationEngineImpl` before
`SplitProvider` runs; the same snapshot is available to the future `MetricsCollector`.

The shared utility lives in `domain/traffic/QueueComputation.kt`:

```kotlin
// A vehicle that is part of the queue in front of one intersection input.
data class QueueEntry(
    val vehicle: Vehicle,
    val intendedInternalPath: EdgeId,  // remainingRoute[1]; always resolves to an intersection-path edge
)

// Returns, for every intersection input node, the ordered queue (front-to-back).
// Only the final approach edge (the road-lane edge whose `to` == the input node) is examined.
fun computeApproachQueues(
    topology: TopologyGraph,
    vehicles: List<Vehicle>,
): Map<NodeId, List<QueueEntry>>
```

**Queue definition**: a connected run of vehicles at the front of the approach edge satisfying:
1. Take all `Moving` vehicles on the approach edge sorted by **descending cell** (front = highest
   cell index = closest to the intersection input node).
2. Include the frontmost vehicle if `velocity ≤ 1`.
3. Continue including each subsequent vehicle while `velocity ≤ 1` **and**
   `cell[prev] − cell[curr] ≤ 2` (at most 1 empty cell between consecutive vehicles).
4. Stop at the first vehicle that fails either condition.

`intendedInternalPath` is `remainingRoute[1]` — the edge the vehicle will enter after leaving
the approach edge. This is always a valid internal-path edge (destinations are always on road
edges, so the route always continues through the intersection).

#### Demand computation and the fair-share attribution formula

For `InductiveLoop` and `TrafficCamera`, demand is first computed **per internal path** using the
approach queues, then converted to **per-phase split** using the fair-share attribution.

**Step 1 — per-path demand (queue-based, route-aware):**

For each internal path edge `p`:
- Collect all `QueueEntry` items across the input nodes of this intersection (from `approachQueues`).
- Count entries whose `intendedInternalPath == p`.
- `InductiveLoop`: `demand(p) = if (count > 0) 1f else 0f`
- `TrafficCamera`: `demand(p) = count.toFloat()`

`TrafficCamera` only refreshes demand every `trafficCameraUpdateIntervalTicks` ticks; it reads
`cameraState.cachedPhaseDemand` otherwise and increments `ticksSinceUpdate`. When a refresh
fires, `cachedPhaseDemand` is updated and `ticksSinceUpdate` resets to 0.

**`SplitProvider.compute()` receives `approachQueues` as a parameter** (pre-computed by
`SimulationEngineImpl`); it does not call `computeApproachQueues()` itself.

**Step 2 — fair-share attribution (path demand → phase demand):**

This solves the inverse problem: given `demand(p)` per path, find `split` such that the
effective green time per path is proportional to its demand.

Each path `p` belongs to `|I(p)|` phases (where `I(p) = {i : p ∈ phases[i].greenPaths}`).
Assign each phase `i` an equal share of path `p`'s demand:

```
phaseDemand[i] = Σ_{p ∈ phases[i].greenPaths} demand(p) / |I(p)|
```

Normalize:

```
split[i] = phaseDemand[i] / Σ_j phaseDemand[j]
           (or equal split if all phaseDemand[j] == 0)
```

**Why this is correct (derivation):**

The effective green fraction for path `p` is:
```
G(p) = Σ_{i ∈ I(p)} split[i]
```

We want `G(p) ∝ demand(p)` for all paths. Under the fair-share formula:
```
split[i] ∝ phaseDemand[i] = Σ_{p ∈ phases[i]} demand(p) / |I(p)|
```

For a path `p` exclusive to phase `i` (`|I(p)| = 1`):
```
G(p) = split[i] ∝ phaseDemand[i] ∝ demand(p)  ✓ (exact)
```

For a path `p` shared between phases `i` and `j` (`|I(p)| = 2`):
```
G(p) = split[i] + split[j]
     ∝ phaseDemand[i] + phaseDemand[j]
     = ... + demand(p)/2 + ... + demand(p)/2 + ...
     = demand(p) + Σ_{other paths in i and j} their contributions
```

The proportionality holds when other paths in `i` and `j` are balanced (which holds for
symmetric intersection designs, as ours are). The attribution distributes each path's demand
equally among the phases that serve it — no phase gets credit for demand it only partially
satisfies. This is the optimal closed-form solution without an iterative solver.

**Formal optimality claim** (for completeness): the fair-share formula is the solution to
`min_s Σ_p (G(p) - k·demand(p))²` subject to `s ≥ 0`, `Σ sᵢ = 1`, when the path-phase
membership is symmetric (each path in the same number of phases). For the intersection designs
in this game, this condition is approximately satisfied. An exact solver (quadratic program)
would be unnecessary overhead given the small phase and path counts per intersection.

---

### § 5 — `VehicleMovementEngine` signal-phase gate + go-on-red

**File**: `domain/.../simulation/VehicleMovementEngineImpl.kt`

Fill the first TODO in `computeGap()` at `cell == 0` of an internal path:

```kotlin
if (cell == 0) {
    val iid = topology.nodes[topology.edges[edgeId]!!.from]?.intersectionId
    val output = iid?.let { state.signalOutput[it] }
    if (output != null && edgeId !in output.currentPhase.greenPaths) {
        // Red light. Apply go-on-red exception if vehicle is committed.
        if (moving.velocity - gap < config.goOnRedVelocityThreshold) {
            return gap  // stop before stop line
        }
        // else: committed — enters on red
    }
    // TODO: greenway conflict-matrix check (greenway branch)
}
```

`output.currentPhase` is a direct `SignalPhase` reference; no index lookup.
`output.nextPhase` and `output.nextPhaseIn` are intentionally not read here.

**Go-on-red rule**: `velocity − gap_to_stop_line ≥ goOnRedVelocityThreshold` means the vehicle
is committed and enters despite the red phase. Default threshold = 2.

---

### § 6 — `SimulationEngineImpl` wiring

**File**: `app/.../game/SimulationEngineImpl.kt`

Updated tick ordering (as implemented):

```
1. DayCycleOrchestrator.onTick()          (existing)
2. VehicleDepartureScheduler              (existing)
3. computeApproachQueues()                ← §7: computed once; passed to SplitProvider and future MetricsCollector
4. SplitProvider.compute(approachQueues)  ← §7: updated signature takes pre-computed queues
5. PhaseScheduler.tick() per intersection ← uses §4 output
6. VehicleMovementEngine.tick()           (reads updated SignalOutput)
7. computeMetrics()                       (existing; will receive approachQueues in §7)
```

`SplitProvider` and `PhaseScheduler` are injected via constructor, same pattern as
`VehicleMovementEngine`.

---

### § 7 — `QueueComputation` + updated `SplitProvider` interface

**Files**: `domain/.../traffic/QueueComputation.kt` (new),
`domain/.../traffic/SplitProvider.kt` (signature change),
`domain/.../traffic/SplitProviderImpl.kt` (demand rewrite),
`app/.../game/SimulationEngineImpl.kt` (call `computeApproachQueues` before `SplitProvider.compute`)

#### `QueueComputation.kt`

```kotlin
data class QueueEntry(
    val vehicle: Vehicle,
    val intendedInternalPath: EdgeId,
)

fun computeApproachQueues(
    topology: TopologyGraph,
    vehicles: List<Vehicle>,
): Map<NodeId, List<QueueEntry>>
```

Algorithm:
1. Build `vehiclesByEdge: Map<EdgeId, List<Vehicle>>` — Moving vehicles only, grouped by `position.edgeId`.
2. For each `TopologyNode` that is an input node (`isInput == true`): find the unique approach edge
   `e` where `!e.isIntersectionPath && e.to == node.id`.
3. Sort the vehicles on that edge by **descending cell** (front-first).
4. Walk the sorted list: include a vehicle if `velocity ≤ 1` and either it's the first, or
   `prevCell − currCell ≤ 2`. Stop on the first vehicle that fails.
5. For each included vehicle: `intendedInternalPath = (state as Moving).remainingRoute[1]`.

#### `SplitProvider` interface change

```kotlin
interface SplitProvider {
    fun compute(
        state: SessionState,
        topology: TopologyGraph,
        approachQueues: Map<NodeId, List<QueueEntry>>,
    ): Map<IntersectionId, Triple<Int, List<Float>, CameraObservationState>>
}
```

#### `SplitProviderImpl` demand rewrite

Replace `vehicleCountByEdge` + `pathDemand` with:

```kotlin
private fun pathDemand(
    intersection: TopologyIntersection,
    approachQueues: Map<NodeId, List<QueueEntry>>,
    demandFn: (Int) -> Float,
): Map<EdgeId, Float> {
    val queuedByPath = intersection.inputs.values
        .flatMap { nodeId -> approachQueues[nodeId].orEmpty() }
        .groupingBy { it.intendedInternalPath }
        .eachCount()
    return intersection.internalPaths.associateWith { p ->
        demandFn(queuedByPath[p] ?: 0)
    }
}
```

`TrafficCamera` uses the same queue-based count for its cached per-path demand.

#### `SimulationEngineImpl` change

Before calling `splitProvider.compute()`, call:
```kotlin
val approachQueues = computeApproachQueues(topology, state.vehicles)
```
Pass `approachQueues` to `splitProvider.compute()`. Store it as a local variable in `advanceSignals()` so it is available to pass to `computeMetrics()` in §7.

---

### § 8 — Phase stability: split averaging for demand tiers + universal minimum green time

**Files**: `domain/.../simulation/BalanceConfig.kt`,
`domain/.../traffic/PhaseSchedulerState.kt`,
`domain/.../traffic/PhaseSchedulerImpl.kt`,
`domain/.../traffic/SplitProviderImpl.kt`

#### Problem

`PhaseScheduler` as specified in §3 has no concept of a minimum phase hold time. The cycle-position
model's stated property ("continuous split changes produce smooth, non-oscillating phase selection")
holds only when split changes are *gradual*. Two situations break this:

**Demand-driven tiers (`InductiveLoop`, `TrafficCamera`)**: `InductiveLoop` produces binary demand
(`0` or `1`) that can flip entirely between two phases in a single tick. The split boundaries
teleport — e.g. from `[1,0,0,0]` to `[0,1,0,0]` — causing `indexOfPhaseAt` to return a different
phase index on every call even though `cyclePhase` advanced by only `1/cycleLength`. The result is
a phase change almost every tick. `TrafficCamera` is less acute because its cache refreshes every 5
ticks, but it can still produce abrupt split changes at each refresh that shift the dominant phase
faster than intended.

**All signal tiers**: even without pathological demand patterns, the absence of a minimum green time
means any split change — however gradual — can in principle cause a phase switch the very next tick.
Real traffic signals always enforce a minimum green window regardless of tier, both to prevent
mechanical wear and to give drivers and pedestrians a reliable minimum crossing window. The game
should reflect this. Minimum green is a `PhaseScheduler`-level invariant, not an `InductiveLoop`-
specific workaround.

#### Solution: two complementary mechanisms

**Mechanism 1 — 5-tick rolling average (in `SplitProvider`, demand tiers only)**

This is a tier-specific fix for `InductiveLoop` (and optionally `TrafficCamera` in future). For
`InductiveLoop` intersections, instead of passing the raw per-tick split to `PhaseScheduler`,
maintain a ring buffer of the last 5 raw split vectors and pass the element-wise mean instead.

The maximum boundary drift per tick is `1/5 = 0.2` (one tick of new data enters the 5-entry
window). This prevents boundary teleportation: even if demand flips entirely, it takes at least 3
ticks for the dominant phase to lose its majority split. `cyclePhase` advancing at `1/cycleLength`
per tick will cross most boundaries in far fewer ticks than that, so the phase stays stable during
brief demand fluctuations.

The split history is stored in `PhaseSchedulerState` as a new `InductiveLoopCacheState`, analogous
to the existing `CameraObservationState` pattern for `TrafficCamera`:

```kotlin
data class InductiveLoopCacheState(
    val splitHistory: List<List<Float>> = emptyList(),  // ring buffer, newest last; max 5 entries
)

data class PhaseSchedulerState(
    val cyclePhase: Float,
    val currentPhaseIdx: Int = 0,
    val ticksInCurrentPhase: Int = 0,
    val cameraState: CameraObservationState = CameraObservationState(),
    val inductiveLoopState: InductiveLoopCacheState = InductiveLoopCacheState(),
)
```

`SplitProviderImpl` pushes the raw split onto `splitHistory` each tick (dropping the oldest entry
when size exceeds 5) and passes the element-wise mean to the returned `Triple`. The history is
stored in `PhaseSchedulerState` (not `IntersectionControl`) because it is runtime-mutable
simulation state, not player configuration — consistent with the existing placement of
`cameraState`.

**Mechanism 2 — normalised minimum green time (in `PhaseScheduler`, all tiers)**

`PhaseScheduler` enforces a minimum hold time for every phase, regardless of which tier produced
the split. This is a universal invariant: no phase switch can occur until the current phase has been
active for at least `minGreenTicks`. The unit is a **fraction of `cycleLength`**, not a tick
count:

```kotlin
val minGreenTicks = (config.minGreenFraction * cycleLength).roundToInt()
```

A fixed tick count would create inconsistent behaviour across player-configured cycle lengths:
halving `cycleLength` would double the minimum green as a proportion of the cycle. The fractional
unit scales automatically — the minimum green is always the same *proportion* of the cycle
regardless of what the player sets.

**Phase skipping is fully preserved.** The minimum green check is bypassed whenever the current
phase's split is exactly zero:

```kotlin
val currentSplitIsZero = split[state.currentPhaseIdx] == 0f
val canSwitch = state.ticksInCurrentPhase >= minGreenTicks || currentSplitIsZero
val actualIdx = if (canSwitch || wantedIdx == state.currentPhaseIdx) wantedIdx
                else state.currentPhaseIdx
```

When `split[currentPhaseIdx] == 0f`, the current phase has been explicitly zeroed out. The
zero-split bypass applies uniformly across all tiers:

- `ManualControl` produces exactly `[0,…,1,…,0]` — all non-selected phases are zero, so switching
  away from any phase is immediate. Player selection is always instantaneously respected.
- `FixedTime` with an explicit zero in `playerSplit` skips that phase immediately, consistent with
  the player's stated intent.
- `InductiveLoop`: a phase reaches `split==0` only after all 5 history entries record zero demand
  for it. This is the correct threshold — the phase is genuinely empty, not just transiently idle.
- `TrafficCamera`: same as `InductiveLoop`; zero demand cached across the update interval produces
  a zero split entry.

The zero-split rule is not an exception to minimum green — it is part of the universal invariant.
"Minimum green" means "hold a phase that has allocated time"; a phase with `split==0` has no
allocated time and was never started in any meaningful sense.

**No `cycleLength` floor needed.** Very short cycle lengths (e.g. 15 ticks) give a small
`minGreenTicks` (e.g. 2 ticks at `minGreenFraction=0.10`), which is correct — the player chose a
short cycle deliberately and minimum green scales proportionally. The 5-tick averaging is
independent of `cycleLength` and provides its own smoothing at any cycle length.

#### `BalanceConfig` additions

```kotlin
val minGreenFraction: Float = 0.10f,       // fraction of cycleLength; minimum phase hold before a switch
val inductiveLoopHistorySize: Int = 5,     // rolling-average window depth for InductiveLoop split
```

#### `PhaseSchedulerImpl` changes

`PhaseSchedulerImpl` is constructed with `BalanceConfig` injected (same pattern as
`VehicleMovementEngineImpl`). The `PhaseScheduler.tick()` interface signature is **unchanged** —
the minimum green fraction is an internal implementation concern, not a per-call parameter.

Updated tick algorithm (additions in bold):

```
newCyclePhase = (state.cyclePhase + 1f / cycleLength) % 1f
boundaries    = cumulativeBoundaries(split)
wantedIdx     = indexOfPhaseAt(newCyclePhase, boundaries)

currentSplitIsZero = split[state.currentPhaseIdx] == 0f
minGreenTicks      = round(minGreenFraction × cycleLength)
canSwitch          = state.ticksInCurrentPhase >= minGreenTicks || currentSplitIsZero

actualIdx = if (canSwitch || wantedIdx == state.currentPhaseIdx) wantedIdx
            else state.currentPhaseIdx

newTicksInPhase = if (actualIdx != state.currentPhaseIdx) 0
                 else state.ticksInCurrentPhase + 1

newState = state.copy(
    cyclePhase          = newCyclePhase,
    currentPhaseIdx     = actualIdx,
    ticksInCurrentPhase = newTicksInPhase,
    // cameraState / inductiveLoopState passed through unchanged
)
output = SignalOutput(phases[actualIdx], phases[nextIdx], nextPhaseIn)
```

`nextIdx` and `nextPhaseIn` are computed from `actualIdx` (the held or switched index), not
`wantedIdx`, so hints remain consistent with the actual active phase.

#### Why these two mechanisms are complementary

The two mechanisms operate at different layers and address different failure modes:

- **Averaging (SplitProvider, demand tiers)** prevents *boundary teleportation* — the large
  discrete jumps that occur when binary `InductiveLoop` demand flips entirely in one tick. It is
  not applied to `ManualControl` or `FixedTime`, which produce deliberate, player-authored splits
  that should not be smoothed.
- **Minimum green (PhaseScheduler, all tiers)** is the universal *backstop*: even for tiers that
  never teleport boundaries (e.g. `FixedTime`), no phase can be abandoned before it has had a
  meaningful hold time. This applies regardless of how the split arrived.

Combined behaviour for `InductiveLoop`:

- Brief fluctuation (1–2 ticks): averaged split barely moves; minimum green not even reached.
- Moderate fluctuation (3–4 ticks): averaged split shifts the dominant boundary; minimum green
  prevents the switch until the minimum hold has elapsed.
- Sustained demand shift (5+ ticks): averaged split fully reflects the new dominant phase;
  `ticksInCurrentPhase` will have exceeded `minGreenTicks` by then; switch occurs cleanly.

The resulting visual behaviour: phases hold for a perceptible window across all tiers, transitions
are smooth and proportional to demand, and there is no per-tick flickering.

---

## Research

### Phase set validity proofs

**IntersectionX and IntersectionT — shared-endpoint proof (input-priority scheme)**

Each phase contains (a) own paths all starting from the prioritized arm `I`, and (b) one bonus
path ending at the output side of arm `I`: either the right-turn X→I (CCW-prev arm X) or the
reverse straight-through opp(`I`)→`I`.

Two chords share an endpoint on the CCW circle ↔ they cannot have alternating endpoints ↔ they
cannot cross. All pairs within a phase share arm `I` as an endpoint:

- Any two own paths (I→Y) and (I→Z): both chords start at `I` → shared source. → No crossing. ✓
- Any own path (I→Y) vs right-turn bonus (X→I): chord (I,Y) and chord (X,I) share endpoint `I`. → No crossing. ✓
- Any own path (I→Y) vs reverse straight-through (opp(I)→I): chord (I,Y) and chord (opp(I),I) share endpoint `I`. → No crossing. ✓

All phases for both IntersectionX and IntersectionT are valid under this proof. ✓

The proof is structurally simpler than the old scheme's CCW-arc containment analysis and applies
uniformly to all 4+4 phases without case enumeration.

**IntersectionT excluded-path rule** — why the excluded path (Y→X) conflicts:

In the phase blocking arm X with non-blocked arms Y (CCW-next of X) and Z (CCW-before X):
the dominant movement is `Z→Y` (straight through) or `Y→Z`. The chord for `Y→X` crosses the
chord for `Z→Y` because X lies strictly between Z and Y on the CCW circle. Excluding `Y→X`
eliminates the only real chord conflict in the phase; all remaining 3 paths are conflict-free.

### Zero-duration phases in the cycle-position model

With `split = [0, 0, 0.7, 0.3]` the cumulative boundaries are `[0, 0, 0, 0.7, 1.0]`. Phases 0 and
1 have zero-width intervals `[0,0)`. For any `cyclePhase ≥ 0`, the `lastIndexWhere { boundaries[i] ≤ cyclePhase }`
algorithm returns index 2 — phases 0 and 1 are skipped without any special-casing. This is why the
floor is unnecessary: zero-width phases are structurally invisible to the cycle-position model.

The only requirement: `split.sum() == 1.0`. As long as at least one phase has non-zero split, the
model is well-defined.

### Greenway structure and offset design

#### Why an ordered path is the right structure

A greenway's guarantee — "vehicles traveling at design speed find green at every intersection" — requires computing a travel-time offset from each intersection to the next. This requires a **well-defined ordering** (so "next" is unambiguous) and **acyclicity** (so offsets don't circularly depend on each other). This rules out general graphs. A directed linear chain or directed tree satisfies both requirements.

Formally: a greenway is a **directed path** (for v1) or **directed tree** (for future). Vehicles traveling root→tail encounter green at each node. Directed trees allow branching (one road splits into two) but not merging (two roads converging would create contradictory offset requirements for the merge node).

#### Why the implication model was insufficient

The old `GreenwayImplication(triggerPath, consequentPath, tickOffset)` encoded *what* a greenway does (phase-offset constraints) without encoding *what it is* (an ordered path). This made topology validation, conflict detection, and offset recomputation hard. The new `members: List<GreenwayMember>` model makes the structure explicit; implications are derivable from it on demand.

The `throughPath: EdgeId` per member is necessary because different intersection types have the through-direction at different phase indices. A T-intersection blocking the side road may have E→W in phase 0; an X-intersection has E→W also in phase 0; but a T-intersection blocking the north arm might have E→W in a different phase. Encoding the specific internal edge makes the offset formula independent of phase-index assumptions.

#### cyclePhase offset derivation

Let root be `m₀` with current `cyclePhase₀`. The through-phase for `m₀` has index `p₀`, which starts
at cumulative boundary `B₀[p₀] = sum(split₀[0..p₀-1])`. A vehicle departs `m₀` when `cyclePhase₀ = B₀[p₀]`
and arrives at member `mₖ` after `Tₖ` ticks (cumulative road travel from root). For `mₖ`'s through-phase
`pₖ` to be active at arrival:

```
initial_cyclePhaseₖ = initial_cyclePhase₀ + Bₖ[pₖ] − B₀[p₀] − Tₖ / C    (mod 1)
```

**Special case (all same through-phase index, e.g. all X-intersections on E-W corridor):**
`B[p] = 0` for all members → formula reduces to `initial_cyclePhaseₖ = initial_cyclePhase₀ − Tₖ/C (mod 1)`.

**On `cycleLength` change**: since `Tₖ/C` changes, recompute all non-root `cyclePhase` values using
stored `travelTicksFromRoot` and the new C. The action handler (`SetGreenwayCycleLength`) performs
this recomputation in the app layer.

**On split change** (InductiveLoop/TrafficCamera): `Bₖ[pₖ]` shifts as split changes, so the baked
offset becomes approximate. This is intentional: the user specified "split is independent of
greenways." Adaptive split trades greenway precision for cross-traffic efficiency. Vehicles may
occasionally encounter a brief red; the greenway still significantly improves coordination versus
no greenway.

#### PhaseScheduler has no greenway awareness

`PhaseScheduler` always uses `state.cyclePhase` as-is. All greenway coordination is performed by
the app-layer action handlers that set `cyclePhase` when a greenway is created or its `cycleLength`
changes. This keeps `PhaseScheduler` a pure, simple function of its inputs.

### Cycle-position robustness analysis

The `cyclePhase` float advances by `1/cycleLength` per tick. Accumulated floating-point error
after `T` ticks: `ε ≈ T × (1/cycleLength) × machine_epsilon ≈ T × 2e-7 / cycleLength`. For
the longest plausible session (480 ticks/day × 100 days × cycleLength 60): `ε ≈ 0.003`, i.e.
less than 0.2 ticks of position error. This is negligible relative to phase boundary granularity.

---

## `core_architecture.md` changes required

Update these sections when merging:

1. **`TopologyIntersection`**: remove `signalTier`, `automations`, `currentPhaseIndex`, `phaseElapsedTicks`. Update comment.
2. **`SignalPhase`**: remove `greenDurationTicks`, `phaseOffset`. Add "phases are not a partition" invariant.
3. **`SignalTier`**: `ManualControl` becomes `data class ManualControl(val activePhaseIndex: Int = 0)`. `FixedTime` drops `phaseDurationOverrides`, gains `playerSplit: List<Float>`. `InductiveLoop` and `TrafficCamera` become `data object`.
4. **`SessionState`**: add `intersectionControl`, `signalOutput`, `phaseSchedulerState`.
5. **Signal Control section**: update contract descriptions for all three new components. Add `IntersectionControl`, `SignalOutput`, `PhaseSchedulerState`, `CameraObservationState` type definitions.
6. **Greenways section**: replace `GreenwayImplication`/`implications` with `GreenwayMember`/`members` ordered list. Update `Greenway` contract. Clarify that `Greenway.cycleLength` is authoritative; `DrawGreenway` resets all members to `defaultCycleLengthTicks` and bakes `cyclePhase` offsets.
7. **`IntersectionAutomation.GreenwayNode`**: rename `phaseOffset: Int` to `travelTicksFromRoot: Int`. Update semantics: "cumulative road travel time from greenway root to this intersection in ticks; immutable after creation."
8. **Key invariants**: add "cycle-position model: `cyclePhase ∈ [0.0,1.0)` is independent of cycleLength and split changes — changing either requires no remapping of position"; "phases not a partition: every internal path in at least one phase"; "greenway cyclePhase invariant: for greenway member mₖ with root m₀, `cyclePhaseₖ = (cyclePhase₀ + Bₖ[pₖ] − B₀[p₀] − Tₖ/C) mod 1` holds at greenway creation and after any cycleLength change."
9. **`VehicleMovementEngine` constraints**: update signal-phase gating to read `state.signalOutput[id].currentPhase` instead of `TopologyIntersection.currentPhaseIndex`.

---

## Test Specifications

### `TopologyGraphTest.kt` additions (§1)

**T-TB-015: X-intersection has exactly 4 phases**
```kotlin
// For every IntersectionX in the topology: intersection.phases.size == 4
```

**T-TB-016: X-intersection each phase prioritizes one input (3 own paths) plus CCW-prev bonus (1 path)**
```kotlin
// Phase order: N=0, W=1, S=2, E=3. CCW-prev: N←E, W←N, S←W, E←S.
// For each phase index i: exactly 3 paths from phaseOrder[i] + 1 path from ccwPrevOf[phaseOrder[i]].
val phaseOrder = listOf(N, W, S, E)
val ccwPrevOf = mapOf(N to E, W to N, S to W, E to S)
for ((idx, phase) in intersection.phases.withIndex()) {
    val pArm = phaseOrder[idx]
    val countByDir = phase.greenPaths.groupBy { topology.nodes[topology.edges[it]!!.from]!!.direction }
        .mapValues { it.value.size }
    assert(countByDir[pArm] == 3)               // all own paths present
    assert(countByDir[ccwPrevOf[pArm]] == 1)    // bonus right-turn present
    assert(countByDir.size == 2)                 // no other from-directions
}
```

**T-TB-017: X-intersection all 12 internal paths covered across 4 phases**
```kotlin
val covered = intersection.phases.flatMap { it.greenPaths }.toSet()
assert(covered == intersection.internalPaths)
```

**T-TB-018: T-intersection has exactly 3 phases; each prioritizes exactly one input arm**
```kotlin
// Prioritized arm = the arm whose count of paths in greenPaths equals n-1 (all own paths, where n=3).
// The 3 phases must prioritize 3 distinct arms.
val n = intersection.inputs.size  // == 3
val prioritizedArms = intersection.phases.map { phase ->
    val countByDir = phase.greenPaths
        .groupBy { topology.nodes[topology.edges[it]!!.from]!!.direction }
        .mapValues { it.value.size }
    intersection.inputs.keys.single { arm -> (countByDir[arm] ?: 0) == n - 1 }
}
assert(prioritizedArms.toSet().size == 3)
```

**T-TB-019: Roundabout has exactly 1 phase with all paths green**
```kotlin
assert(intersection.phases.size == 1)
assert(intersection.phases[0].greenPaths == intersection.internalPaths)
```

**T-TB-020: No phase contains chord-conflicting paths**
```kotlin
// For every intersection, every phase, every pair of paths: !pathsConflict(from1,to1,from2,to2)
```

### `PhaseSchedulerTest.kt` (new, §3)

**T-PS-001: FixedTime cycles through phases at correct positions**
```kotlin
// equal split, 4 phases, cycleLength=40. Phase 0 occupies [0.0, 0.25), phase 1 [0.25, 0.5), etc.
// After 10 ticks: cyclePhase ≈ 10/40 = 0.25 → entering phase 1.
```

**T-PS-002: Single-phase intersection (roundabout) never advances**
```kotlin
// After 200 ticks: currentPhase always == phases[0].
```

**T-PS-003: Split change does not reset cyclePhase**
```kotlin
// After 15 ticks (cyclePhase = 0.25), split changes from [0.5,0.5] to [0.25,0.75].
// On next tick: cyclePhase = 0.25 + 1/cycleLength (no reset).
// Phase boundary at 0.25 → still in (or just entering) phase 1.
```

**T-PS-004: cycleLength change does not reset cyclePhase**
```kotlin
// cyclePhase = 0.5. cycleLength changes from 60 to 120. Next tick: cyclePhase = 0.5 + 1/120.
// Phase determination unchanged: still in the second half of the cycle.
```

**T-PS-005: ManualControl stays on selected phase**
```kotlin
// split = [0, 1, 0, 0]. After 200 ticks: currentPhase always == phases[1].
```

**T-PS-006: ManualControl switches immediately when split changes**
```kotlin
// split = [0, 1, 0, 0] for 10 ticks, then [0, 0, 1, 0].
// On tick 11: currentPhase == phases[2] immediately.
```

**T-PS-007: nextPhaseIn counts down monotonically**
```kotlin
// FixedTime equal split, cycleLength=40. After tick 1: nextPhaseIn < after tick 0.
// At phase boundary: nextPhaseIn jumps to next phase's full remaining time.
```

**T-PS-008: Determinism**
```kotlin
val (stateA, outA) = scheduler.tick(intersection, cycleLength, split, initialState)
val (stateB, outB) = scheduler.tick(intersection, cycleLength, split, initialState)
assert(stateA == stateB && outA == outB)
```

### `SplitProviderTest.kt` (§4 + §7 updates)

Test vehicles must have `remainingRoute = listOf(approachEdge, internalPathEdge)` so
`intendedInternalPath` is populated. The test helper `movingVehicle(edgeId, intendedPath)` should
set `remainingRoute = listOf(edgeId, intendedPath)`.

**T-SP-001: Fair-share attribution — exclusive path drives its phase**
```kotlin
// X-intersection. 4 vehicles intending W→E (exclusive to Phase W = index 1).
// All vehicles stopped (velocity=0) at the front of the W approach edge.
// phaseDemand[1] (Phase W) dominates → split[1] is largest.
```

**T-SP-002: Fair-share attribution — shared path distributes equally**
```kotlin
// 2 vehicles on N approach, all intending N→W (shared between Phase N=index 0 and Phase W=index 1).
// phaseDemand[0] += 2/2 = 1, phaseDemand[1] += 2/2 = 1 → equal contribution.
// Phase N > Phase W only if additional N-approach vehicles intend N→S or N→E (exclusive to Phase N).
```

**T-SP-003: All-zero demand → equal split**
```kotlin
// No vehicles anywhere. split = [0.25, 0.25, 0.25, 0.25] (4-phase intersection).
```

**T-SP-004: Split always sums to 1.0**
```kotlin
// For any tier, any vehicle distribution: abs(split.sum() - 1f) < 1e-5f
```

**T-SP-005: Zero-split phases are preserved**
```kotlin
// FixedTime(playerSplit=[1,0,0,0]). Output: split == [1f, 0f, 0f, 0f].
// Phase 0 covers [0,1.0); phases 1–3 have zero-width intervals and are never activated.
```

**T-SP-006: TrafficCamera caches demand; refreshes every trafficCameraUpdateIntervalTicks**
```kotlin
// 3 vehicles on N approach, intending specific N→X paths, velocity=0 at front — demand computed.
// At tick 1 (< updateInterval): still uses cached demand.
// At tick updateInterval: demand recomputed, 0 vehicles → equal split.
```

**T-SP-007: Queue gap breaks demand — vehicles behind gap > 1 cell are excluded**
```kotlin
// Approach edge has 6 cells. Vehicle A at cell 5 (front), velocity=0.
// Vehicle B at cell 3, velocity=0 — gap = 1 cell (cell 4 empty). B is included.
// Vehicle C at cell 1, velocity=0 — gap = 1 cell from B (cell 2 empty). C is included.
// Vehicle D at cell 0, velocity=0 — gap = 0 from C. D is included.
// But: if vehicle B is at cell 2, gap from A = 2 cells → B and everything behind excluded.
```

**T-SP-008: High-velocity vehicle breaks queue**
```kotlin
// Approach edge. Vehicle A at cell 4, velocity=0 (queued).
// Vehicle B at cell 2, velocity=2 (moving freely). B is excluded; queue = [A] only.
```

### `PhaseSchedulerTest.kt` additions (§8)

**T-PS-009: Minimum green time prevents early switch**
```kotlin
// 4-phase intersection, cycleLength=60, minGreenFraction=0.10 → minGreenTicks=6.
// split=[1,0,0,0] for 3 ticks, then split=[0,1,0,0].
// On ticks 4–8: currentPhase still == phases[0] (ticksInCurrentPhase < 6).
// On tick 9: currentPhase == phases[1].
```

**T-PS-010: Zero-split current phase bypasses minimum green immediately**
```kotlin
// split=[0,1,0,0] from tick 1 (phase 1 active). On tick 2: split=[0,0,1,0].
// split[1] == 0f → switch happens on tick 2 regardless of ticksInCurrentPhase.
// currentPhase == phases[2] on tick 2.
```

**T-PS-011: ManualControl phase change is instantaneous**
```kotlin
// split=[0,1,0,0] (ManualControl activePhaseIndex=1). After minGreenTicks-1 ticks,
// split changes to [0,0,1,0] (player selects phase 2).
// split[1] == 0f → immediate switch. currentPhase == phases[2] on the very next tick.
```

**T-PS-012: ticksInCurrentPhase resets to 0 on phase switch**
```kotlin
// Phase switches from 0 to 1. On the tick of the switch: ticksInCurrentPhase == 0.
// On the following tick (still phase 1): ticksInCurrentPhase == 1.
```

**T-PS-013: minGreenTicks scales with cycleLength**
```kotlin
// minGreenFraction=0.10. cycleLength=30 → minGreenTicks=3. cycleLength=120 → minGreenTicks=12.
// In both cases the phase holds for exactly round(0.10 × cycleLength) ticks before switching.
```

### `SplitProviderTest.kt` additions (§8)

**T-SP-009: InductiveLoop averages split over 5-tick history**
```kotlin
// Ticks 1–3: demand on N approach only → raw split=[1,0,0,0].
// Tick 4: demand shifts to W approach only → raw split=[0,1,0,0].
// Tick 4 averaged split: [3/4, 1/4, 0, 0] (3 N-ticks + 1 W-tick in window of 4).
// Tick 8: averaged split == [0,1,0,0] (window fully filled with W-demand).
```

**T-SP-010: InductiveLoop history drains to zero → split[i] becomes exactly 0**
```kotlin
// 5 ticks of demand on N approach (split=[1,0,0,0] raw).
// Then 5 ticks of zero demand on all approaches (equal-split fallback from SplitProvider).
// After 5 zero-demand ticks: averaged split == [0.25, 0.25, 0.25, 0.25] (equal-split average).
// split[0] is not exactly 0 — equal-split means all phases share equally, no phase is zeroed.
// Note: split[i] == 0f only when playerSplit or ManualControl explicitly sets it to zero.
```

**T-SP-011: InductiveLoop history limited to 5 entries; oldest dropped**
```kotlin
// After 10 ticks of alternating demand [1,0,0,0] / [0,1,0,0]:
// splitHistory.size == 5 (not growing unboundedly).
```

### `VehicleMovementEngineTest.kt` additions (§5)

**T-VM-010: Vehicle stops at red**
```kotlin
// X-intersection: signalOutput has currentPhase = phases[0] (W/E green).
// Vehicle on N→S approach, 1 cell before cell 0. After one tick: velocity == 0.
```

**T-VM-011: Vehicle proceeds on green**
```kotlin
// currentPhase = phases[1] (N/S green). Vehicle on N→S path. After one tick: inside intersection.
```

**T-VM-012: Go-on-red at threshold**
```kotlin
// Red for N→S. velocity=3, gap=0. diff=3 >= threshold(2) → vehicle enters cell 0.
// velocity=2, gap=1. diff=1 < threshold(2) → vehicle stops.
```

**T-VM-013: Vehicle already inside intersection not re-gated**
```kotlin
// Vehicle at cell 1 of internal path. Phase changes to red this tick.
// computeGap starts at cell 2; never hits cell==0 gate. Vehicle continues.
```

---

## Edge Cases

- **All-zero demand**: falls back to equal split; no freeze. Zero-duration phases (demand=0, split=0) are allowed for non-demand phases — `cyclePhase` simply skips them.
- **ManualControl phase change**: split switches from `[0,…,1,…,0]` to `[0,…,0,…,1,…,0]` on the next tick after `PlayerAction.SetActivePhase`. `cyclePhase` is unchanged; `indexOfPhaseAt(cyclePhase, newBoundaries)` immediately returns the new active phase since the boundary for the newly selected phase covers `[0, 1.0)`.
- **Split changes faster than one full cycle** (InductiveLoop/TrafficCamera every tick): `cyclePhase` advances monotonically; boundary boundaries move around it. The phase the position lands in is always well-defined by `indexOfPhaseAt`. No thrashing possible: once `cyclePhase` enters a phase's boundary window, it advances through it normally regardless of boundary shifts.
- **Path in multiple phases**: a queued vehicle intending N→W counts toward demand for both phase 1 and phase 2 (fair-share). Both phases get half credit, which is correct — the path can be served in either.
- **Rounding in split × cycleLength**: `round(split[i] * cycleLength)` may not sum exactly to `cycleLength`. `PhaseScheduler` uses the exact float boundaries `[0, s₀, s₀+s₁, …, 1.0]` for phase determination, never integer-rounded boundaries. `nextPhaseIn` uses `round(fractional × cycleLength)` for the int hint; the hint is approximate by design.
- **Single-path phase after floor**: if `split[i]` after flooring is `minPhaseFractionFloor = 0.05f` and `cycleLength = 60`, phase `i` gets 3 ticks per cycle. This is the minimum visible green window.
- **Expansion adds intersection mid-session**: new `IntersectionControl` and `PhaseSchedulerState` entries are created with defaults. `cyclePhase = 0f` places the new intersection at the start of its cycle.
- **Very short cycleLength**: `minGreenTicks = round(minGreenFraction × cycleLength)` may be 1 or 2 ticks for very short cycles. This is correct — the player chose a short cycle. The 5-tick averaging provides its own smoothing independently.
- **InductiveLoop history shorter than 5 entries** (early ticks): average is taken over however many entries exist. The window fills as ticks accumulate; no special-casing needed.
- **Phase switch exactly at minGreenTicks boundary**: on the tick when `ticksInCurrentPhase` first reaches `minGreenTicks`, the switch occurs if `wantedIdx != currentPhaseIdx`. The counter resets to 0 on that tick.
- **Equal-split fallback from all-zero demand does not zero any phase**: equal split `[0.25, 0.25, 0.25, 0.25]` means no phase has `split==0`, so minimum green always applies. This is correct — there is no explicit signal to skip any phase.

---

## Future Hooks

| Future feature | Hook |
|---|---|
| Issue #19 (anticipatory braking) | `SignalOutput.nextPhaseIn` — VME checks if green arrives before vehicle |
| Yellow lights | `nextPhaseIn ≤ yellowWindowTicks` — VME treats as yellow; no PhaseScheduler change |
| Time counter rendering | `SignalOutput.nextPhaseIn` flows to UI unchanged |
| Greenway cyclePhase offset baking | `DrawGreenway` action handler: compute `initial_cyclePhaseₖ = initial_cyclePhase₀ + Bₖ[pₖ] − B₀[p₀] − Tₖ/C` for each member; write to `PhaseSchedulerState.cyclePhase`. No change to PhaseScheduler. |
| Greenway cycleLength change | `SetGreenwayCycleLength` action handler: recompute `cyclePhase` for all non-root members using stored `GreenwayNode.travelTicksFromRoot` and new C |
| Player cycleLength sliders | `PlayerAction.SetCycleLength(intersectionId)` (standalone) + `PlayerAction.SetGreenwayCycleLength(greenwayId)` (propagates to all members) |
| Player split slider (FixedTime) | `PlayerAction.SetFixedSplit(intersectionId, split)` → `SignalTier.FixedTime.playerSplit` |
| ManualControl player toggle | `PlayerAction.SetActivePhase(intersectionId, phaseIndex)` → `SignalTier.ManualControl.activePhaseIndex` |

---

## Out of Scope

- Player controls for `cycleLength` and `split`: no new `PlayerAction` variants this branch.
- Greenway phase coordination: `GreenwayNode` typed but unused; greenway offset mechanism in `PhaseScheduler` is a future addition.
- Yellow light vehicle behaviour: deferred.
- Anticipatory velocity planning (#19): `nextPhaseIn` is the hook; VME look-ahead is a separate branch.
- Any `composeApp` changes.

---

## Files Changed

| File | Change |
|---|---|
| `domain/.../city/Topology.kt` | Remove `signalTier`, `automations`, `currentPhaseIndex`, `phaseElapsedTicks` from `TopologyIntersection` (§1) |
| `domain/.../traffic/SignalPhase.kt` | Remove `greenDurationTicks`, `phaseOffset` (§1) |
| `domain/.../traffic/SignalTier.kt` | `ManualControl` → data class with `activePhaseIndex`; `FixedTime` → `playerSplit: List<Float>`; `InductiveLoop`/`TrafficCamera` → data objects (§2) |
| `domain/.../city/TopologyBuilder.kt` | Replace stub with 4/3/1-phase construction per tile type (§1); replace with unified input-priority `buildIntersectionPhases` (§1a) |
| `domain/.../simulation/BalanceConfig.kt` | Add 4 signal-timing constants (§1); add `minGreenFraction`, `inductiveLoopHistorySize` (§8) |
| `domain/.../traffic/IntersectionControl.kt` | New data class (§2) |
| `domain/.../traffic/SignalOutput.kt` | New data class (§2) |
| `domain/.../traffic/PhaseSchedulerState.kt` | New data class + `CameraObservationState` (§2); add `currentPhaseIdx`, `ticksInCurrentPhase`, `InductiveLoopCacheState` (§8) |
| `domain/.../simulation/SessionState.kt` | Add 3 new map fields (§2) |
| `domain/.../traffic/PhaseScheduler.kt` | New interface (§3); interface unchanged in §8 |
| `domain/.../traffic/PhaseSchedulerImpl.kt` | New implementation — cycle-position model (§3); inject `BalanceConfig`; add minimum green check (§8) |
| `domain/.../traffic/SplitProvider.kt` | New interface (§4) |
| `domain/.../traffic/SplitProviderImpl.kt` | New implementation — fair-share attribution (§4); add 5-tick rolling average for `InductiveLoop` (§8) |
| `domain/.../simulation/VehicleMovementEngineImpl.kt` | Fill signal-phase TODO; add go-on-red (§5) ✅ |
| `app/.../game/SimulationEngineImpl.kt` | Inject `SplitProvider` + `PhaseScheduler`; insert before VME (§6) ✅; call `computeApproachQueues` before `SplitProvider.compute` (§7) |
| `domain/.../traffic/QueueComputation.kt` | New file: `QueueEntry` + `computeApproachQueues()` (§7) |
| `domain/.../traffic/SplitProvider.kt` | Add `approachQueues` parameter to `compute()` (§7) |
| `domain/.../traffic/SplitProviderImpl.kt` | Replace demand computation with queue-based, route-aware version (§7) |
| `domain/.../city/TopologyGraphTest.kt` | Add T-TB-015 to T-TB-020 (§1); update T-TB-016 and T-TB-018 for input-priority scheme (§1a) |
| `domain/.../traffic/PhaseSchedulerTest.kt` | New file: T-PS-001 to T-PS-008 (§3); add T-PS-009 to T-PS-013 (§8) |
| `domain/.../traffic/SplitProviderTest.kt` | New file: T-SP-001 to T-SP-008 (§4 + §7); update T-SP-001 and T-SP-002 for input-priority phase indices (§1a); add T-SP-009 to T-SP-011 (§8) |
| `domain/.../simulation/VehicleMovementEngineTest.kt` | Add T-VM-010 to T-VM-013 (§5) |
| `specs/core_architecture.md` | Update 8 sections as listed above (§1 + §2) |
