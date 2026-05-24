# Feature Specification: NS Model Vehicle Movement and Rendering

**Feature Branch**: `005-ns-vehicle-movement`
**Created**: 2026-05-24
**Status**: Draft
**Input**: User description: "Vehicle movement — NS model simulation and smooth UI rendering of vehicles moving across the city"

## User Scenarios & Testing *(mandatory)*

> **Scope of this branch**: Domain NS movement simulation and full UI rendering of vehicle motion.
> Intersection admission checks — signal-phase (`SignalPhase.greenPaths`) and conflict-matrix
> (`TopologyIntersection.conflicts`) — are NOT implemented in this branch. Vehicles advance
> through intersection nodes based on NS cell-occupancy only. The codebase MUST contain clearly
> marked TODO comments at every intersection admission point. Signal automation and
> `TopologyIntersection` full specification are deferred to the future signalisation branch,
> which will extend this spec.

### User Story 1 — Moving Vehicles Traverse the City (Priority: P1)

During the simulation part of each in-game day, a player watches scheduled vehicles drive
across the city. Every simulation tick advances each Moving vehicle by the Nagel–Schreckenberg
model: vehicles accelerate up to maximum speed when the road ahead is clear, brake behind slower
vehicles, and occasionally dawdle randomly. The player can see the traffic density vary on
different road segments — fast-moving vehicles on open roads, slow queues near busy junctions.

**Why this priority**: Without correct NS model progression, no downstream intersection logic,
gridlock detection, or rendering can be built or validated. This is the engine that everything
else in this branch sits on.

**Independent Test**: Set up a straight two-edge corridor with six vehicles spaced one cell
apart. Run 20 simulation ticks with a fixed seed. Verify that: (a) each vehicle's velocity
follows the NS model rules exactly (acceleration, braking, dawdling); (b) no two vehicles ever
occupy the same cell; (c) the lead vehicle reaches the far end in the number of ticks implied
by the NS model with no vehicle ahead.

**Acceptance Scenarios**:

1. **Given** a Moving vehicle with velocity v and at least v+1 empty cells ahead, **When** the
   simulation tick runs, **Then** the vehicle's velocity increments by 1 (up to vMax from
   BalanceConfig) and it advances by the new velocity.
2. **Given** a Moving vehicle with velocity v and exactly g < v empty cells before the next
   occupied cell, **When** the simulation tick runs, **Then** the vehicle's velocity is set to
   g and it advances by g cells.
3. **Given** a Moving vehicle with velocity > 1 after braking, **When** the dawdling step runs
   with the random draw below dawdlingProbability, **Then** the vehicle's velocity decrements
   by 1 and it advances by the resulting velocity.
4. **Given** a Moving vehicle with velocity 0 (gridlocked), **When** the simulation tick runs,
   **Then** the NS rules are applied as if velocity were 0 — the vehicle remains stationary
   unless the cell ahead becomes free.
5. **Given** two vehicles on different edges that would both advance to the same cell of a
   shared output node's downstream edge, **When** the tick resolves, **Then** exactly one
   vehicle advances and the other remains at its current cell.

---

### User Story 2 — Intersection Traversal via Cell-Occupancy (Priority: P2)

When a vehicle reaches the last cell of a road-lane edge, it passes through a topology node
to continue its journey. For this branch, the only admission rule is NS cell-occupancy: if the
first cell of the downstream internal intersection path is free, the vehicle proceeds; if
occupied, it waits. Multiple vehicles may simultaneously traverse the same intersection on
different internal paths — no conflict matrix check is applied. When two vehicles on different
internal paths both reach an output node and target the same downstream cell in the same tick,
NS blocking prevents the collision: exactly one vehicle proceeds.

**Why this priority**: Without correct intersection traversal, vehicles that reach any junction
will deadlock permanently. This story is a direct dependency of every other simulation story.

**Independent Test**: Construct a minimal X-shaped intersection with several vehicles
approaching from different arms simultaneously. Verify that: (a) vehicles proceed through the
intersection as soon as their target cell is free, regardless of what other internal paths are
occupied; (b) when two vehicles target the same output cell in the same tick, exactly one
proceeds and the other waits; (c) the codebase contains TODO comments at the intersection
admission points.

**Acceptance Scenarios**:

1. **Given** a vehicle at the last cell of a road-lane edge approaching an input node, **When**
   the first cell of the intended internal intersection path is unoccupied, **Then** the vehicle
   enters the internal path and advances according to NS rules.
2. **Given** a vehicle at the last cell of a road-lane edge approaching an input node, **When**
   the first cell of the intended internal intersection path is occupied by another vehicle,
   **Then** gap is treated as 0 and the vehicle remains at its current cell.
3. **Given** two vehicles on different internal paths of the same intersection simultaneously
   targeting the same cell on the downstream road edge past the output node, **When** the tick
   resolves, **Then** exactly one vehicle proceeds (selected by round-robin priority) and the
   other remains at its current cell with velocity set to 0.
4. **Given** a vehicle traversing a roundabout's internal path, **When** the cell ahead on the
   roundabout ring is unoccupied, **Then** the vehicle advances normally; if occupied, the
   vehicle brakes as per NS cell-occupancy blocking.
5. **Given** the codebase at any intersection admission decision point, **When** reviewed,
   **Then** a clearly marked TODO comment is present indicating where signal-phase and
   conflict-matrix checks must be added in the signalisation branch.

---

### User Story 3 — Gridlock Detection and Persistent Retry (Priority: P3)

When a vehicle cannot advance on a given tick — blocked by another vehicle or a fully occupied
downstream cell — it transitions to a gridlocked state with velocity 0. Every
subsequent tick, the simulation attempts NS progression for gridlocked vehicles exactly as for
Moving vehicles. If 60% or more of all active vehicles remain stationary for
`BalanceConfig.gridlockVehicleThresholdTicks` or more consecutive ticks, the game-over condition from
spec 001 FR-011 is triggered.

**Why this priority**: Gridlock is the primary game-over condition. Correct tracking of
stationary vehicles and retry logic is essential for fair game-over detection and for allowing
vehicles to resume after a signal clears.

**Independent Test**: Create a scenario with one vehicle behind a permanently blocked cell.
Confirm that the vehicle's velocity is 0 every tick, the vehicle is classified as gridlocked,
and after the prescribed number of ticks the gridlock counter matches the expected stationary
duration. Then unblock the cell and confirm the vehicle resumes movement on the next tick.

**Acceptance Scenarios**:

1. **Given** a vehicle blocked at an intersection (downstream cell occupied), **When**
   `BalanceConfig.gridlockVehicleThresholdTicks` consecutive ticks pass with the vehicle stationary,
   **Then** it is counted toward the global gridlock threshold for the game-over check.
2. **Given** a gridlocked vehicle, **When** the blocking condition resolves (cell ahead
   becomes free or signal turns green), **Then** the vehicle's velocity is restored by NS
   acceleration rules on the same tick and it is no longer classified as gridlocked.
3. **Given** ≥ 60% of all active vehicles have been stationary for ≥
   `BalanceConfig.gridlockVehicleThresholdTicks` consecutive ticks, **When** the tick completes,
   **Then** the game-over condition is raised as defined in spec 001 FR-011.

---

### User Story 4 — Smooth Animated Vehicle Rendering (Priority: P4)

The player sees vehicles flowing smoothly across roads and through intersections without
visible jumps between simulation ticks. Between every pair of consecutive simulation snapshots,
the rendering layer interpolates each vehicle's position along its geometrically correct lane
path. The velocity at both ends of the interpolation window matches the vehicle's simulation
velocities, ensuring the apparent speed of motion changes without sudden lurches. Curves feel
circular, and vehicles always face along their direction of travel.

**Why this priority**: Smooth rendering is the principal visual quality requirement and the
feature that turns a discrete simulation into a playable game. It has no functional dependencies
beyond the simulation layer being correct (P1–P3).

**Independent Test**: Launch the desktop application with a small city and ≈50 vehicles active.
Observe movement for 30 seconds at the default tick rate. Verify: (a) no vehicle ever teleports;
(b) vehicles on turn tiles follow a visibly curved path; (c) no speed jerk is visible when a
new tick snapshot arrives.

**Acceptance Scenarios**:

1. **Given** two consecutive simulation snapshots with a vehicle at positions A and B on the
   same straight road edge, **When** the renderer interpolates at t ∈ (0, 1), **Then** the
   vehicle's on-screen position lies smoothly between A and B with apparent speed proportional
   to the interpolation parameter.
1a. **Given** a vehicle on edge E1 in snapshot N-1 and on edge E2 in snapshot N (node crossed
   during tick N), **When** the renderer draws at t < t_cross, **Then** the vehicle is drawn
   on E1's geometric path approaching the node; at t > t_cross it is drawn on E2's geometric
   path departing the node; the visual position is continuous at t = t_cross.
2. **Given** a vehicle traversing a turn tile, **When** the renderer draws it at any
   interpolated position, **Then** the vehicle's centre lies on a circular arc matching the
   lane's geometric path and the vehicle is oriented tangent to that arc.
3. **Given** a vehicle traversing a roundabout tile, **When** the renderer draws it at any
   interpolated position, **Then** the vehicle traces a circular path centred on the
   roundabout's centre.
4. **Given** a vehicle whose velocity in snapshot N-1 is v₀ and in snapshot N is v₁,
   **When** the renderer evaluates apparent speed at t=0 and t=1, **Then** apparent speed is
   continuous (no discontinuity at the tick boundary), matching v₀ at t=0 and v₁ at t=1.
5. **Given** the display refresh rate is 120 Hz or higher, **When** the renderer draws between
   the same two snapshots, **Then** additional interpolated frames are rendered at the finer
   time resolution without any changes to the simulation or game-loop layers.

---

### User Story 5 — Vehicle Visual Design and Building Entry/Exit Animations (Priority: P5)

Each vehicle is rendered as a small coloured rectangle with a 2:1 aspect ratio, rounded corners,
a subtle drop shadow, and two small circles on its front face representing headlights. When a
vehicle arrives at its destination, it plays a smooth animation: the car turns 90° toward the
building entrance while its opacity fades from fully visible to fully transparent, disappearing
by the start of the next tick. When a vehicle departs from a building, the reverse animation
plays — the car fades in and turns outward onto the road.

**Why this priority**: The visual design and entry/exit animations make the simulation legible
and satisfying. Arrival and departure animations prevent vehicles from suddenly appearing or
vanishing in open space, which would confuse the player.

**Independent Test**: Observe a vehicle that has just received a DepartureDecision. Confirm:
(a) the departure fade-in animation is visible and completes within one tick interval; (b) after
the vehicle completes its route, the arrival fade-out and turn animation is visible and the
vehicle is fully gone by the start of the next tick; (c) at no point does a vehicle appear or
disappear instantaneously without an animation.

**Acceptance Scenarios**:

1. **Given** a vehicle that reaches its destination entrance cell on tick N, **When** the
   renderer draws the interpolation period between tick N and tick N+1, **Then** the vehicle
   turns toward the building's side and fades from fully opaque to fully transparent, completing
   the animation before tick N+1 begins.
2. **Given** a vehicle that transitions from Parked to Moving on tick N, **When** the renderer
   draws the interpolation period between tick N-1 and tick N, **Then** the vehicle fades from
   transparent to fully opaque while rotating outward from the building entrance, completing
   the animation before tick N is fully shown.
3. **Given** any vehicle in Moving state between two snapshots, **When** the renderer draws it,
   **Then** it appears as a filled rectangle with 2:1 aspect ratio, rounded corners, a drop
   shadow, and two headlight circles on its leading face.
4. **Given** opacity transitions during entry or exit animations, **When** the renderer
   evaluates opacity at any t ∈ [0, 1], **Then** opacity is a smooth monotonic function of t
   with no discontinuities.

---

### Edge Cases

- What happens when a vehicle is on the final route edge approaching its destination entrance
  cell? (Gap is capped at the distance to the entrance cell, so the vehicle decelerates
  naturally over preceding ticks and arrives at the entrance cell without overshoot. On the
  tick the vehicle reaches the entrance cell it transitions to Parked immediately.)
- What happens when two vehicles simultaneously attempt to enter the same internal intersection
  path from different input nodes? (Each input node has at most indeg 1, so two vehicles can
  never arrive at the same internal path from two different sources simultaneously; this case
  cannot arise by topology definition.)
- What happens when a vehicle's intended next edge is occupied at every cell (completely full)?
  (The vehicle waits at the last cell of its current edge; its velocity is set to 0; it is
  classified as gridlocked and retries every tick.)
- What happens when a roundabout is fully occupied (every internal path cell taken)? (Vehicles
  at the last cell of any approach edge wait; NS cell-occupancy blocking prevents entry to the
  occupied ring cell; this is a standard deadlock scenario counted toward the gridlock threshold.)
- What happens to the rendering when a vehicle appears in snapshot N but not in snapshot N-1
  (just spawned)? (The departure fade-in animation is played; t=0 shows fully transparent and
  the vehicle reaches full opacity as t→1.)
- What happens to the rendering when a vehicle appears in snapshot N-1 but not in snapshot N
  (just arrived)? (The arrival fade-out animation is played; t=0 shows full opacity and the
  vehicle fades to transparent as t→1.)
- What happens if the interpolation parameter t lands exactly at 0 or 1? (The vehicle is drawn
  at the exact position from snapshot N-1 (t=0) or snapshot N (t=1) with no approximation.)
- What happens when a vehicle's route ends but the entrance cell is occupied by another vehicle
  already at that cell? (The vehicle waits at the cell before the entrance cell, classified as
  gridlocked, and reattempts every tick until the entrance cell is free.)

## Requirements *(mandatory)*

### Functional Requirements

**NS Model Progression**

- **FR-001**: Each Moving vehicle MUST carry a velocity field — an integer in the range 1–5
  inclusive. A gridlocked vehicle is represented as `VehicleState.Moving(velocity = 0)`.
  Spec 004 introduced `VehicleState.Gridlocked` as a separate sealed variant; spec 005 MUST
  remove it exhaustively — every file in domain/ and app/ that pattern-matches on or
  constructs `VehicleState.Gridlocked` MUST be migrated to `Moving(velocity = 0, ...)` in
  this branch. No caller may reference `VehicleState.Gridlocked` after this branch merges.
  Gridlock is a runtime classification, not a distinct type.
- **FR-001a**: `VehicleState.Moving` MUST carry a `remainingRoute: List<EdgeId>` field,
  populated from `DepartureDecision.route` when the vehicle transitions from Parked to Moving.
  `remainingRoute[0]` MUST equal `position.edgeId` at all times (invariant). When a vehicle
  advances past a topology node from edge E1 to edge E2, the engine MUST produce a new Moving
  state with `remainingRoute = remainingRoute.drop(1)`, making E2 the new head.
  `remainingRoute` MUST be non-empty for all Moving vehicles; a vehicle whose
  `remainingRoute.size == 1` is on its final route edge (approaching its destination).
- **FR-002**: The domain simulation engine MUST advance all Moving vehicles simultaneously
  on each tick using the four-step Nagel–Schreckenberg progression:
  1. **Acceleration**: if `velocity < vMax` (from BalanceConfig) and `gap > velocity`,
     increment velocity by 1.
  2. **Braking**: if `gap ≤ velocity`, set velocity to `gap`. `gap` is the count of
     unoccupied cells from the vehicle's current position up to (but not including) the next
     occupied cell or the end of the available traversal horizon.
  3. **Dawdling**: with probability `dawdlingProbability` (from BalanceConfig), decrement
     velocity by 1 (minimum 0).
  4. **Movement**: advance the vehicle by `velocity` cells along its route.
- **FR-003**: For computing `gap`, the simulation engine MUST look ahead across edge boundaries
  following the vehicle's planned route. The gap is bounded by whichever of the following comes
  first: (a) the first occupied cell ahead, (b) a node boundary where the downstream cell is
  occupied, or (c) the vehicle's destination entrance cell (on the final route edge). On the
  final route edge, gap MUST be capped at the number of cells between the vehicle's current
  position and the entrance cell, so the vehicle decelerates naturally and arrives without
  overshooting.
- **FR-004**: For this branch, a vehicle at the last cell of a road-lane edge advances through
  the input topology node based on NS cell-occupancy only: if the first cell of the downstream
  internal intersection path is unoccupied, the vehicle proceeds; if occupied, gap is 0 and
  the vehicle waits. Signal-phase and `TopologyIntersection.conflicts` checks are NOT
  implemented in this branch. The codebase MUST contain a clearly marked TODO comment at the
  intersection admission decision point, indicating that signal-phase and conflict-matrix checks
  must be inserted when the signalisation branch is implemented.
- **FR-005**: Advancement across a node MUST happen atomically within a single tick: when a
  vehicle advances through an input node and onto an internal path, its final `CellPos` after
  the tick reflects its position on the internal path edge.
- **FR-006**: When two or more vehicles from different internal intersection paths would
  advance to the same cell on the downstream road-lane edge past an output topology node in the
  same tick, the simulation MUST select exactly one vehicle to proceed. Selection MUST use a
  deterministic round-robin scheme keyed on a stable vehicle ordering (e.g., by VehicleId).
  Non-selected vehicles remain at their current cell with velocity set to 0.
- **FR-007**: All vehicles — Moving or Gridlocked — MUST be advanced within a single atomic
  simulation pass per tick. No vehicle's final position for tick N may depend on another
  vehicle's tick-N movement (all movement is computed from tick N-1 state).

**Vehicle Arrival and Departure**

- **FR-012**: When a vehicle's position after NS advancement lands on its destination entrance
  cell (identified via the spec 003 building entrance map), the simulation MUST transition it
  to `Parked` at that tick, increment the building's parked-vehicle count, and remove it from
  the topology graph. Because the entrance cell acts as a gap terminator (FR-003), the vehicle
  will arrive at the entrance cell exactly in the normal case. Any residual overshoot (a safety
  net for edge cases) MUST be silently discarded.
- **FR-013**: A vehicle that was newly added to the topology graph on tick N (transitioning
  from Parked to Moving via a `DepartureDecision` from spec 004) MUST participate in the
  tick-N NS pass with its initial velocity of 1.

**Gridlock**

- **FR-014**: A Moving vehicle is classified as gridlocked on a given tick if its velocity
  after NS progression is 0 and it did not advance (blocked by cell occupancy). Spec 005 MUST
  add a `stationaryTicks: Int = 0` field to `VehicleState.Moving` (alongside the existing
  `position: CellPos` and `velocity: Int`). `VehicleMovementEngine` MUST increment this
  counter by 1 when the vehicle does not advance, and reset it to 0 when the vehicle advances
  at least one cell. The simulation MUST trigger the game-over condition when ≥ 60% of all
  active vehicles have `stationaryTicks ≥ BalanceConfig.gridlockVehicleThresholdTicks`, per spec 001
  FR-011. `BalanceConfig.gridlockVehicleThresholdTicks: Int` (already present, default 300)
  is the per-vehicle threshold; no new BalanceConfig field is required.
- **FR-015**: A gridlocked vehicle MUST be retried on every subsequent tick with full NS
  progression. As soon as the vehicle advances at least one cell, it is no longer classified
  as gridlocked and its `stationaryTicks` counter resets to 0.

**Game Loop Integration**

- **FR-035**: Within each game-loop iteration, the app layer MUST call
  `DayCycleOrchestrator.onTick()` — which produces `vehiclesToCreate` and `vehiclesToPark` —
  and apply the resulting state changes to `SessionState` BEFORE calling
  `VehicleMovementEngine.tick()`. This ordering guarantees that vehicles added as new
  departures on tick N participate in the same tick's NS pass with their initial velocity of 1,
  as required by FR-013. No vehicle that is parked or created during the orchestrator step may
  influence the cell-occupancy state seen by `VehicleMovementEngine` until after that pass
  completes.

**Rendering Architecture**

- **FR-016**: The rendering layer MUST operate on exactly two consecutive `SessionState`
  snapshots — the state from tick N-1 and the state from tick N — and a real-time interpolation
  parameter t ∈ [0, 1] representing fractional elapsed time within the tick interval. The
  simulation and rendering layers MUST remain strictly separated; the renderer MUST NOT modify
  any simulation state.
- **FR-017**: For each vehicle present in both snapshot N-1 and snapshot N whose `EdgeId` is
  the same in both snapshots (same-edge tick), the renderer MUST compute the vehicle's visual
  position by cubic Hermite interpolation along that edge's `LaneGeometry`, using the vehicle's
  velocity in snapshot N-1 as the tangent at t=0 and the velocity in snapshot N as the tangent
  at t=1. This guarantees the velocity derivative of the visual trajectory is continuous at
  tick boundaries.
- **FR-017a**: For a vehicle whose `EdgeId` differs between snapshot N-1 (edge E1) and
  snapshot N (edge E2) — meaning the vehicle crossed a topology node during tick N — the
  renderer MUST split the interpolation at the node crossing point:
  1. For t ∈ [0, t_cross]: interpolate along E1's `LaneGeometry` from the vehicle's
     snapshot-N-1 progression to E1's end (progression 1.0).
  2. For t ∈ [t_cross, 1]: interpolate along E2's `LaneGeometry` from E2's start
     (progression 0.0) to the vehicle's snapshot-N progression.
  `t_cross` MUST equal the number of remaining cells on E1 from the snapshot-N-1 position
  divided by the vehicle's tick-N velocity (i.e., the fraction of the tick spent on E1).
  Hermite tangents MUST be applied at t=0 (using snapshot-N-1 velocity on E1) and t=1
  (using snapshot-N velocity on E2); the crossing point at t_cross is a geometric join with
  no additional tangent constraint.
- **FR-018**: The renderer MUST obtain each vehicle's position and progression factor by
  calling `TopologyGraph.cellPosToTileLocation` on both snapshots. The `TileLocation`
  progression factor and `EdgeId` together determine the vehicle's exact place in the lane's
  geometric path within a tile.

**Lane Geometry Paths**

- **FR-019**: The rendering layer MUST precompute and cache a geometric path for every directed
  road-lane edge in the topology graph. A geometric path maps a continuous progression
  value in [0, 1] (spanning the full edge) to a 2D position and heading angle within the
  tile grid's coordinate space.
- **FR-019a**: The rendering layer MUST precompute and cache a `BuildingSideDirection` for
  every entrance cell in the topology graph (all `CellPos` keys in the spec 003 entrance map).
  `BuildingSideDirection` is either `LEFT` or `RIGHT` relative to the lane's travel direction
  at that entrance cell, determined by comparing the entrance tile's `TilePos` with the
  adjacent `TilePos` values belonging to the building. This value is computed once during the
  same pass that builds `LaneGeometry` paths, and is used exclusively by the entry and exit
  animation logic.
- **FR-020**: For straight road tiles, each lane's geometric path MUST be a straight line
  segment along the lane's centre line, parallel to the road direction.
- **FR-021**: For turn road tiles, the inner-lane geometric path MUST be a circular arc with
  radius equal to the perpendicular distance from the turn tile's geometric centre to the
  inner-lane centre line. The outer-lane geometric path MUST be a circular arc with radius
  equal to the perpendicular distance to the outer-lane centre line. Both arcs MUST share the
  same centre point (the turn tile's geometric centre) and span 90°.
- **FR-022**: For internal intersection paths classified as straight-through, the geometric
  path MUST be a straight line segment crossing the intersection tile. For right-turn internal
  paths, it MUST be a 90° circular arc equivalent in radius to a turn tile's inner arc.
  For left-turn internal paths, it MUST be a 90° circular arc equivalent in radius to a turn
  tile's outer arc. These paths MUST be centred on the intersection tile's geometric centre.
- **FR-023**: For roundabout tiles, the geometric path MUST be a circular arc centred on the
  roundabout tile's geometric centre, with a radius equal to the distance from the centre to
  the roundabout lane's centre line.
- **FR-024**: At every interpolated position along any geometric path, the vehicle's heading
  MUST be tangent to the path. Heading MUST be computed analytically (not by finite difference)
  to guarantee smoothness at arc endpoints.

**Vehicle Visual Design**

- **FR-025**: Each vehicle MUST be rendered as a filled rectangle with a 2:1 length-to-width
  aspect ratio, with uniformly rounded corners. The vehicle rectangle MUST be positioned and
  oriented so that its long axis aligns with the heading tangent at its interpolated position.
- **FR-026**: Each vehicle MUST cast a small drop shadow rendered slightly offset below and
  to one side of the vehicle rectangle, at reduced opacity, to give the vehicle visual depth
  above the road surface.
- **FR-027**: Each vehicle MUST display two small filled circles on its leading face
  representing headlights. The circles MUST be positioned symmetrically relative to the
  vehicle's width axis.
- **FR-028**: Additional vehicle visual attributes (colour, markings, scale relative to tile
  size) MUST be defined as constants in a `VehicleRenderConfig` object accessible to the
  rendering layer, so they can be tuned without modifying rendering logic.

**Entry and Exit Animations**

- **FR-029**: When a vehicle is present in snapshot N-1 but absent from snapshot N (arrival
  at destination), the renderer MUST play an arrival animation during the interpolation period.
  The animation MUST simultaneously: (a) rotate the vehicle 90° in the `BuildingSideDirection`
  precomputed for that entrance cell (FR-019a), and (b) linearly reduce opacity from 1.0 at
  t=0 to 0.0 at t=1. The vehicle MUST be fully invisible at t=1.
- **FR-030**: When a vehicle is absent from snapshot N-1 but present in snapshot N (fresh
  departure from a building), the renderer MUST play a departure animation during the
  interpolation period. The animation MUST simultaneously: (a) rotate the vehicle 90° in the
  direction opposite to the `BuildingSideDirection` of the exit cell's corresponding entrance
  tile (the reverse of the arrival rotation, FR-019a), and (b) linearly increase opacity from
  0.0 at t=0 to 1.0 at t=1.
- **FR-031**: No vehicle MUST appear or disappear instantaneously at any display frame;
  every spawn and despawn MUST be covered by the corresponding animation.

**Testing**

- **FR-032**: All NS model movement logic — acceleration, braking, dawdling, cross-edge gap
  computation, intersection admission, output-node conflict resolution, and gridlock counting —
  MUST be covered by domain unit tests runnable via `./gradlew :domain:check` with no UI
  or platform dependencies.
- **FR-033**: Unit tests MUST include a deterministic scenario with a fixed random seed that
  verifies the exact sequence of cell positions for a set of vehicles over at least 20 ticks.
- **FR-034**: Geometric path correctness (arc radii, heading tangency, endpoint continuity for
  turn and roundabout tiles) MUST be verified by unit or integration tests in the rendering
  module.

### Key Entities

- **Moving vehicle state fields**: `VehicleState.Moving` currently carries
  `position: CellPos` and `velocity: Int`. Spec 005 adds three fields:
  `stationaryTicks: Int = 0` (consecutive ticks without advancement),
  `remainingRoute: List<EdgeId>` (non-empty; head is always the current edge, consumed on
  each node crossing), and no other additions. The sealed `VehicleState.Gridlocked` variant
  from spec 004 is removed; its semantics are subsumed by `Moving(velocity = 0, ...)`.
  `vMax`, `dawdlingProbability`, `gridlockVehicleThresholdTicks`, and
  `gridlockCityThresholdPercent` are sourced from the existing `BalanceConfig` fields.
- **VehicleMovementEngine**: Domain component performing the full NS tick. Accepts the current
  `SessionState`, the `TopologyGraph`, and `Random`; returns the next `SessionState`. Stateless
  between calls. Intersection admission in this branch is cell-occupancy only; TODO comments
  mark where `TopologyIntersection` signal-phase and conflict checks will be inserted.
- **LaneGeometry**: A precomputed geometric path object for one directed road-lane or internal
  intersection path edge. Maps a continuous progression value in [0, 1] to a 2D position and
  tangent heading. Tile-type-dependent (straight, turn-inner, turn-outer, roundabout arc,
  intersection straight/right/left). Built once at topology derivation time and cached.
- **BuildingSideDirection**: An enum (`LEFT` | `RIGHT`) precomputed per entrance cell,
  indicating which side of the lane's travel direction the building lies on. Derived by
  comparing the entrance tile's `TilePos` with the building's adjacent tile positions.
  Stored in a `CellPos → BuildingSideDirection` map built during the same rendering-layer
  precomputation pass as `LaneGeometry`. Used exclusively to orient the 90° rotation in
  arrival and departure animations.
- **VehicleRenderState**: The pair (snapshotPrev: SessionState, snapshotCurrent: SessionState)
  together with the real-time t ∈ [0, 1]. The renderer projects each vehicle from both
  snapshots via `TileLocation` and Hermite-interpolates along the relevant `LaneGeometry`.
- **VehicleRenderConfig**: Constant record holding rendering parameters: vehicle rectangle
  aspect ratio (2:1), corner radius, drop shadow offset and opacity, headlight circle radius
  and position offset, default vehicle colour, and scale relative to tile size.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In a deterministic unit test with a fixed seed and a 20-cell straight corridor,
  the sequence of cell positions for every vehicle over 20 ticks matches the exact output
  predicted by hand-computed NS model progression — verifying simulation correctness with
  zero tolerance for deviation.
- **SC-002**: No two vehicles ever occupy the same cell at the same tick, confirmed by an
  invariant assertion executed after every tick across all simulation unit tests.
- **SC-003**: A vehicle blocked at an intersection (downstream cell occupied) remains at its
  current cell with velocity 0 for the duration of the block, and resumes movement within one
  tick of the downstream cell clearing — confirmed by a targeted unit test with a controlled
  block/unblock scenario.
- **SC-004**: The rendering layer sustains ≥ 60 frames per second on the reference desktop
  machine with ≈ 200 active vehicles, with no visible position jumps between frames, matching
  the baseline from spec 001 SC-002.
- **SC-005**: The velocity derivative of each vehicle's visual trajectory is continuous at
  every tick boundary, observable by inspecting apparent speed through a tick transition at
  a high display refresh rate (≥ 120 Hz) with no visible speed jump.
- **SC-006**: Vehicles on turn tiles and roundabout tiles follow visually circular paths;
  no vehicle visually cuts across a corner or drifts outside its lane boundaries.
- **SC-007**: Every vehicle arrival and departure is accompanied by the corresponding fade
  and turn animation; no vehicle appears or disappears instantaneously at any display frame.
- **SC-008**: All required NS model and collision-matrix unit tests pass within
  `./gradlew :domain:check` with no UI or platform dependencies.

## Assumptions

- `TopologyIntersection` already exists in the codebase but its full structure (conflict matrix,
  signal phases, automation tier) is not yet specified or implemented. This branch does not
  query `TopologyIntersection` at runtime. TODO comments in the codebase mark all points where
  `TopologyIntersection.conflicts` and signal-phase checks must be added once the signalisation
  branch is implemented. This spec will be extended at that time.
- Intersection traversal in this branch is governed by NS cell-occupancy only. No vehicle is
  ever held at an intersection due to a signal state or conflict-matrix rule.
- Vehicle routes (`List<EdgeId>` from `DepartureDecision` in spec 004) are pre-computed before
  a vehicle begins Moving. This branch does not compute routes; it only advances vehicles along
  already-known routes. Route computation is spec 003's responsibility.
- Each vehicle stays in the same lane for the entirety of its journey; there is no lane
  changing.
- Each directed road-lane edge carries at most one vehicle per cell. The NS model cell
  occupancy rule enforces this; no additional collision detection is required.
- Cubic Hermite interpolation is the specified interpolation scheme for smooth rendering.
  Velocity values from the NS model serve as the tangent magnitudes at t=0 and t=1. The
  specific scaling between NS velocity (cells per tick) and visual tangent magnitude is
  an implementation constant to be determined so that movement looks natural at the chosen
  vMax and tick rate.
- The LaneGeometry coordinate system is tile-grid units (one unit = one tile width). The
  renderer maps these to screen pixels using the existing city-rendering scale factor from
  spec 002.
- Vehicle colour, precise headlight position within the 2:1 rectangle, and exact corner
  radius are defined in `VehicleRenderConfig` as tunable constants; their initial values are
  chosen by the implementer for visual legibility and can be refined without spec changes.
- Roundabout entry and exit are topology nodes following the same input/output node model as
  X and T intersections; roundabout internal paths are always passable in this branch (no
  conflict matrix), and conflict is resolved entirely by NS cell-occupancy blocking.
- The `SessionState` type exposed to the renderer already contains each vehicle's `CellPos`
  and `velocity` via `VehicleState.Moving`. Spec 005 adds `stationaryTicks` to
  `VehicleState.Moving`; this field is consumed by the domain layer for game-over detection
  and is not used by the renderer.
- The `city rendering state` infrastructure from spec 002 provides the tile-grid coordinate
  system and tile-size constants that the `LaneGeometry` and renderer build on.

## Clarifications

### Session 2026-05-25

- Q: Should spec 005 add an explicit mandatory ordering constraint for the app-layer game loop (DayCycleOrchestrator before VehicleMovementEngine)? → A: Yes — DayCycleOrchestrator.onTick() MUST complete before VehicleMovementEngine.tick() within each game-loop iteration to guarantee FR-013's same-tick departure participation. Added as FR-035.
- Q: How should VehicleMovementEngine determine the stationaryTicks threshold for the gridlock game-over check? → A: Gridlock timeout is specified directly in ticks (not derived from seconds). The existing `BalanceConfig.gridlockVehicleThresholdTicks: Int` (default 300) is the per-vehicle threshold; no new field is needed. FR-014 and all User Story 3 acceptance scenarios updated accordingly.
- Q: How broad is the VehicleState.Gridlocked removal — exhaustive across all domain/ and app/, or scoped to movement-engine paths only? → A: Exhaustive — VehicleState.Gridlocked MUST be removed from all domain/ and app/ files in this branch; all callers migrate to Moving(velocity = 0). FR-001 updated.

### Session 2026-05-24

- Q: Does branch 005 introduce `TopologyIntersection`? Does it implement signal-phase and conflict-matrix checks at intersections? → A: `TopologyIntersection` already exists in the codebase but is not yet fully specified (deferred from spec 003). Branch 005 does NOT implement signal-phase or `TopologyIntersection.conflicts` checks. Vehicles advance through intersections via NS cell-occupancy only. TODO comments must be left at every intersection admission point. `TopologyIntersection` will be fully specified and implemented in the future signalisation branch, which will extend this spec.
- Q: When a vehicle changes edge between two consecutive snapshots (on E1 in snapshot N-1, on E2 in snapshot N), how should the renderer interpolate? → A: Split at the node crossing point. Use E1's `LaneGeometry` for t ∈ [0, t_cross] (vehicle progresses from its snapshot-N-1 position to E1's end) and E2's `LaneGeometry` for t ∈ [t_cross, 1] (vehicle progresses from E2's start to its snapshot-N position). `t_cross` equals the number of remaining cells on E1 from the snapshot-N-1 position divided by the vehicle's tick-N velocity.
- Q: Where does the per-vehicle stationary tick counter live? → A: As a field on the vehicle domain object, included in `SessionState` alongside `CellPos` and velocity.
- Q: On a vehicle's final route edge, is the destination entrance cell treated as a gap terminator so the vehicle brakes naturally, or can it overshoot with surplus discarded? → A: The entrance cell acts as a gap terminator: gap is capped at the distance to the entrance cell on the final route edge, so the vehicle decelerates naturally and arrives at or stops before it without overshooting.
- Q: How does the renderer determine which perpendicular direction (left or right of travel) the building lies on, for entry/exit animations? → A: Derive at topology construction time: compute the perpendicular direction from each entrance cell's road tile toward the adjacent building tiles and store it as a per-entrance-cell attribute, cached alongside the lane geometry precomputation.
