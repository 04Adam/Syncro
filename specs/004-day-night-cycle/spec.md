# Feature Specification: Day-Night Cycle and Tour-Based Gameplay

**Feature Branch**: `004-day-night-cycle`
**Created**: 2026-05-24
**Status**: Draft
**Input**: User description: "Day-Night cycle — tour-based gameplay driven by a 24-hour day/night cycle, vehicle destination selection, vehicle departure scheduling, building types, Gaussian spatial probability map, GameLogger logging, CityGenerator expansion interface, and tour-based night upgrade phase."

## User Scenarios & Testing *(mandatory)*

> **Scope of this branch**: App and domain modules only. Vehicle motion (NS model cell-by-cell
> movement), shortest-path execution, city rendering, and the composeApp module are fully out
> of scope. User Stories 1 and 2 are designed so that vehicle motion work can begin immediately
> after their implementation, without requiring spec 003 to be fully complete.

### User Story 1 — Vehicle Destination Selection (Priority: P1)

When a vehicle is about to depart from a building, the system selects a destination building
using a two-factor probability model. The first factor is a per-building-type weight configured
for the current day phase (e.g., during morning rush, offices attract the most traffic; during
evening rush, residential buildings dominate). The second factor is a Gaussian spatial
probability map centered on the city center, making centrally located buildings more likely
destinations. Every selection — successful or not — is recorded through GameLogger.

**Why this priority**: Destination selection is the foundational piece that drives realistic
vehicle behaviour and is a direct dependency of the `VehicleDepartureScheduler` (P2). It must
exist and be testable before scheduling can be built or validated.

**Independent Test**: Construct a city with buildings of all five types distributed at various
distances from the center. Run 1000 destination selections during MORNING_RUSH with a seeded
random generator. Verify: (a) Office buildings receive the plurality of selections among all
building types; (b) a centrally located Office receives at least twice as many selections as an
equivalent Office at the city edge; (c) each selection produces exactly one GameLogger event;
(d) no vehicle is assigned the building it is currently in as its destination.

**Acceptance Scenarios**:

1. **Given** the current day phase is MORNING_RUSH and a vehicle departs a Residential building,
   **When** the destination is selected, **Then** Office buildings collectively have the highest
   total selection probability among all building types, as driven by BalanceConfig type weights.
2. **Given** two Office buildings of equal type, one near the city center and one at the city
   edge, **When** 1000 destinations are selected during MORNING_RUSH with a fixed seed,
   **Then** the central Office receives at least 2× more selections than the peripheral Office.
3. **Given** a vehicle departing a building, **When** its destination is selected,
   **Then** a `DestinationSelected` event is logged via GameLogger containing the vehicle id,
   origin building id, destination building id, and current day phase.
4. **Given** the current day phase is EVENING_RUSH and a vehicle departs, **When** the
   destination is selected, **Then** Residential buildings collectively have the highest
   total selection probability among all building types.
5. **Given** the city has no valid destination buildings other than the vehicle's current one,
   **When** destination selection is attempted, **Then** the selector returns null and logs a
   `DestinationSelectionFailed` event via GameLogger.

---

### User Story 2 — Vehicle Departure Scheduling (Priority: P2)

On each simulation tick, the `VehicleDepartureScheduler` evaluates all buildings with at least
one parked vehicle and probabilistically decides whether to emit a vehicle from each building.
The decision probability comes entirely from the current day phase's `DepartureParameters` in
BalanceConfig — no runtime-computed factors. For each building selected for emission, the
scheduler picks an unoccupied exit cell, selects a destination building, computes the shortest
route, and produces a `DepartureDecision`. Each scheduling step — whether it produces a plan
or aborts — is logged via GameLogger. The simulation layer consumes `DepartureDecision` objects
on the following tick to physically place vehicles on the topology graph.

**Why this priority**: `VehicleDepartureScheduler` is the direct consumer of `VehicleDestinationSelector` (P1) and the producer of the departure plans that vehicle motion work will use. Having both selection and scheduling fully specified before any motion work begins locks the complete dispatch contract.

**Independent Test**: Construct a city with buildings of mixed types, all holding multiple
parked vehicles. Invoke the scheduler over 100 ticks during MORNING_RUSH with a fixed seed and
a topology graph where all exit cells are unoccupied. Verify: (a) the fraction of buildings
emitting per tick matches the configured `departureProbabilityPerBuilding` (within statistical
tolerance for the given seed); (b) every produced `DepartureDecision` contains a non-null exit
CellPos, destinationBuildingId, and non-empty route; (c) each decision produces exactly one
`DeparturePlanned` log event; (d) when all exit cells of a building are occupied, a
`DepartureAborted` event is logged for that building.

**Acceptance Scenarios**:

1. **Given** a building with at least one parked vehicle and the current DayPhase's
   `departureProbabilityPerBuilding` > 0.0, **When** the scheduler's Bernoulli trial fires
   (controlled seed), **Then** it produces exactly one `DepartureDecision` with a valid exit
   CellPos, destination building id, and computed route.
2. **Given** all exit CellPos values for a building are currently occupied in the topology
   graph, **When** the scheduler evaluates that building, **Then** no `DepartureDecision` is
   produced and a `DepartureAborted` event is logged with reason `NO_EXIT_CELL`.
3. **Given** `VehicleDestinationSelector` returns null for a building's departure, **When**
   the scheduler encounters this, **Then** no `DepartureDecision` is produced and a
   `DepartureAborted` event is logged with reason `NO_DESTINATION`.
4. **Given** `TopologyGraph.shortestPath` returns null for the selected exit CellPos and
   destination, **When** the scheduler processes this, **Then** no `DepartureDecision` is
   produced and a `DepartureAborted` event is logged with reason `NO_ROUTE`.
5. **Given** the current DayPhase is LATE_EVENING (`departureProbabilityPerBuilding` = 0.0),
   **When** the scheduler ticks, **Then** no building produces a `DepartureDecision` regardless
   of how many vehicles are parked.
6. **Given** a building has no vehicles in `parkedVehiclesByBuilding`, **When** the scheduler evaluates it,
   **Then** it is skipped entirely — no Bernoulli trial is performed and no event is logged.

---

### User Story 3 — Day Phase Cycle Orchestration (Priority: P3)

The game advances through a named sequence of day phases over a 24-hour in-game day. Each
phase carries its own vehicle departure probability and destination type weights. During the
three rush phases (MORNING_RUSH, MIDDAY_RUSH, EVENING_RUSH), the city is visibly busier —
vehicles depart buildings at a much higher rate. During off-peak phases (EARLY_MORNING, MIDDAY,
AFTERNOON), departures are sparse. During LATE_EVENING, no vehicle departs any building.

**Why this priority**: Once destination selection (P1) and scheduling (P2) are working, this
story gives them temporal context. A working `DayCycleOrchestrator` with correct phase
transitions and departure probabilities is the scaffolding needed for full vehicle simulation.

**Independent Test**: Advance a simulated full in-game day through `DayCycleOrchestrator`.
For each day phase, query the effective `departureProbabilityPerBuilding` and verify it is
≥ 3× higher during any rush phase than during MIDDAY. Verify that LATE_EVENING yields 0.0.
Verify that each phase boundary fires the correct phase transition event.

**Acceptance Scenarios**:

1. **Given** the in-game clock advances from 6:00 to 0:00, **When** each day phase boundary
   is reached, **Then** the current `DayPhase` transitions in the correct sequence:
   EARLY_MORNING → MORNING_RUSH → MIDDAY → MIDDAY_RUSH → AFTERNOON → EVENING_RUSH →
   LATE_EVENING.
2. **Given** the current phase is MORNING_RUSH, **When** `departureProbabilityPerBuilding` is
   queried, **Then** it is at least 3× the value for MIDDAY, as configured in BalanceConfig.
3. **Given** in-game time reaches 21:00, **When** the phase transitions to LATE_EVENING,
   **Then** `departureProbabilityPerBuilding` becomes exactly 0.0 and no vehicle departs
   any building for the remainder of LATE_EVENING.
4. **Given** in-game time reaches 0:00 (end of LATE_EVENING), **When** the phase transition
   fires, **Then** the orchestrator transitions to `NightGeneration` and no further simulation
   ticks are issued.

---

### User Story 4 — Evening Phase Destination Bias — Natural Homecoming (Priority: P4)

The game's evening phases guide vehicles naturally toward home through probability weights, not
enforcement. During EVENING_RUSH, Residential and MultiLevelGarage buildings receive
significantly higher type weights in the destination selector, so most vehicles naturally head
toward home-like destinations as the day closes. When LATE_EVENING begins (21:00), no vehicle
departs any building — `departureProbabilityPerBuilding` is 0.0 with no exception. Vehicles
already parked anywhere remain there for the night. Vehicles still moving at 21:00 complete
their current journey and park at whatever building they were heading to. No vehicle is
penalised for its building type at night.

**Why this priority**: Validates that the probability weight model produces realistic daily
patterns without any forced mechanics. Confirms that the distinction between "rush hour weights"
and "evening weights" in BalanceConfig is meaningful and testable.

**Independent Test**: Run a controlled simulation through a full in-game day with a fixed seed
and 50 vehicles. Verify: (a) no vehicle departs any building once LATE_EVENING begins; (b)
vehicles moving at 21:00 complete their current journey and park — no new destination is
assigned; (c) EVENING_RUSH selections show Residential and MultiLevelGarage collectively
receiving more than 50% of selections.

**Acceptance Scenarios**:

1. **Given** LATE_EVENING is active, **When** any departure trigger fires for a parked vehicle,
   **Then** no vehicle departs — `departureProbabilityPerBuilding` = 0.0 blocks all departures
   uniformly, with no homecoming exception.
2. **Given** LATE_EVENING begins and a vehicle is mid-journey toward any building, **When** it
   completes that journey, **Then** it parks at that building for the night. No new destination
   is assigned regardless of the building type.
3. **Given** EVENING_RUSH is active and 1000 destination selections are made with a fixed seed,
   **When** the distribution is observed, **Then** Residential and MultiLevelGarage buildings
   collectively receive more than 50% of all selections, confirming the evening bias in
   BalanceConfig.
4. **Given** NightGeneration begins (0:00), **When** any vehicle is still in transit,
   **Then** it is forcibly set to Parked at its already-assigned destination building. No
   penalty is applied.

---

### User Story 5 — CityGenerator Expansion Interface (Priority: P5)

When night begins, the city generator produces an expansion — new road tiles, intersections,
and buildings appended to the city boundary. The expansion is stored but remains concealed until
the morning transition. At morning, the expansion is revealed: new tiles join the city, the
topology graph is rebuilt, and the player sees the city grow. The `CityGenerator` interface is
extended minimally so that a real procedural generator can be slotted in without any rewrite of
the orchestration layer.

**Why this priority**: Getting the CityGenerator expansion interface right now prevents a future
rewrite when a real procedural generator is introduced. The interface contract is small; the
risk of deferred design is high.

**Independent Test**: Implement `NoOpCityExpansionGenerator` (returns empty expansion) and a
`StubCityExpansionGenerator` (returns a fixed set of new tiles and buildings). Call
`generateExpansion` on a known city and verify the CityExpansion contains valid new tile entries
adjacent to the boundary. Call `revealExpansion` and verify the new tiles appear in the city's
tile grid, that topology is rebuilt, and that the original city object is unchanged.

**Acceptance Scenarios**:

1. **Given** a CityGenerator and a current city, **When** `generateExpansion` is called,
   **Then** it returns a `CityExpansion` containing new tile entries and new buildings; the
   current city is unchanged.
2. **Given** a CityExpansion that has not yet been revealed, **When** the city's tile grid or
   building registry is queried, **Then** the new tiles and buildings do not appear.
3. **Given** the morning transition begins, **When** `revealExpansion` is called, **Then** the
   new tiles and buildings become part of the city, the TopologyGraph is rebuilt, and the
   returned `City` is a new immutable instance incorporating the expansion.
4. **Given** a `NoOpCityExpansionGenerator` is in use, **When** `generateExpansion` is called,
   **Then** it returns an empty CityExpansion and the subsequent `revealExpansion` call produces
   no change to the city tile grid or building registry.

---

### User Story 6 — Tour-Based Night Upgrade Phase and Morning Transition (Priority: P6)

After city generation completes, the game enters the NIGHT_UPGRADE phase. The simulation stops
entirely — no ticks, no vehicle state changes, no events. The player installs upgrades at their
own pace. When the player presses "End Night," the morning transition runs: the CityExpansion is
revealed, the topology is rebuilt, new vehicles are created and distributed across CarDealership
buildings with assigned Residential homes, and the simulation resumes at EARLY_MORNING.

**Why this priority**: This is the tour-based moment that closes each day and structures the
entire game rhythm. Everything else builds toward and away from this transition.

**Independent Test**: Trigger NIGHT_UPGRADE and call the simulation tick method repeatedly —
verify no state changes occur. Fire end-night and verify: (a) CityExpansion is revealed and
topology rebuilt; (b) new vehicles are created and distributed across CarDealership buildings
per the growth formula; (c) each new vehicle has a Residential home assigned; (d) the
first subsequent tick processes as EARLY_MORNING normally.

**Acceptance Scenarios**:

1. **Given** the `GameTourPhase` is NIGHT_UPGRADE, **When** the simulation tick method is
   called, **Then** it is a no-op — no vehicle moves, no events fire, no state changes.
2. **Given** NIGHT_UPGRADE is active and the player triggers end-night, **When** the transition
   completes, **Then** the CityExpansion from NightGeneration is applied and new tiles are
   visible in the city.
3. **Given** end-night fires on day N, **When** morning vehicle creation runs, **Then** the
   number of new vehicles equals `round(f(N) × rng)` where `f(N) = vehicleCountBase +
   vehicleCountGrowthPerDay × N` (from BalanceConfig), distributed evenly across CarDealership
   buildings, each with a Residential home assigned (multiple vehicles may share the same
   Residential).
4. **Given** the morning transition completes, **When** the simulation resumes, **Then** the
   current `GameTourPhase` is `DaySimulation(EARLY_MORNING)` and simulation ticks are active.
5. **Given** day N vehicles exist, **When** day N+1 spawning runs, **Then** the total vehicle
   count reflects cumulative polynomial growth from BalanceConfig over all prior days.

---

### Edge Cases

- What happens when `VehicleDestinationSelector` finds no valid candidate buildings (i.e., the
  city contains no buildings other than the origin)? (The selector returns null with reason
  `NO_VALID_CANDIDATES`; a `DestinationSelectionFailed` event is logged; the vehicle remains
  parked and `VehicleDepartureScheduler` logs `DepartureAborted` with reason `NO_DESTINATION`.
  Note: low-probability building types such as `CarDealership` are never hard-excluded —
  their selection likelihood is controlled purely through BalanceConfig type weights.)
- What happens when all exit CellPos values for a building are occupied when the scheduler
  runs? (The departure is aborted; `DepartureAborted` is logged with reason `NO_EXIT_CELL`.
  The building is re-evaluated on the next tick with a fresh Bernoulli trial.)
- What happens when `shortestPath` returns null for a valid exit cell and destination?
  (The departure is aborted; `DepartureAborted` is logged with reason `NO_ROUTE`. The building
  is re-evaluated on the next tick independently.)
- What happens when the Gaussian spatial map sigma grows very large relative to the city,
  making all tiles near-equal weight? (The type weight factor still differentiates destinations;
  spatial weight degrades gracefully toward a uniform distribution rather than producing an
  error.)
- What happens when a vehicle is mid-journey when LATE_EVENING begins? (It continues to its
  current destination and parks there. No new destination is assigned on arrival; the vehicle
  remains at that building for the night, regardless of building type.)
- What happens to a vehicle still in transit when NightGeneration begins (0:00)? (It is
  forcibly set to Parked at its already-assigned destination building with no penalty. This
  ensures all vehicles have a definite resting state before night generation runs.)
- What happens when `generateExpansion` returns an empty expansion? (The morning transition
  proceeds normally with no new city tiles. This is a valid result; no error is raised.)
- What happens when the growth formula yields zero new vehicles for a given day? (No vehicles
  are created; a GameLogger warning is emitted; the morning transition proceeds normally.)
- What happens when two DayPhase boundaries are crossed within the same simulation tick?
  (The orchestrator applies all transitions sequentially within that tick, firing each phase's
  effects in order before advancing to the next.)
- What happens if no Residential buildings exist in the city at morning creation time? (Vehicle
  creation is capped at zero; a warning is logged via GameLogger. Multiple vehicles may be
  assigned the same Residential when at least one exists — there is no per-building cap.)
- What happens if no CarDealership buildings exist in the city when morning creation runs?
  (Zero vehicles are created; a warning is logged via GameLogger; the morning transition
  proceeds normally.)

## Requirements *(mandatory)*

### Functional Requirements

**Building Types**

- **FR-001**: The domain model MUST define five building subtypes as a sealed class or enum:
  `Residential`, `Office`, `ShoppingMall`, `MultiLevelGarage`, and `CarDealership`. The
  `Building` entity from spec 001 MUST carry an immutable `buildingType: BuildingType` field
  set at city generation time.
- **FR-002**: `BuildingType` MUST be set by `CityGenerator` implementations when producing
  buildings. The type MUST NOT change after the building is constructed.

**Day Phase Model**

- **FR-003**: The `DayPhase` enum MUST be extended to include the following phases and time
  boundaries in order: `EARLY_MORNING` (6:00–7:00), `MORNING_RUSH` (7:00–9:00),
  `MIDDAY` (9:00–14:00), `MIDDAY_RUSH` (14:00–16:00), `AFTERNOON` (16:00–17:00),
  `EVENING_RUSH` (17:00–21:00), `LATE_EVENING` (21:00–0:00). Existing spec 001 phase values
  (`MORNING_RUSH`, `MIDDAY`, `MIDDAY_RUSH`) are retained; `EVENING_RUSH` is extended to end
  at 21:00 (was 20:00 in spec 001); `AFTERNOON` replaces the 16:00–17:00 portion of the
  prior `MIDDAY` range; the spec 001 `NIGHT` value is retained for backward compatibility
  but is no longer the primary driver of nightly behaviour.
- **FR-004**: A `GameTourPhase` sealed class MUST represent the top-level game cycle state
  with three variants: `DaySimulation(dayPhase: DayPhase)`, `NightGeneration`, and
  `NightUpgrade`. During `DaySimulation`, the GameClock advances normally and simulation
  ticks are active. During `NightGeneration` and `NightUpgrade`, the in-game clock is
  frozen and no simulation ticks are issued.
- **FR-005**: Each `DayPhase` MUST have an associated `departureProbabilityPerBuilding: Float`
  defined in `BalanceConfig` (as part of a per-`DayPhase` `DepartureParameters` record).
  This value represents the probability, per simulation tick and per building with at least
  one parked vehicle, that the `VehicleDepartureScheduler` attempts to emit a vehicle from
  that building. Rush phase values (`MORNING_RUSH`, `MIDDAY_RUSH`, `EVENING_RUSH`) MUST be
  at least 3× higher than non-rush day phase values (`EARLY_MORNING`, `MIDDAY`, `AFTERNOON`),
  matching the constraint from spec 001 FR-025.
- **FR-006**: `LATE_EVENING` MUST have `departureProbabilityPerBuilding` of exactly 0.0. No
  vehicle departs any building during LATE_EVENING for any reason — there is no homecoming
  exception. Vehicles parked at any building type remain there for the night.

**Destination Selection**

- **FR-007**: The domain layer MUST provide a `VehicleDestinationSelector` that, given a
  vehicle's origin `BuildingId`, the current `DayPhase`, the city's building registry, and
  the `GaussianSpatialMap`, returns a destination `BuildingId`. The selected building MUST
  differ from the origin. Every other building in the registry is a candidate regardless of
  its type or current parked count — type selectivity (e.g., making `CarDealership` an
  unlikely destination) is achieved entirely through per-`DayPhase` `BuildingType` weights
  in `BalanceConfig`, not through hard exclusion rules.
- **FR-008**: The selection probability for each candidate building MUST be the product of
  two independent factors: (a) a **type weight** — a per-`BuildingType` Float configured in
  `BalanceConfig` for the current `DayPhase`; and (b) a **spatial weight** — the Gaussian
  probability value at the building's tile position from `GaussianSpatialMap`. This matches
  spec 001 FR-007.
- **FR-009**: The `EVENING_RUSH` type weights in `BalanceConfig` MUST make `Residential` and
  `MultiLevelGarage` buildings collectively the most likely destination types — their combined
  weight MUST exceed that of `Office`, `ShoppingMall`, and `CarDealership` combined. This is
  the primary mechanism by which the simulation achieves realistic homeward traffic during the
  evening, without any forced homecoming logic.
- **FR-010**: If no valid candidate building exists (the city contains no buildings other than
  the origin), `VehicleDestinationSelector` MUST return null and MUST emit a
  `DestinationSelectionFailed(reason=NO_VALID_CANDIDATES)` event via `GameLogger`.
- **FR-011**: `VehicleDestinationSelector` MUST accept injected `GameLogger` and `Random`
  instances so all probabilistic choices are deterministic and reproducible given the same
  seed, matching the determinism contract of `GameClock` and `Random` injection from spec 001.

**Vehicle Departure Scheduling**

- **FR-012**: The domain layer MUST provide a `VehicleDepartureScheduler` that is invoked
  once per simulation tick. It MUST evaluate every building in the city that has at least one
  parked vehicle (`parkedCount > 0`, per spec 001 FR-050) and, for each, independently decide
  whether to emit a vehicle on this tick. At most one `DepartureDecision` is produced per
  building per tick — the decision is per-building, not per parked vehicle.
- **FR-013**: The emission decision for each eligible building MUST be a single Bernoulli trial
  with success probability equal to `DepartureParameters.departureProbabilityPerBuilding` for
  the current `DayPhase`, sourced from `BalanceConfig`. One trial per building per tick —
  regardless of how many vehicles are parked there. The scheduler MUST use an injected
  `Random` instance to ensure reproducibility. Buildings with zero parked vehicles MUST be
  skipped entirely — no trial is performed and no event is logged for them.
- **FR-014**: When a building's Bernoulli trial succeeds, the scheduler MUST attempt a
  three-step departure plan in order:
  1. **Exit cell selection**: select a `CellPos` from the building's exit cells (TopologyGraph
     exit map for that `BuildingId`) that is currently unoccupied in the topology graph state.
     If no unoccupied exit cell exists, abort and log `DepartureAborted(reason=NO_EXIT_CELL)`.
  2. **Destination selection**: invoke `VehicleDestinationSelector` to obtain a destination
     `BuildingId`. If the selector returns null, abort and log
     `DepartureAborted(reason=NO_DESTINATION)`.
  3. **Route computation**: invoke `TopologyGraph.shortestPath(exitCellPos, destinationEntranceCells)`
     to obtain the route. If null is returned (no path), abort and log
     `DepartureAborted(reason=NO_ROUTE)`.
  If all three steps succeed, the scheduler MUST produce a `DepartureDecision` and log a
  `DeparturePlanned` event.
- **FR-015**: `DepartureDecision` MUST be an immutable domain data class carrying:
  `vehicleId: VehicleId`, `sourceBuildingId: BuildingId`, `exitCellPos: CellPos`,
  `destinationBuildingId: BuildingId`, `route: List<EdgeId>`. It is a pure value with no side
  effects. The simulation layer MUST consume all pending `DepartureDecision` objects at the
  start of the following tick, before the scheduler is invoked. Consuming a `DepartureDecision`
  transitions the vehicle from `Parked` to `Moving` with its position set to `exitCellPos` and
  its initial velocity set to 1 (the NS-model starting condition). Once the vehicle is `Moving`,
  it no longer appears in the building's parked count; the scheduler on that same tick will not
  re-select it. The vehicle to emit MUST be selected at random (using the injected `Random`)
  from the building's parked vehicles.
- **FR-016**: `VehicleDepartureScheduler` MUST accept the following as injected dependencies:
  `TopologyGraph`, `VehicleDestinationSelector`, `GameLogger`, and `Random`. All simulation
  state it consults (building parked counts, exit cell occupancy) MUST be passed to it as
  arguments per invocation; the scheduler MUST hold no mutable state of its own.
- **FR-017**: `BalanceConfig` MUST define `DepartureParameters` for every `DayPhase`. A
  `DepartureParameters` record MUST contain at minimum `departureProbabilityPerBuilding:
  Float`. The full map MUST be defined as `Map<DayPhase, DepartureParameters>` in
  `BalanceConfig`.

**Gaussian Spatial Map**

- **FR-018**: The domain layer MUST provide a `GaussianSpatialMap` that assigns a Float
  probability weight to each tile position in the city. The weight at each tile MUST be
  a 2D Gaussian function value centered on the city center tile, with sigma equal to
  `BalanceConfig.gaussianBaseSigma × (cityRadius / BalanceConfig.gaussianReferenceRadius)`.
  `cityRadius` is defined as `max(cityWidth, cityHeight) / 2` where `cityWidth` and
  `cityHeight` are the tile counts of the city's bounding rectangle. This guarantees sigma
  always covers the farthest edge along the longer axis and is derivable directly from the
  city's bounding box. This implements spec 001 FR-052.
- **FR-019**: `GaussianSpatialMap` MUST be precomputed at city construction time, treated
  as immutable thereafter, and rebuilt whenever `City.revealExpansion` produces a new `City`
  (because the city boundary and center may change).
- **FR-020**: All Gaussian parameters — center tile coordinates, base sigma, reference radius,
  and scaling factor — MUST be defined in `BalanceConfig`. Per-`DayPhase` `BuildingType`
  weight maps MUST also be centralised in `BalanceConfig` as `Map<DayPhase, Map<BuildingType,
  Float>>`, matching spec 001 FR-053. Weight entries for `LATE_EVENING` MUST be defined in
  `BalanceConfig` for completeness, even though the 0.0 `departureProbabilityPerBuilding`
  means they are never used by the selector at runtime.

**GameLogger**

- **FR-021**: The domain layer MUST define a `GameLogger` interface with a `log(event:
  GameLogEvent)` method. `GameLogEvent` MUST be a sealed class with at minimum these subtypes:
  - `DestinationSelected(vehicleId, originBuildingId, destinationBuildingId, dayPhase)`
  - `DestinationSelectionFailed(vehicleId, originBuildingId, dayPhase, reason: SelectionFailureReason)`
  - `DeparturePlanned(vehicleId, sourceBuildingId, exitCellPos, destinationBuildingId, dayPhase)`
  - `DepartureAborted(buildingId, reason: DepartureAbortReason, dayPhase)`
  Additional subtypes may be added by future branches without modifying existing code.
  `DepartureAbortReason` MUST be a sealed class or enum with values: `NO_EXIT_CELL`,
  `NO_DESTINATION`, `NO_ROUTE`. `SelectionFailureReason` MUST be a sealed class or enum with
  at minimum the value `NO_VALID_CANDIDATES` (all candidate buildings absent or ineligible).
  Future branches may extend it without modifying existing event subtypes.
- **FR-022**: `VehicleDestinationSelector` MUST call `log(DestinationSelected(...))` for
  every successful selection and `log(DestinationSelectionFailed(...))` whenever it returns
  null. `VehicleDepartureScheduler` MUST call `log(DeparturePlanned(...))` for every
  successfully produced `DepartureDecision` and `log(DepartureAborted(...))` whenever any
  of the three departure steps fails.
- **FR-023**: A `NoOpGameLogger` implementation MUST be provided in the domain layer for use
  in tests and stub environments where log output is not needed.

**Day Cycle Orchestration**

- **FR-024**: The app layer MUST provide a `DayCycleOrchestrator` that manages the current
  `GameTourPhase` and advances it through its lifecycle:
  `DaySimulation(EARLY_MORNING)` → `DaySimulation(MORNING_RUSH)` → ... →
  `DaySimulation(LATE_EVENING)` → `NightGeneration` → `NightUpgrade` →
  (on end-night) → `DaySimulation(EARLY_MORNING)`.
  On first game start (Day 1), the orchestrator begins directly at
  `DaySimulation(EARLY_MORNING)` without running any prior night phase (see FR-033).
- **FR-025**: The `DayCycleOrchestrator` MUST call `CityGenerator.generateExpansion()` exactly
  once per cycle, during the `NightGeneration` phase, before transitioning to `NightUpgrade`.
- **FR-026**: During `NightGeneration` and `NightUpgrade`, the `DayCycleOrchestrator` MUST
  NOT issue any simulation ticks. The simulation is completely paused.
- **FR-027**: The `DayCycleOrchestrator` MUST expose an `endNight()` method. Calling it during
  `NightUpgrade` triggers the morning transition. Calling it from any other phase MUST be a
  no-op.
- **FR-028**: At `NightGeneration` onset (0:00), the `DayCycleOrchestrator` MUST set any
  vehicle still in transit to `Parked` at its already-assigned destination building before
  freezing the simulation. No penalty is applied.

**CityGenerator Interface Extension**

- **FR-029**: The `CityGenerator` interface MUST be extended with a `generateExpansion(current:
  City): CityExpansion` method. The existing `generate(): City` method MUST remain unchanged.
  Implementations that do not support expansion MAY return an empty `CityExpansion`.
- **FR-030**: `CityExpansion` MUST be a domain data class containing: a map of new
  `TilePos → TileType` entries (intended to be adjacent to the current city boundary), a list
  of new `Building` objects, and an expansion identifier. It MUST NOT contain a
  `TopologyGraph`; topology derivation is always the `City`'s responsibility (spec 003 FR-001).
- **FR-031**: `City` MUST expose a `revealExpansion(expansion: CityExpansion): City` method
  that merges the expansion's tiles and buildings into the city and triggers a full
  `TopologyGraph` rebuild. The original `City` MUST remain immutable; `revealExpansion` MUST
  return a new `City` instance.
- **FR-032**: A `NoOpCityExpansionGenerator` MUST be provided in the domain layer, always
  returning an empty `CityExpansion`, for testing and environments without a real procedural
  generator.

**Morning Vehicle Creation**

- **FR-033**: On first game start, the app layer MUST initialize Day 1 by directly entering
  `DaySimulation(EARLY_MORNING)` with `vehicleCountBase` vehicles pre-created, using the same
  CarDealership even-distribution and Residential home-assignment logic as the recurring
  morning transition (FR-034). No `NightGeneration` or `NightUpgrade` phase runs before
  Day 1 begins.
- **FR-034**: When `endNight()` triggers the morning transition (and on Day 1 initialization),
  the app layer MUST create new vehicles. Each new vehicle starts with `Parked` status and is
  placed in a `CarDealership` building. It MUST be assigned a `Residential` building as its
  home. Multiple vehicles may share the same `Residential` home; there is no uniqueness
  constraint on home assignment. The count for day N MUST follow `round(f(N) × rng)` where
  `f(N) = vehicleCountBase + vehicleCountGrowthPerDay × N` and `rng` is within
  `±vehicleCountRngVariance` of 1.0, as defined in spec 001 FR-028a. New vehicles MUST be
  distributed evenly across all `CarDealership` buildings (floor/ceil proportional split).
  If no `CarDealership` buildings exist, zero vehicles are created and a warning is logged.
- **FR-035**: If no `Residential` buildings exist in the city at morning creation time, vehicle
  creation is capped at zero and a warning is logged via `GameLogger`. If at least one
  `Residential` exists, home assignment proceeds without a vehicle-count cap — multiple
  vehicles may be assigned the same `Residential`.

**Testing**

- **FR-036**: All destination selection logic (FR-007–FR-011), departure scheduling logic
  (FR-012–FR-017), the Gaussian spatial map (FR-018–FR-020), vehicle transit resolution at
  NightGeneration onset (FR-028), and morning vehicle creation (FR-033–FR-035) MUST be covered
  by automated unit tests in the `domain` and `app` modules, runnable via
  `./gradlew :domain:check` and `./gradlew :app:check` with no UI, platform, or composeApp
  dependencies.
- **FR-037**: Unit tests for `VehicleDestinationSelector` MUST include statistical distribution
  tests that verify the relative frequency of building type selections and spatial distance
  effects using a seeded random generator and a controlled city fixture with known building
  positions.
- **FR-038**: Unit tests for `VehicleDepartureScheduler` MUST verify: (a) the emission rate
  across many ticks matches `departureProbabilityPerBuilding` within statistical tolerance for
  a fixed seed; (b) each abort reason (`NO_EXIT_CELL`, `NO_DESTINATION`, `NO_ROUTE`) is
  triggered and logged correctly when the corresponding condition is induced; (c) buildings
  with zero parked vehicles are never evaluated.

### Key Entities

- **BuildingType**: Sealed class or enum with five values: `Residential`, `Office`,
  `ShoppingMall`, `MultiLevelGarage`, `CarDealership`. Added as an immutable typed field to
  the `Building` entity from spec 001.
- **GameTourPhase**: Sealed class representing the top-level game cycle state:
  `DaySimulation(dayPhase: DayPhase)` | `NightGeneration` | `NightUpgrade`. The orchestrator
  exposes this as an observable state for the app layer to react to.
- **VehicleDestinationSelector**: A pure domain component that selects a destination building
  for a departing vehicle, given its origin, the current day phase, the building registry,
  `GaussianSpatialMap`, a `Random` instance, and a `GameLogger`. Returns `BuildingId?`.
- **VehicleDepartureScheduler**: A stateless domain component invoked once per simulation
  tick. Takes the current `DayPhase`, all buildings, the parked-vehicles-by-building map, the
  `TopologyGraph` (for exit cells and shortest path), a `VehicleDestinationSelector`,
  `Random`, and `GameLogger` as inputs. Produces zero or more `DepartureDecision` objects
  (one per building that passes its Bernoulli trial and completes all three planning steps).
  Holds no mutable state.
- **DepartureDecision**: Immutable domain data class carrying `vehicleId`, `sourceBuildingId`,
  `exitCellPos`, `destinationBuildingId`, and `route: List<EdgeId>`. Represents a fully
  planned departure ready for the simulation layer to execute at the start of the following
  tick. Execution transitions the vehicle from `Parked` to `Moving` at `exitCellPos` with
  initial velocity 1 (NS-model starting condition), removing it from the building's parked
  count before the scheduler is invoked on that tick.
- **DepartureParameters**: Per-`DayPhase` BalanceConfig record containing at minimum
  `departureProbabilityPerBuilding: Float`. Stored as `Map<DayPhase, DepartureParameters>` in
  `BalanceConfig`.
- **GaussianSpatialMap**: Precomputed per-tile probability weight map derived from city
  dimensions and BalanceConfig Gaussian parameters. Immutable after construction; rebuilt when
  `revealExpansion` produces a new `City`. `cityRadius = max(cityWidth, cityHeight) / 2`.
- **DayCycleOrchestrator**: App-layer service that owns the current `GameTourPhase`, advances
  `DayPhase` in step with the `GameClock`, triggers city expansion during `NightGeneration`,
  resolves in-transit vehicles at NightGeneration onset, and exposes `endNight()`.
- **GameLogger**: Domain interface for structured event logging. Accepts `GameLogEvent`
  subtypes. `NoOpGameLogger` provided for tests.
- **GameLogEvent**: Sealed class for all loggable game events. This branch defines:
  `DestinationSelected`, `DestinationSelectionFailed`, `DeparturePlanned`,
  `DepartureAborted(reason: DepartureAbortReason)`. Future branches may add subtypes.
- **DepartureAbortReason**: Sealed class or enum with values: `NO_EXIT_CELL`, `NO_DESTINATION`,
  `NO_ROUTE`. Carried by `DepartureAborted` log events.
- **SelectionFailureReason**: Sealed class or enum carried by `DestinationSelectionFailed` log
  events. Initial value: `NO_VALID_CANDIDATES` (no candidate building exists other than the
  origin). Extensible by future branches.
- **CityExpansion**: Domain data class holding new tiles and buildings produced by
  `CityGenerator.generateExpansion()`. Concealed until `City.revealExpansion()` is called.
  Does not carry a `TopologyGraph`.
- **BalanceConfig additions**: `Map<DayPhase, DepartureParameters>` (departure probabilities
  per phase, with rush phases ≥ 3× non-rush, LATE_EVENING = 0.0);
  `Map<DayPhase, Map<BuildingType, Float>>` (destination type weights, with EVENING_RUSH
  strongly favouring `Residential` and `MultiLevelGarage`); Gaussian parameters
  (`gaussianBaseSigma`, `gaussianReferenceRadius`, center tile offset) — several already
  defined in spec 001 FR-053.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Given 1000 destination selections during MORNING_RUSH on a controlled city
  fixture with a fixed seed, Office buildings receive the plurality of selections among all
  building types, and the result is identical across runs with the same seed — confirming
  correct type weighting and deterministic behaviour.
- **SC-002**: During MORNING_RUSH, `departureProbabilityPerBuilding` is at least 3× the value
  during MIDDAY, measurable by comparing emission counts per tick in a controlled simulation
  run against the same city and vehicle set.
- **SC-003**: During EVENING_RUSH, Residential and MultiLevelGarage buildings collectively
  account for more than 50% of observed destination selections over 1000 runs with a fixed
  seed — confirming the evening homeward bias encoded in BalanceConfig type weights.
- **SC-004**: Every destination selection and every departure scheduling attempt (whether
  successful or aborted) produces exactly one corresponding GameLogger event, confirmed by a
  test run with a capturing logger showing zero silent selections or departures.
- **SC-005**: In a controlled test, inducing each abort condition (occupied exit cells, no
  destination, no route) individually confirms the corresponding `DepartureAbortReason` is
  logged — verifying the three-step abort chain is fully covered.
- **SC-006**: After an `endNight()` transition on day N, the new vehicle count matches
  `round(f(N) × rng)` within the rounding tolerance defined in BalanceConfig, and vehicles
  are distributed evenly across CarDealership buildings — verifiable in an app-layer unit test
  with a fixed day number and seeded random.
- **SC-007**: `CityGenerator.generateExpansion()` is called exactly once per day cycle
  (during NightGeneration) and never during DaySimulation — verifiable by a spy or test
  double in app-layer tests.
- **SC-008**: All required unit tests in the `domain` and `app` modules pass within the
  `:domain:check` and `:app:check` Gradle tasks with no UI or platform dependencies.

## Assumptions

- The `Building` entity from spec 001 gains a `buildingType: BuildingType` field in this
  branch if it does not already carry one.
- `VehicleDepartureScheduler` requires `TopologyGraph` (spec 003) to look up building exit
  cells and compute shortest paths. The scheduler's interface and behaviour are fully specified
  here, but a complete implementation depends on spec 003 being sufficiently implemented to
  provide `TopologyGraph.exitMap` and `shortestPath`. The interface can be tested in isolation
  with a stub TopologyGraph.
- Spec 003 does not need to be fully implemented before User Stories 1 and 2 can be partially
  built and tested using a stub TopologyGraph. Destination selection (P1) requires no topology
  at all; departure scheduling (P2) requires only the exit-cell map and shortest-path method.
- `VehicleDestinationSelector` returns a `BuildingId`, not a `CellPos`. The mapping from
  building to entrance `CellPos` (spec 003 FR-006) is used inside `VehicleDepartureScheduler`
  when calling `shortestPath`; this branch specifies the interface but actual routing requires
  spec 003.
- `GameClock` (spec 001 key entity) already tracks in-game time and `DayPhase`. This branch
  extends it or wraps it to also expose `GameTourPhase` at the app layer.
- Vehicle motion (cell-by-cell movement via the NS model) is fully out of scope. The
  simulation layer's consumption of `DepartureDecision` (placing the vehicle on the topology
  graph on the following tick) is also out of scope; this branch only defines the
  `DepartureDecision` contract.
- All rendering (composeApp module, fog, construction overlays) is fully out of scope.
- `CityGenerator.generateExpansion()` may return an empty expansion; this is valid and the
  morning transition proceeds normally in that case.
- The new `DayPhase` values (`EARLY_MORNING`, `AFTERNOON`, `LATE_EVENING`) and the
  `GameTourPhase` sealed class extend the model from spec 001. The prior spec 001 `NIGHT`
  enum value is retained for backward compatibility but `GameTourPhase` supersedes it as
  the primary representation of the nightly game state.
- There is no penalty for vehicles parked at non-home building types at night. The homeward
  bias is achieved entirely through probability weights in BalanceConfig, not enforcement.
- New vehicles are created at startup and after each night with `Parked` status, placed in
  CarDealership buildings. They are not yet in the TopologyGraph; the `VehicleDepartureScheduler`
  will schedule their first departure on a subsequent tick when the Bernoulli trial fires.

## Clarifications

### Session 2026-05-24

- Q: How is `cityRadius` defined for the Gaussian sigma formula? → A: `cityRadius = max(cityWidth, cityHeight) / 2`, where width and height are tile counts of the city bounding rectangle. Trivially derivable from the bounding box; guarantees sigma covers the farthest edge along the longer axis as the city grows.
- Q: How does the game initialize on the very first start — does it begin with a night phase or jump directly to Day 1 morning? → A: The game boots directly to `DaySimulation(EARLY_MORNING)` on Day 1 with `vehicleCountBase` vehicles pre-created using the same CarDealership even-distribution and Residential home-assignment logic as the recurring morning transition. No initial NightGeneration or NightUpgrade runs. The recurring cycle takes over from Day 2 onward.
- Q: How are new vehicles distributed across CarDealership buildings at morning creation? → A: Evenly distributed across all CarDealership buildings using a floor/ceil proportional split so the total matches the computed count exactly. This prevents geographic clustering of new vehicles and produces a more realistic initial traffic spread.
- Q: What happens to vehicles parked at non-home buildings (Office, ShoppingMall) when LATE_EVENING begins — are they forced to depart toward home, or do they stay parked? → A: No forced homecoming or departure of any kind occurs during LATE_EVENING. The 0.0 `departureProbabilityPerBuilding` blocks all departures uniformly, with no homecoming exception. Vehicles parked at any building type remain there for the night; no penalty is applied based on building type. Realistic homeward traffic is achieved purely through BalanceConfig type weights: EVENING_RUSH weights must make Residential and MultiLevelGarage the dominant destination types so vehicles naturally trend toward home during the last active phase.
- Q: How does the VehicleDepartureScheduler fit into the simulation — what does it receive and produce? → A: Invoked once per simulation tick as a stateless domain component. Receives current DayPhase DepartureParameters, all buildings with parked counts, TopologyGraph state (for exit cells and shortestPath), VehicleDestinationSelector, Random, and GameLogger. Produces zero or more DepartureDecision objects (one per building that passes the Bernoulli trial and completes exit-cell selection, destination selection, and route computation). The simulation layer consumes DepartureDecisions on the following tick to physically place vehicles.
- Q: Must each vehicle be assigned a unique Residential home, or can multiple vehicles share the same Residential? → A: Residential buildings have no uniqueness constraint — multiple vehicles may be assigned the same Residential as home. There is no per-building home-assignment cap. Vehicle creation is only capped when no Residential buildings exist in the city at all (zero Residentials → zero vehicles created, warning logged).
- Q: Is the maximum number of DepartureDecisions produced per building per tick one, or can multiple vehicles depart from the same building in a single tick? → A: Exactly one — the Bernoulli trial is per-building, not per parked vehicle. At most one DepartureDecision is produced per building per tick regardless of how many vehicles are parked there.
- Q: What type and values should the `reason` field in `DestinationSelectionFailed` have? → A: A dedicated `SelectionFailureReason` sealed class/enum, consistent with how `DepartureAbortReason` is modelled. Initial value: `NO_VALID_CANDIDATES`. Extensible by future branches without changing the event signature.
- Q: What makes a candidate building ineligible for destination selection — only being the origin, or also parking capacity, building type, or other constraints? → A: Only the origin building is excluded. All other buildings are eligible candidates regardless of type or parked count. Type selectivity (e.g., making CarDealership an unlikely destination) is achieved entirely through per-DayPhase BuildingType weights in BalanceConfig, not through hard exclusion rules.
- Q: When a DepartureDecision is pending (produced on tick N, not yet executed), does the vehicle still appear as parked on tick N+1? → A: No. The simulation layer MUST execute all pending DepartureDecisions at the start of tick N+1 before invoking the scheduler. Execution transitions the vehicle from Parked to Moving at exitCellPos with initial velocity 1 (NS-model starting condition). The vehicle is no longer in the building's parked count when the scheduler runs on that same tick.
