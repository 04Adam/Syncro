# Research: Day-Night Cycle and Tour-Based Gameplay

**Branch**: `004-day-night-cycle` | **Date**: 2026-05-24 | **Phase**: 0 — Codebase Survey

## Codebase Findings

### 1. BuildingType — Already Implemented

**Decision**: No new code needed for FR-001 or FR-002.

`BuildingType` already exists as a sealed interface in `domain/src/commonMain/kotlin/syncro/domain/city/Building.kt` with all five variants: `Residential`, `Office`, `ShoppingMall`, `MultiLevelGarage`, `CarDealership`. `Building` already carries `type: BuildingType` and `parkedVehicleCount: Int`.

**Remaining work**: Verify `HardCodedCityGenerator` assigns meaningful `BuildingType` values; add the new `generateExpansion()` method stub.

---

### 2. DayPhase — Needs Three New Values

**Decision**: Extend existing `DayPhase.kt` with `EARLY_MORNING`, `AFTERNOON`, `LATE_EVENING`; update `of(hourOfDay)` function. Retain `NIGHT` unchanged for backward compatibility.

Current enum: `MORNING_RUSH`, `MIDDAY`, `MIDDAY_RUSH`, `EVENING_RUSH`, `NIGHT`.

New ordered sequence: `EARLY_MORNING (6–7)`, `MORNING_RUSH (7–9)`, `MIDDAY (9–14)`, `MIDDAY_RUSH (14–16)`, `AFTERNOON (16–17)`, `EVENING_RUSH (17–21)`, `LATE_EVENING (21–0)`, `NIGHT` (retained, inactive in tour flow).

**Rationale**: The existing `MIDDAY` incorrectly covered 9–14 AND 16–17 in a single enum value. `AFTERNOON` cleanly separates these. `LATE_EVENING` replacing `NIGHT` as the active no-departure phase is a pure addition.

---

### 3. BalanceConfig.buildingTypeWeights — Migration to Typed Map

**Decision**: Replace `buildingTypeWeights: Map<String, Float>` with two new typed fields:
- `departureParamsByPhase: Map<DayPhase, DepartureParameters>` (new)
- `typeWeightsByPhase: Map<DayPhase, Map<BuildingType, Float>>` (replaces the flat string map)

**Rationale**: `buildingTypeWeights` has zero callers outside `BalanceConfig.kt` itself (confirmed by grep). The flat string map (`"MORNING_RUSH_Office"`) was a workaround for `@Serializable` limitations; a typed map is now safe to introduce. The existing weight values are preserved and new phases added.

**Serialization note**: `BalanceConfig` is `@Serializable`. Renaming `buildingTypeWeights` → `typeWeightsByPhase` requires a `@SerialName` annotation or a custom serializer if backward compatibility with saved session files is needed. Since there are no current save files depending on this field, a clean rename is the right call.

**Alternatives considered**: Keeping the flat string map and adding a helper method — rejected because it leaks an internal encoding into the public API.

---

### 4. GameLogger Naming Conflict

**Decision**: New domain interface is `syncro.domain.simulation.GameLogger`. The existing `app/util/GameLogger.kt` is an `object` for plain debug string output — an entirely different concept. They are in separate packages and do not collide. Developers should be aware of the distinction.

**Recommended**: Rename `app/util/GameLogger` to `AppDebugLogger` or similar in a follow-up PR to prevent future confusion. This branch creates the domain interface only and does not rename the existing utility.

---

### 5. VehicleState.Moving — Add velocity: Int

**Decision**: Add `velocity: Int = 1` to `VehicleState.Moving`. Default of 1 preserves all existing call sites (they use the positional constructor; adding a defaulted parameter at the end is backward compatible for named argument calls, but since `Moving` is currently `Moving(position)`, all existing construction remains valid once the parameter is added with a default).

**Rationale**: FR-015 requires that consuming a `DepartureDecision` sets the vehicle to `Moving` with `velocity = 1`. This is the NS-model starting condition and must be encoded in the state machine now so the DepartureDecision contract is complete.

**Alternatives considered**: Adding velocity later in the NS-model branch — rejected because the DepartureDecision consumption contract (FR-015) is in scope for this branch and requires the field.

---

### 6. GaussianSpatialMap — Precomputed on City

**Decision**: `GaussianSpatialMap` is computed inside `City.create()` and stored as `city.gaussianSpatialMap: GaussianSpatialMap`. It is also recomputed in `City.revealExpansion()` after the expansion is merged.

`BalanceConfig` already provides `gaussianBaseSigmaTiles: Float`, `referenceRadiusTiles: Float`, and `gaussianSigmaToRadiusRatio: Float`. The sigma formula is:
```
sigma = gaussianBaseSigmaTiles × (cityRadius / referenceRadiusTiles)
cityRadius = max(cityWidth, cityHeight) / 2
```
where city dimensions are derived from the bounding box of `city.tiles`.

**Implementation**: 2D Gaussian over tile grid using kotlin.math.exp(). No external library needed.

---

### 7. TopologyGraph — Add buildingEntrancesMap

**Decision**: Add `buildingEntrancesMap: Map<BuildingId, List<CellPos>> = emptyMap()` to `TopologyGraph`. This is the inverse of `entranceMap: Map<CellPos, BuildingId>` and enables O(1) entrance lookup by building for `VehicleDepartureScheduler` step 3 (route computation).

**Rationale**: Without this, VehicleDepartureScheduler must iterate `entranceMap.entries` to find entrance cells for a destination building — O(|entranceMap|) per departure plan. Adding the precomputed inverse during `TopologyBuilder.build()` is a one-line change that removes this hotspot.

**Alternatives considered**: Letting VehicleDepartureScheduler do the reverse lookup — rejected because it's a hidden O(n) operation inside a per-tick scheduler with potentially many buildings.

---

### 8. DayCycleOrchestrator — App Layer Design

**Decision**: `DayCycleOrchestrator` is an app-layer class injected into `GameViewModel`. It owns the current `GameTourPhase` as a `MutableStateFlow<GameTourPhase>` and exposes it as a read-only `StateFlow<GameTourPhase>`.

It is called by `GameViewModel.onTick()` to check if the current in-game time has crossed a `DayPhase` boundary and to trigger `NightGeneration` when in-game time reaches 0:00. `endNight()` is exposed as a public method callable from `GameViewModel.dispatch()` or a dedicated UI action.

**Integration with existing GameClock**: `DayCycleOrchestrator` reads `GameTime.hourOfDay` and `GameTime.phase` to detect transitions. It does not own or advance `GameClock`; it reacts to it.

---

### 9. DepartureParameters — New Data Class in domain/simulation

**Decision**: `DepartureParameters` is a `data class` in `syncro.domain.simulation`. Initially contains only `departureProbabilityPerBuilding: Float`. Stored as `Map<DayPhase, DepartureParameters>` in `BalanceConfig`.

Default values must satisfy Principle V's 3× constraint: rush phases ≥ 3× non-rush non-LATE_EVENING phases. Suggested defaults:
- `EARLY_MORNING`: 0.05f
- `MORNING_RUSH`: 0.25f (5× EARLY_MORNING)
- `MIDDAY`: 0.08f
- `MIDDAY_RUSH`: 0.24f (3× MIDDAY)
- `AFTERNOON`: 0.08f
- `EVENING_RUSH`: 0.24f (3× MIDDAY)
- `LATE_EVENING`: 0.00f (exactly, per FR-006)
- `NIGHT`: 0.00f (retained for backward compat)

---

### 10. shortestPath Call for VehicleDepartureScheduler

**Decision**: VehicleDepartureScheduler step 3 calls:
```kotlin
topology.shortestPath(from = exitCellPos, destinations = topology.buildingEntrancesMap[destinationBuildingId] ?: emptyList())
```
The existing `shortestPath(from: CellPos, destinations: List<CellPos>): List<EdgeId>?` on `TopologyGraph` accepts a list of destination cell positions. If the list is empty (building has no registered entrances), `shortestPath` returns null, triggering `DepartureAborted(NO_ROUTE)`.

---

## PR Execution Order

| PR | Layer(s) | Content | Depends On |
|----|----------|---------|------------|
| 1 | domain | DayPhase extensions, GameTourPhase, DepartureParameters, BalanceConfig migration, TopologyGraph.buildingEntrancesMap | — |
| 2 | domain | GameLogger interface + events, GaussianSpatialMap, VehicleDestinationSelector, City.gaussianSpatialMap | PR 1 |
| 3 | domain | VehicleState.velocity, DepartureDecision, VehicleDepartureScheduler | PR 1, PR 2 |
| 4 | domain | CityExpansion, CityGenerator extension, City.revealExpansion | PR 1, PR 2 |
| 5 | app | DayCycleOrchestrator, morning vehicle creation, Day 1 init | PR 1–4 |

PRs 3 and 4 are independent of each other and can be developed in parallel.
