# syncro Development Guidelines

## Project Overview

Syncro is a real-time traffic-light optimisation game set in a procedurally generated, tile-based city. Vehicles spawn from buildings, navigate using shortest-path routing, and return home each evening. The player manages intersections — configuring signal phases, installing sensor upgrades, and drawing greenways (coordinated green-wave corridors) — to prevent the city from reaching gridlock. The game ends when a critical proportion of vehicles are stuck for too long. Each night the city grows, adding roads, buildings, and vehicles, making the challenge progressively harder.

Core mechanics: traffic-light management, greenway creation, upgrade economy, day/night cycle with rush hours, random events (emergency vehicles, road accidents), and four live performance metrics (control delay, queue length, throughput, volume-to-capacity ratio).

The game is fully offline, single-player, and targets desktop JVM as its primary platform with Android as a secondary target.

## Project Values

These principles guide every architectural and implementation decision. They are non-negotiable.

### I. Layered Architecture

The codebase is organized into three layers with a strict one-directional dependency flow: **domain → app → ui**.

- **`domain/`** — Pure Kotlin game logic: simulation, entities, state machines, pathfinding, scoring. No platform or UI imports. Independently testable without an emulator or window.
- **`app/`** — Orchestration: ViewModels, game loop, coroutine scopes, use-case wiring. No Compose composables. Bridges domain events to UI state contracts.
- **`ui/`** — Compose Multiplatform composables only. Depends on `app` via `StateFlow`/event interfaces. Does not call domain logic directly.

No cross-layer shortcuts are permitted. Adding a feature must follow the layer that owns it.

### II. Compose Multiplatform First

All UI is written with Compose Multiplatform (`androidx.compose.*`). Platform-specific behaviour (window management, file I/O, permissions) is isolated in the appropriate source sets (`commonMain`, `desktopMain`, `androidMain`). AWT, Swing, and the Android View system are forbidden in shared code.

The canonical reference platform is **desktop JVM (JRE 26)**. Android is a secondary target; mobile constraints must not force architectural decisions that degrade the desktop experience.

### III. Kotlin-First

All source code is Kotlin 2.3. Required idioms:
- `data class` for entities and state snapshots; `sealed class`/`sealed interface` for ADTs (signal phases, vehicle states, event types).
- Kotlin Coroutines + `Flow`/`StateFlow` for all async and event-driven logic. No raw threads, `java.util.concurrent`, or `Future`.
- Immutable state by default (`val`, `copy()`). Mutable state is permitted only inside ViewModels or the game-loop scope, never in domain entities.

No Java source files unless unavoidable due to a third-party library providing no Kotlin API, and then only behind a wrapper that does not leak into domain or app layers.

### IV. Small, Independent PRs

Every PR must be implementable, reviewed, and merged within one 3–4 hour work session:
- Touch at most **two modules** per PR.
- Shared interfaces must be committed as a stub PR (interface + empty/fake impl) before any downstream implementation depends on them.
- A PR that changes an existing public interface must update all call-sites in the same commit.
- Every PR introducing a new abstraction must include at least one concrete use of it — no empty scaffolding PRs.

### V. Simulation Correctness & Testability

The domain simulation must be deterministic given the same seed. Core logic — traffic-light state machines, pathfinding, vehicle queuing, congestion scoring, event triggers — must have passing unit tests before any UI code consumes it.

- Domain functions must be pure or accept injected abstractions (`Random`, `GameClock`) so tests can control time and randomness without real-world dependencies.
- `System.currentTimeMillis()` and `System.nanoTime()` must not appear in `domain/`; use the injected `GameClock` interface instead.
- Integration tests must cover at least one complete day/night cycle for each major mechanic added.

### VI. 60 FPS Performance Target

The game must sustain 60 FPS on the reference desktop machine:
- The simulation tick runs in a dedicated coroutine scope dispatched on `Dispatchers.Default`; the UI observes state exclusively via `StateFlow`.
- No blocking calls (disk I/O, heavy computation) on `Dispatchers.Main`.
- Route calculations are dispatched to `Dispatchers.Default` and must not block the simulation tick.
- The rendering layer interpolates between consecutive simulation snapshots. The architecture must support refresh rates above 60 Hz without changes to the simulation or game-loop layers.

## Technology Stack

| Concern | Choice |
|---|---|
| Language | Kotlin 2.3, JRE 26 |
| UI Framework | Compose Multiplatform (latest stable) |
| Build System | Gradle with Kotlin DSL; `gradle/libs.versions.toml` version catalog |
| Concurrency | `kotlinx.coroutines`; `StateFlow`/`SharedFlow` |
| Serialization | `kotlinx.serialization` |
| Testing | Kotlin Test + JUnit 5 (`domain`); Compose UI test library (`ui`) |
| Pathfinding | Implemented in `domain` module — no external graph library |
| Platforms | Desktop JVM (primary), Android (secondary) |

No new dependency may be added without team consensus. Prefer KotlinX and Compose ecosystem libraries over third-party alternatives when functionality is equivalent.

## Project Structure

```text
domain/src/commonMain/kotlin/syncro/domain/   # pure game logic, no UI/platform deps
  city/        vehicle/        traffic/
  greenway/    simulation/     events/
  metrics/     persistence/
app/src/commonMain/kotlin/syncro/app/          # ViewModels, game loop, services
  game/        upgrades/       events/
  growth/      persistence/
composeApp/src/
  commonMain/kotlin/syncro/ui/                 # Compose composables only
    game/      hud/            panels/   events/
  desktopMain/kotlin/syncro/                   # desktop entry + file I/O
  androidMain/kotlin/syncro/                   # Android entry + file I/O
gradle/libs.versions.toml                      # version catalog
specs/                                         # feature design documents
```

## Commands

```bash
./gradlew check                          # run all tests
./gradlew :domain:check                  # domain unit tests only
./gradlew :app:check                     # app integration tests only
./gradlew :composeApp:run                # launch desktop app
./gradlew :composeApp:assembleDebug      # build Android APK
./gradlew clean                          # clean build outputs
```

## Development Workflow

**Branching**: `main` is always releasable. Feature branches follow `feat/short-description` (e.g., `feat/traffic-events`). All changes reach `main` via PR; direct pushes to `main` are forbidden.

**Layer tags** in PR titles: `[domain]`, `[app]`, `[ui]`.

**PR checklist**:
1. All existing tests pass (`./gradlew check`).
2. New domain logic has unit tests; TDD (tests committed before implementation) is strongly preferred.
3. PR touches ≤ 2 modules; if more, justification must appear in the PR description under "Constitution Check".
4. Compose previews or screenshots attached for any visible UI change.
5. No new compiler warnings.
6. PR description includes a "Constitution Check" section confirming adherence to Principles I–VI.

**Code review**: Every PR requires approval from at least one other team member before merge. Target review turnaround: ≤ 4 hours from PR open.

## specs/core_architecture.md

`specs/core_architecture.md` is the **single source of truth** for all stable core interfaces, domain entities, and cross-cutting invariants in Syncro.

**Purpose**:
- Defines every shared contract — data classes, sealed hierarchies, interfaces — that multiple features depend on simultaneously.
- Enables parallel feature development: engineers working on independent features share a common ground by reading this file rather than digging through feature specs.
- Feature specs (`specs/features/[featurename].md`) reference types and contracts defined here; they do not redefine or duplicate them.
- When a feature stabilises and its interfaces become permanent, that data is promoted from the feature spec into this file.

**What it contains**: Core domain entities (`City`, `Vehicle`, `TopologyGraph`, etc.), all sealed ADTs, all major domain/app interfaces (`SimulationEngine`, `GameClock`, `CityGenerator`, `VehicleMovementEngine`, `PlayerAction`, `GameViewModel`, `PlatformIO`), the layer model, threading rules, and key cross-cutting invariants.

**What it does NOT contain**: Feature-specific behaviour tables, rendering constants, per-feature algorithm details, or anything that will change frequently as features evolve.

**Instruction**: Before starting any new feature spec or implementation, **read `specs/core_architecture.md` first**. When proposing new interfaces or modifying existing ones, check this file to avoid conflicts or accidental duplication. When a feature graduates to stable, update this file to reflect the promoted contracts.
