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

### Contract template

Every interface or behavioural contract added to `specs/core_architecture.md` MUST follow this exact template. Do not add a contract without all five fields.

```markdown
### ComponentName

**Layer boundary**: `X` (role) ← or → `Y` (role)
**Module**: `path/to/package/`

**What**: one sentence on what this component is.
**Why**: one sentence on why it exists / what problem it solves.

> **Deep dive**: `specs/components/[file].md`

```kotlin
interface ComponentName {
    // signatures only; no implementation bodies
}
```

**Constraints**:
- MUST / MUST NOT bullet list of runtime rules that every implementation must honour.

**Test contract**:

```kotlin
// Required tests — concrete scenarios that prove the contract holds.
// Use code blocks for precise assertions; use comments for prose descriptions.
```
```

**Rules for filling each field**:

- **Layer boundary**: state both sides — who defines the contract and who implements/consumes it, with the direction arrow (`←` for "implements", `→` for "consumes"). Example: `` `domain` (defines interface) ← `app` (implements) ``.
- **Module**: the Gradle-module-relative source path where the interface file lives. Example: `` `domain/src/commonMain/kotlin/syncro/domain/simulation/` ``.
- **What / Why**: keep both to one sentence each. "What" is structural ("a sealed interface representing…"); "Why" is architectural ("without this, the domain would depend on…").
- **Deep dive reference**: always point to the corresponding `specs/components/` file. If the file does not exist yet, reference it anyway — that signals it needs to be created.
- **Constraints**: use `MUST` / `MUST NOT` phrasing. Every constraint must be falsifiable — something an implementation could violate. Do not repeat things already enforced by the type system.
- **Test contract**: include at least one concrete runnable test or a numbered list of required test scenarios. Name the test helper (e.g. `FakeGameClock`, `CapturingGameLogger`) if one exists or needs to be created.

**Additional sections** (add when relevant, after Constraints and before Test contract):

- **Validation rules table** — for action/command types where each variant has a distinct precondition (see `PlayerAction`).
- **Emission guarantees table** — for `Flow`-based contracts with multiple flows of different buffer behaviour (see `GameViewModel`).
- **Threading contract** — for any contract that crosses dispatcher boundaries.
- **Protocol block** — for contracts whose correct usage involves a multi-step sequence (see `PlatformIO` save/load).

**What NOT to include in a contract entry**:
- Implementation bodies or algorithm internals — those belong in `specs/components/`.
- Feature-specific constants or tuning values — those belong in `BalanceConfig` or the feature spec.
- Anything that duplicates information already present in the data-model sections above the contracts.

## specs/features/

Each feature branch has a corresponding spec file at `specs/features/[name].md`, where `[name]` is derived from the current git branch:

| Branch pattern | Spec file |
|---|---|
| `feat/foo-bar` | `specs/features/foo-bar.md` |
| `feature/foo-bar` | `specs/features/foo-bar.md` |
| `foo-bar` | `specs/features/foo-bar.md` |

**The feature spec is a living document**. It starts sparse and grows alongside the implementation. It is not required to be complete at creation.

### What a feature spec contains

- **Delta only** — what is *changing* from the current state of the codebase and `core_architecture.md`. Never describe the whole system; never duplicate anything already in `core_architecture.md` or the code.
- **Research and decisions** — algorithms considered, formulas derived, options rejected and why.
- **Draft contracts** — interfaces and data types that are not yet stable enough for `core_architecture.md`. Use the same contract template from the section above, prefixed with a `> Draft:` note.
- **Test specifications** — success criteria and concrete scenarios that must pass before the feature is considered done.
- **Edge cases** — discovered corner cases that implementation must handle, even if not yet handled.

### What a feature spec must NOT contain

- Anything already described in `core_architecture.md` — reference it, do not restate it.
- Anything derivable from reading the current codebase (existing class names, existing method signatures, etc.).
- Implementation details that belong in code comments or commit messages.

### Lifecycle

1. **Created** when work begins on a feature branch (or when the developer first describes the feature).
2. **Evolves** as implementation progresses — edge cases, decisions, and draft contracts are added incrementally.
3. **Graduated** when the feature merges to `main` and its contracts are considered stable: promote draft contracts and relevant decisions into `core_architecture.md` and the appropriate `specs/components/` files.
4. **Deleted** after graduation. A merged feature spec has no long-term value; its stable content now lives in `core_architecture.md`.

### Quizzing the developer

When a developer describes what a feature should implement, **do not start writing the spec immediately**. First, read `specs/core_architecture.md` and the existing feature spec (if any), then ask numbered clarifying questions for any information that is:

- **Missing**: decisions or behaviours not yet described.
- **Conflicting**: anything that contradicts `core_architecture.md` or the project principles.
- **Ambiguous**: underspecified enough that two reasonable engineers would make different choices.

Number every question so the developer can respond by number (e.g. "1. …", "2. …"). Only begin writing or updating the spec after the developer has answered, or has explicitly said to proceed without answers.
