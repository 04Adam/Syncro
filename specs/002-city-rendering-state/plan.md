# Implementation Plan: City Rendering and Initial State

**Branch**: `002-city-rendering-state` | **Date**: 2026-05-23 | **Spec**: `specs/002-city-rendering-state/spec.md`

## Summary

Delivers the visual foundation of Syncro: a deterministic hard-coded city (via the new
`CityGenerator` interface), a `withFrameNanos`-driven 60 FPS rendering loop with
interpolation scaffolding (`RenderFrame`), complete tile rendering for all road/intersection
and building types using pastel `DrawScope` primitives, and clamped pan/zoom gesture handling.
The city is visible within 1 second of cold start with no player interaction required.

## Technical Context

**Language/Version**: Kotlin 2.3, JRE 26  
**Primary Dependencies**: Compose Multiplatform (latest stable), kotlinx.coroutines  
**Storage**: N/A — city is static in-memory for the duration of the session  
**Testing**: Kotlin Test + JUnit 5 (domain/app unit tests); manual developer verification (UI/FPS)  
**Target Platform**: Desktop JVM (primary), Android (secondary)  
**Project Type**: Multiplatform desktop + mobile game  
**Performance Goals**: ≥ 60 FPS sustained; ≤ 1 s cold-start; ≤ 16 ms gesture response  
**Constraints**: No simulation logic inside `withFrameNanos`; viewport state only in ui layer; no platform-specific rendering code in shared composables  
**Scale/Scope**: Single hand-crafted city (~300+ tiles); one session; no persistence

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design — see bottom.*

### Principle I — Layered Architecture ✓

| Layer | This branch adds | Imports allowed |
|-------|-----------------|-----------------|
| `domain` | `CityGenerator` interface, `HardCodedCityGenerator`, `Building.occupiedTiles`, `Building.entrances` | Pure Kotlin only |
| `app` | `RenderFrame`, `GameViewModel` extension, `GameLoop` tick timestamp, `GameLogger` | `domain` + coroutines |
| `ui` | `CityPalette`, `ViewportTransform`, `CityRenderer`, full `GameScreen` | `app` via StateFlow |

`ViewportTransform` (pan/zoom state) lives exclusively in `ui` — never in `app` or `domain` (FR-025). ✓

### Principle II — Compose Multiplatform First ✓

- `withFrameNanos` is in `androidx.compose.runtime` (commonMain) ✓
- `detectTransformGestures` for pinch + pan is in `androidx.compose.foundation.gestures` (commonMain) ✓
- Scroll wheel via `Modifier.onPointerEvent(PointerEventType.Scroll)` is in commonMain ✓
- No AWT / Swing / Android View in shared rendering code ✓

### Principle III — Kotlin-First ✓

- `Building`, `RenderFrame`, `ViewportTransform` — `data class` ✓
- `CityGenerator` — `interface`; `HardCodedCityGenerator` — concrete class ✓
- `renderFrame: StateFlow<RenderFrame>` — no raw threads ✓
- All domain entities remain immutable ✓

### Principle IV — Small Independent PRs ✓

| PR | Tag | Modules touched | Estimated time |
|----|-----|-----------------|----------------|
| PR-1 | `[domain]` | `domain` only | 2–3 h |
| PR-2 | `[domain]` | `domain` only | 3–4 h |
| PR-3 | `[app]` | `app` only | 2–3 h |
| PR-4 | `[ui]` | `composeApp` only | 3–4 h |

Stub-first: `CityGenerator` interface ships in PR-1 before `HardCodedCityGenerator` in PR-2, enabling parallel app-layer work immediately. ✓

### Principle V — Simulation Correctness & Testability ✓

- `HardCodedCityGenerator` is pure and deterministic (no `Random`, no `GameClock`) ✓
- Unit tests required before downstream UI PRs:
  - Tile count minimums (FR-002), all `TileType` variants present (FR-004)
  - Topology full connectivity — all road tiles reachable from each other (FR-003)
  - Every `Building.occupiedTiles` non-empty and consistent with tile map
  - Every `Building.entrances` has 1–2 elements, each a road `TilePos` adjacent to the building footprint
  - `RenderFrame` populated after first tick; `α` clamped to `[0.0, 1.0]`
  - `tickIntervalNs` equals `currentTickNs − prevTickNs` (dynamically measured, not a constant)

### Principle VI — 60 FPS Target ✓

- Simulation tick remains on `Dispatchers.Default` ✓
- `withFrameNanos` loop on `Dispatchers.Main` — no blocking calls ✓
- `BuildingRegion` bounding rects computed once outside the draw loop (`remember`) ✓
- Tick budget unaffected — city data is static, no per-tick recalculation ✓

*Post-design re-check: no violations introduced by Phase 1 design decisions.*

## Project Structure

### Documentation (this feature)

```text
specs/002-city-rendering-state/
├── plan.md              ← this file
├── research.md          ← Phase 0 output
├── data-model.md        ← Phase 1 output
├── quickstart.md        ← Phase 1 output
├── contracts/
│   └── city-generator.md  ← Phase 1 output
└── tasks.md             ← Phase 2 output (/speckit-tasks — not yet)
```

### Source Code (affected paths)

```text
domain/src/commonMain/kotlin/syncro/domain/
  city/
    Building.kt               ← add occupiedTiles: Set<TilePos>  [PR-1]
    CityGenerator.kt          ← new interface                    [PR-1]
    HardCodedCityGenerator.kt ← new implementation              [PR-2]

domain/src/commonTest/kotlin/syncro/domain/
  city/
    HardCodedCityGeneratorTest.kt   ← tile counts, variants, connectivity  [PR-2]

app/src/commonMain/kotlin/syncro/app/
  game/
    RenderFrame.kt            ← new data class                   [PR-3]
    GameViewModel.kt          ← add renderFrame StateFlow        [PR-3]
    GameLoop.kt               ← track prevTickNs; compute tickIntervalNs per tick  [PR-3]
  util/
    GameLogger.kt             ← injectable stderr logger         [PR-3]

app/src/commonTest/kotlin/syncro/app/
  game/
    RenderFrameTest.kt        ← α clamp, snapshot sequencing     [PR-3]

composeApp/src/commonMain/kotlin/syncro/ui/
  game/
    GameScreen.kt             ← withFrameNanos loop + pan/zoom   [PR-4]
    CityPalette.kt            ← new colour constants             [PR-4]
    ViewportTransform.kt      ← new pan/zoom state               [PR-4]
    CityRenderer.kt           ← new DrawScope tile extensions    [PR-4]

composeApp/src/desktopMain/kotlin/syncro/
  Main.kt                     ← wire CityGenerator + GameLogger  [PR-3 or PR-4]
composeApp/src/androidMain/kotlin/syncro/
  MainActivity.kt             ← wire CityGenerator + GameLogger  [PR-3 or PR-4]
```

## PR Sequence Detail

### PR-1 `[domain]` — Building field + CityGenerator interface

**Scope**: `domain` module only.

Changes:
- `Building`: add `val occupiedTiles: Set<TilePos>` constructor parameter; add `init { require(occupiedTiles.isNotEmpty()) }`. `entrances: List<TilePos>` was also changed from `List<CellPos>` (rebased from `001-core-game-spec`).
- `CityGenerator`: new `interface` with `fun generate(): City`.

No implementation yet — this is the stub that unblocks PR-3 (app layer) in parallel with PR-2.

Tests: simple `Building` constructor tests (occupiedTiles non-empty invariant).

### PR-2 `[domain]` — HardCodedCityGenerator

**Scope**: `domain` module only. Depends on PR-1.

Changes:
- `HardCodedCityGenerator`: `class HardCodedCityGenerator : CityGenerator` returning a hand-crafted
  `City` meeting all FR-002/003/004 criteria (see `data-model.md` for the design). Each `Building`
  MUST have `entrances` populated with 1–2 `TilePos` values pointing to road tiles that directly
  neighbour the building footprint. Entrance rendering is deferred to a future branch.

Tests (`HardCodedCityGeneratorTest`):
- Road tile count ≥ 200
- Building tile count ≥ 50 across ≥ 5 buildings
- Intersection count ≥ 20
- All `TileType` non-`Empty` variants present at least once
- All `IntersectionT` `missingArm` variants (`N`, `S`, `E`, `W`) present
- Every road tile reachable from every other road tile via `TopologyGraph` (BFS/DFS)
- Every `Building.occupiedTiles` non-empty; each `TilePos` maps to `BuildingPart` in `city.tiles`
- Every `Building.entrances` has 1–2 elements; each element is a road tile adjacent to the building footprint

### PR-3 `[app]` — RenderFrame + ViewModel + GameLogger

**Scope**: `app` module only. Depends on PR-1 (`CityGenerator` interface). Entry-point wiring
touches `composeApp` desktopMain/androidMain — include in this PR (crosses ≤ 2 modules).

Changes:
- `RenderFrame`: new `data class(prevSnapshot, nextSnapshot, lastTickNs, tickIntervalNs)`.
- `GameViewModel`: add `val renderFrame: StateFlow<RenderFrame>`; modify `onTick()` to accept
  both `tickNs: Long` and `tickIntervalNs: Long`; add `cityGenerator: CityGenerator` constructor
  param and use it in `initialSessionState`.
- `GameLoop`: capture the monotonic nanosecond timestamp at each tick (`currentTickNs`); retain
  `prevTickNs` across loop iterations (initialised to the timestamp when `start()` is called);
  compute `tickIntervalNs = currentTickNs − prevTickNs` each tick; pass both `currentTickNs` and
  `tickIntervalNs` to `viewModel.onTick()`. No fixed-rate constant is used for this computation.
- `GameLogger`: `object GameLogger { var output: (String, String) -> Unit = { _, _ -> } ; fun log(tag, msg) }`. Set up in `Main.kt` and `MainActivity` to write to `System.err`.
- `initialSessionState()`: accept `CityGenerator`; call `generator.generate()` instead of empty city.

Tests (`RenderFrameTest`): mock two `SessionState` instances; verify `renderFrame` updates after
`onTick()`; verify `lastTickNs` reflects the passed timestamp; verify `tickIntervalNs` equals
`currentTickNs − prevTickNs` (the dynamically measured interval between consecutive ticks, not a
fixed constant).

### PR-4 `[ui]` — Full city rendering + pan/zoom

**Scope**: `composeApp` module only. Depends on PR-3.

Changes:
- `CityPalette`: `object` with all `Color` constants from FR-026.
- `ViewportTransform`: `data class(offsetX, scale)` with clamping logic.
- `CityRenderer`: `DrawScope` extension functions — one per `TileType` variant plus `drawBuilding()`.
- `GameScreen`: rewritten — `withFrameNanos` loop, gesture modifiers, tile draw loop, building draw loop.

## Complexity Tracking

No constitution violations. No complexity-tracking entries needed.
