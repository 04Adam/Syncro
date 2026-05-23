<!--
SYNC IMPACT REPORT
Version change: [template] → 1.0.0
Modified principles: N/A (initial population from blank template)
Added sections:
  - Core Principles I–VI (Layered Architecture, Compose Multiplatform First, Kotlin-First,
    Small Independent PRs, Simulation Correctness & Testability, 60 FPS Target)
  - Technology Stack
  - Development Workflow
  - Governance
Removed sections: N/A
Templates requiring updates:
  ✅ .specify/memory/constitution.md — populated (this file)
  ⚠ .specify/templates/plan-template.md — Constitution Check section should reference
      Principles I–VI; language/version fields should default to Kotlin 2.3 / JRE 26 /
      Compose Multiplatform.
  ⚠ .specify/templates/tasks-template.md — Path conventions should reflect the
      domain/app/ui module split; parallel task labelling should reference layer ownership.
  ⚠ .specify/templates/agent-file-template.md — Active Technologies and Commands sections
      should be pre-seeded with Kotlin/Gradle/Compose stack defaults.
Follow-up TODOs: None deferred.
-->

# Syncro Constitution

## Core Principles

### I. Layered Architecture (NON-NEGOTIABLE)

The codebase MUST be organized into three well-defined layers with a strict, one-directional
dependency flow: **domain → app → ui**.

- **`domain/`** — Pure Kotlin game logic: simulation, entities, state machines, pathfinding,
  scoring. No platform or UI imports. Independently testable without an emulator or window.
- **`app/`** — Orchestration layer: ViewModels, game loop, coroutine scopes, use-case wiring.
  MUST NOT contain Compose composables. Bridges domain events to UI state contracts.
- **`ui/`** — Compose Multiplatform composables only. Depends on `app` via `StateFlow`/event
  interfaces. MUST NOT call domain logic directly.

No cross-layer shortcuts are permitted. Adding a feature MUST follow the layer that owns it;
adding it elsewhere requires an explicit constitution-check justification in the PR.

**Rationale**: Gives each of the three developers a clear ownership boundary, prevents merge
conflicts on shared files, and makes unit-testing the simulation engine trivial.

### II. Compose Multiplatform First

All UI MUST be written using Compose Multiplatform (`androidx.compose.*`). Platform-specific
behaviour (window management, file I/O, permissions) MUST be isolated in the appropriate
source sets (`commonMain`, `desktopMain`, `androidMain`). Direct use of AWT, Swing, or the
Android View system is forbidden in shared code.

The canonical reference platform is **desktop JVM (JRE 26)**. Android is a secondary target;
mobile constraints MUST NOT force architectural decisions that degrade the desktop experience.

**Rationale**: Writing Compose once for all targets satisfies the multiplatform goal stated in
the project brief without maintaining two separate UI codebases under time pressure.

### III. Kotlin-First

All source code MUST be written in Kotlin 2.3. Idiomatic usage is required:

- `data class` for entities and state snapshots; `sealed class`/`sealed interface` for ADTs
  (signal phases, vehicle states, event types).
- Kotlin Coroutines + `Flow`/`StateFlow` for all async and event-driven logic. No raw threads,
  `java.util.concurrent`, or `Future`.
- Immutable state by default (`val`, `copy()`). Mutable state is permitted only inside
  ViewModels or the game-loop scope, never in domain entities.

No Java source files unless a third-party library provides no Kotlin API, in which case the
Java interop MUST be wrapped and not leak into domain or app layers.

**Rationale**: Kotlin's type system and structured concurrency eliminate classes of race
conditions and null-pointer bugs that are costly to debug in a real-time simulation.

### IV. Small, Independent PRs — 3–4 Hour Rule

Every PR MUST be scoped so it can be implemented, reviewed, and merged within **one 3–4 hour
work session**. Enforcement rules:

- A PR MUST touch at most **two modules** (e.g., `domain` + `app`, or `app` + `ui`).
- Shared interfaces MUST be committed as a **stub PR** (interface + empty/fake impl) before
  any downstream implementation PR depends on them.
- A PR that changes an existing public interface MUST update all call-sites in the same commit.
- Every PR that introduces a new abstraction MUST include at least one concrete use of it
  (no "empty scaffolding" PRs).

Task decomposition during `/speckit.tasks` MUST respect this rule; tasks that exceed 3–4 hours
MUST be split further.

**Rationale**: Three concurrent developers on a short academic timeline. Large PRs cause merge
conflicts and block teammates. Stub-first commits enable parallel downstream work immediately.

### V. Simulation Correctness & Testability

The domain simulation MUST be deterministic given the same seed. All core logic — traffic-light
state machines, A* pathfinding, vehicle queuing, congestion scoring, event triggers — MUST have
passing unit tests before any UI code consumes them.

- Domain functions MUST be pure or accept injected abstractions (`Random`, `GameClock`) so
  tests can control time and randomness.
- `System.currentTimeMillis()` or `System.nanoTime()` MUST NOT appear in `domain/`; use the
  injected `GameClock` interface.
- Integration tests MUST cover at least one complete day/night cycle for each major mechanic
  added (traffic lights, rush hour, city growth).

**Rationale**: Academic evaluation and live demo reliability require reproducible, verifiable
behaviour. Simulation bugs that surface only through the UI are expensive to isolate under a
tight deadline.

### VI. 60 FPS Performance Target

The game MUST sustain 60 frames per second on the reference desktop machine. Architectural
constraints to enforce this:

- The simulation tick MUST run in a dedicated `CoroutineScope` dispatched on
  `Dispatchers.Default`; UI observes state exclusively via `StateFlow`.
- No blocking calls (disk I/O, heavy computation, network) on `Dispatchers.Main`.
- A* route calculation for new vehicles MUST be dispatched to `Dispatchers.Default` and
  MUST NOT block the simulation tick.
- Target frame budget per simulation tick: **≤ 8 ms** on the reference machine.

**Rationale**: The game's inspiration (Mini Metro, Mini Motorways) sets a high bar for
responsiveness. A laggy simulation undermines the core gameplay feel and will reflect poorly
in a demo or graded assessment.

## Technology Stack

- **Language**: Kotlin 2.3, JRE 26
- **UI Framework**: Compose Multiplatform (latest stable at project start)
- **Build System**: Gradle with Kotlin DSL; dependency versions managed via
  `gradle/libs.versions.toml` (version catalog)
- **Testing**: Kotlin Test + JUnit 5 for `domain`; Compose UI test library for `ui`
- **Pathfinding**: A* implemented in `domain` module — no external graph library required
- **Concurrency**: `kotlinx.coroutines`; `StateFlow`/`SharedFlow` for reactive state propagation
- **Serialization**: `kotlinx.serialization` for save-state and config persistence
- **Platforms**: Desktop JVM (primary), Android (secondary)

No new dependency may be introduced without consensus from all three team members. Prefer
KotlinX and Compose ecosystem libraries over third-party alternatives when functionality is
equivalent.

## Development Workflow

**Branching model**: `main` is always in a releasable state. Feature branches follow the
naming convention `###-short-description` (e.g., `001-traffic-light-fsm`). All changes reach
`main` via PR; direct pushes to `main` are forbidden.

**Layer ownership per sprint** (conflict-avoidance strategy): Each developer SHOULD claim
primary ownership of one layer per sprint — one on `domain`, one on `app`, one on `ui`.
Cross-layer work is permitted but MUST be flagged in the PR title with `[domain]`, `[app]`, or
`[ui]` tags.

**PR checklist** (enforced during code review):
1. All existing tests pass (`./gradlew check`).
2. New domain logic has unit tests; TDD (tests committed before implementation) is strongly
   preferred.
3. PR touches ≤ 2 modules; if more, a justification MUST appear in the PR description under
   "Constitution Check".
4. Compose previews or screenshots attached for any visible UI change.
5. No new compiler warnings; treat `-Werror` as the standard.

**Code review**: Every PR requires approval from at least one other team member before merge.
Review turnaround target: ≤ 4 hours from PR open.

## Governance

This constitution supersedes all informal agreements, README notes, or verbal decisions. Any
conflict between this document and another source of guidance is resolved in favour of the
constitution.

**Amendment procedure**:
1. Open a PR modifying this file with a rationale comment explaining the change.
2. All three team members MUST approve the amendment PR before merge.
3. Update `CONSTITUTION_VERSION` (MAJOR: principle removal or redefinition; MINOR: new
   principle or section; PATCH: clarification or wording fix) and `LAST_AMENDED_DATE` in the
   version line below.

**Compliance**: Every PR description MUST include a "Constitution Check" section confirming
adherence to Principles I–VI. Violations require written justification in the PR; unjustified
violations block merge.

Use `CLAUDE.md` (auto-generated from feature plans) for runtime agent development guidance:
active commands, project structure, and technology-specific conventions.

**Version**: 1.0.0 | **Ratified**: 2026-05-10 | **Last Amended**: 2026-05-10
