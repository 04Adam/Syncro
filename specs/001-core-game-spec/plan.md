# Implementation Plan: Core Game — Syncro

**Branch**: `001-core-game-spec` | **Date**: 2026-05-23 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/001-core-game-spec/spec.md`

## Summary

Syncro is a minimalist city-traffic optimisation game in the Mini Motorways visual style.
The player manages a procedurally growing city by upgrading intersection signal automation,
drawing greenways (phase-coordinated signal corridors), and responding to random events, all
while keeping traffic metrics healthy enough to delay city-wide gridlock. The session ends on
gridlock; the primary score is in-game time survived with per-metric grades.

**This branch scope**: Project skeleton only — three-module Gradle layout, all domain
sealed-class hierarchies, data classes, and interface stubs. No simulation logic, UI, or
game mechanics are implemented. Subsequent branches implement the user stories.

Technical approach: three-module Compose Multiplatform project (domain / app / composeApp)
with a coroutine-driven game loop, Compose Canvas tile rendering, A* routing on a derived
topology graph, Nagel–Schreckenberg discrete cell simulation, and kotlinx.serialization
session persistence.

## Technical Context

**Language/Version**: Kotlin 2.3, JRE 26
**Primary Dependencies**: Compose Multiplatform (latest stable), kotlinx.coroutines,
kotlinx.serialization, kotlin-test + JUnit 5, Detekt (static analysis)
**Storage**: Local filesystem — single JSON session file via kotlinx.serialization;
`expect/actual` for platform file path resolution. Incompatible saves discarded with
notification (no migration in v1).
**Testing**: Kotlin Test + JUnit 5 for `domain` and `app` unit/integration tests;
Compose UI test library for `composeApp` UI tests
**Target Platform**: Desktop JVM primary (JRE 26); Android secondary
**Project Type**: Compose Multiplatform desktop/mobile game
**Performance Goals**: ≥ 60 FPS; ≤ 8 ms simulation tick; no hard vehicle or city-size cap
(≈ 200 vehicles at early-game scale as the performance baseline)
**Constraints**: Fully offline; single save slot; deterministic simulation (seeded RNG);
no external services; vehicle density grows faster than city area over time
**Scale/Scope**: Unbounded city growth; ~50–300 intersections at early-game scale;
3 developers; short academic timeline

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Layered Architecture | ✅ PASS | Three Gradle modules enforce domain→app→composeApp boundary at compile time |
| II. Compose Multiplatform First | ✅ PASS | All UI in composeApp/commonMain; file I/O via expect/actual |
| III. Kotlin-First | ✅ PASS | Sealed classes for all ADTs; coroutines for game loop; immutable domain entities |
| IV. Small PRs (3–4 h) | ✅ PASS | Tasks decomposed to single-layer, single-subsystem slices (see tasks.md) |
| V. Simulation Correctness | ✅ PASS | GameClock and Random injected as interfaces; all domain logic unit-tested |
| VI. 60 FPS Target | ✅ PASS | Simulation on Dispatchers.Default; UI collects StateFlow on Main |

No violations. Complexity Tracking section omitted.

## Project Structure

### Documentation (this feature)

```text
specs/001-core-game-spec/
├── plan.md          # this file
├── research.md      # Phase 0 research findings
├── data-model.md    # Phase 1 domain entity definitions
├── quickstart.md    # Phase 1 build & run guide
├── contracts/       # Phase 1 interface contracts
│   ├── simulation-engine.md
│   ├── game-state.md
│   ├── player-action.md
│   ├── platform-io.md
│   └── game-clock.md
└── tasks.md         # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
domain/
├── build.gradle.kts
└── src/
    ├── commonMain/kotlin/syncro/domain/
    │   ├── city/            # City, TileType, TilePos, Topology*, Building*, CellPos, Identifiers
    │   ├── vehicle/         # Vehicle, VehicleState
    │   ├── traffic/         # SignalAutomationTier, SignalPhase, IntersectionAutomation
    │   ├── greenway/        # Greenway, GreenwayImplication
    │   ├── simulation/      # SimulationEngine, BalanceConfig, GameClock, GameState, PlayerAction, GameTime, DayPhase, UpgradeInventory
    │   ├── events/          # TrafficEvent
    │   ├── metrics/         # PerformanceSnapshot
    │   └── persistence/     # SessionState
    └── commonTest/kotlin/syncro/domain/

app/
├── build.gradle.kts          # depends on :domain
└── src/
    ├── commonMain/kotlin/syncro/app/
    │   ├── game/             # GameViewModel, GameLoop, SimulationEngineImpl (stub)
    │   ├── upgrades/         # UpgradeService (stub)
    │   ├── events/           # EventService (stub)
    │   ├── growth/           # CityGrowthService (stub)
    │   └── persistence/      # SessionRepository, PlatformIO expect declarations
    └── commonTest/kotlin/syncro/app/

composeApp/
├── build.gradle.kts          # depends on :app; Compose Multiplatform plugin
└── src/
    ├── commonMain/kotlin/syncro/ui/
    │   ├── game/             # GameScreen (blank Canvas stub)
    │   ├── hud/              # (stub)
    │   ├── panels/           # (stub)
    │   └── events/           # (stub)
    ├── desktopMain/kotlin/syncro/
    │   ├── Main.kt           # desktop entry point
    │   └── PlatformIOImpl.kt # file I/O for JVM
    └── androidMain/kotlin/syncro/
        ├── MainActivity.kt
        └── PlatformIOImpl.kt # file I/O for Android

gradle/
└── libs.versions.toml        # centralized version catalog

build.gradle.kts              # root build config
settings.gradle.kts           # includes :domain, :app, :composeApp
```

**Structure Decision**: Three-module Compose Multiplatform project. `domain` and `app` are
KMP modules targeting JVM + Android (no Compose dependency); `composeApp` is the full CMP
module. Separate modules enforce the layered dependency rule at Gradle compile time —
`domain` cannot import from `app`, and `app` cannot import from `composeApp`. This is the
only structure that makes Principle I truly non-negotiable without relying on convention.

## Key Architectural Decisions (from clarification sessions)

### Signal Automation Model

`SignalTier.Uncontrolled` does not exist. Every intersection tile type has a hard-coded,
fixed set of `SignalPhase` entries (phases intrinsic to the tile type, never configurable
by the player). The phases represent distinct signal states for that intersection geometry.

The `SignalTier` sealed interface (renamed conceptually to `SignalAutomationTier` in the
spec, though the code may keep the `SignalTier` name) controls **how** the active phase
is selected:

| Tier | Phase selection |
|------|----------------|
| `ManualControl` | Player directly picks the current phase index via UI |
| `FixedTime` | Simulation cycles phases automatically on configured tick durations |
| `InductiveLoop` | Fixed-time cycling + skips empty phases (no queued vehicles) |
| `TrafficCamera` | Adaptive timing proportional to measured queue lengths |

Upgrade path: `ManualControl → FixedTime → InductiveLoop → TrafficCamera`.

**Code change required**: rename `SignalTier.Uncontrolled` → `SignalTier.ManualControl`
in `domain/traffic/SignalTier.kt`; update `SignalTierType` enum to add `MANUAL` and remove
any implicit uncontrolled references.

### Roundabout Topology

A roundabout is a `TopologyIntersection` with exactly one `SignalPhase` whose `greenPaths`
contains all internal intersection paths simultaneously. Its conflict matrix is empty.
Vehicle conflicts at roundabout entry are resolved purely by Nagel–Schreckenberg
cell-occupancy blocking — a vehicle cannot move into an already-occupied cell.
No yield/gap-acceptance logic is needed at the domain layer.

### NS Model Physics

`vMax` (maximum vehicle speed in cells per tick) and `dawdlingProbability` (spontaneous
deceleration probability `p` in the NS model) are global constants in `BalanceConfig`.
All edges share the same defaults in the skeleton. Per-edge overrides (for FR-037 road
speed-limit upgrades) are deferred to a future branch.

### City & Vehicle Growth

There is no hard cap on city size or vehicle count. Both grow without an upper bound until
gridlock ends the session. Vehicle count MUST grow at a higher rate per night than the city
tile footprint so that vehicle density per intersection increases over time and the
challenge escalates. Both growth rates are tuneable via `BalanceConfig`.

### Save Compatibility

If a save file is structurally incompatible with the current build (schema changed after
an update), the game discards it with a clear notification and offers a fresh session.
No version field or migration code is in scope for v1.

### Building Entrance Representation — Two-Layer Design

`Building.entrances` is `List<TilePos>`, not `List<CellPos>`. Two canonical terms are used
consistently across the spec and data model:

| Term | Type | Owner | Meaning |
|------|------|-------|---------|
| **Entrance tile** | `TilePos` | `CityGenerator` | A neighbouring road tile adjacent to the building; stored in `Building.entrances` |
| **Entrance cell** | `CellPos` | Simulation layer | The topology-graph cell on the road edge overlapping that tile; used as `Vehicle.currentDestination` |

**Rationale**: `CityGenerator` runs before the `TopologyGraph` exists and therefore cannot
produce `CellPos` values (which require a built graph). Storing `TilePos` in `Building`
breaks the circular dependency: City (including buildings) is constructed first, then the
topology graph is derived from it, and only then are entrance cells resolved.

**Implementation note**: The resolution from entrance tile (`TilePos`) to entrance cell
(`CellPos`) is a post-topology step owned by the app or simulation layer, not by
`CityGenerator` or the `Building` domain entity itself.

## Phase 0: Research Summary

All unknowns resolved. See `research.md` for full findings. Summary:

| Topic | Decision |
|-------|----------|
| 2D rendering | `androidx.compose.foundation.Canvas` + `DrawScope` |
| Game loop → UI | `MutableStateFlow<GameState>` on `Dispatchers.Default`; UI on Main |
| Green-wave algorithm | Classic link-offset formula normalised to shared cycle length |
| Session persistence | `kotlinx.serialization` JSON; atomic write (tmp → rename); incompatible saves discarded |
| A* pathfinding | Standard A* on weighted directed topology graph; edge weight = cell count |
| Destination probability | 2D isotropic Gaussian × per-building-type time-of-day weight; recomputed nightly |
| NS physics parameters | Global `vMax` + `dawdlingProbability` in `BalanceConfig`; per-edge deferred |

## Phase 1: Design Summary

All design artifacts complete. See linked documents for details.

| Artifact | Status | Key contents |
|----------|--------|-------------|
| `data-model.md` | ✅ Complete | All domain entity definitions with Kotlin stubs |
| `contracts/simulation-engine.md` | ✅ Complete | `SimulationEngine` interface + determinism test |
| `contracts/game-clock.md` | ✅ Complete | `GameClock` interface + `FakeGameClock` |
| `contracts/game-state.md` | ✅ Complete | `GameViewModel` contract + `UserFeedback` |
| `contracts/player-action.md` | ✅ Complete | `PlayerAction` sealed hierarchy + validation rules |
| `contracts/platform-io.md` | ✅ Complete | `expect/actual` `PlatformIO` interface |
| `quickstart.md` | ✅ Complete | Build setup, module configs, dev commands |

**Post-clarification updates applied**:
- `SignalTier.Uncontrolled` → `SignalTier.ManualControl` in data-model.md and player-action.md
- `BalanceConfig` extended with `vMax: Float` and `dawdlingProbability: Float`
- Vehicle and city growth documented as unbounded; growth rate relationship specified
- Save incompatibility handling documented in persistence contract
- `Building.entrances` changed from `List<CellPos>` to `List<TilePos>`; entrance tile vs
  entrance cell terminology formalised in data-model.md, spec Key Entities, and this plan
