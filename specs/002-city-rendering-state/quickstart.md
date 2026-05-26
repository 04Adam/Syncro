# Quickstart: City Rendering and Initial State

**Branch**: `002-city-rendering-state`

## PR Merge Order

PRs MUST merge in this order — each unblocks the next:

```
PR-1 [domain]  Building.occupiedTiles + CityGenerator interface
  ↓
PR-2 [domain]  HardCodedCityGenerator + tests           (can start in parallel with PR-3)
PR-3 [app]     RenderFrame + GameViewModel + GameLogger  (depends on PR-1 only)
  ↓
PR-4 [ui]      CityPalette + ViewportTransform + CityRenderer + GameScreen
```

## Run the App

```bash
./gradlew :composeApp:run
```

A desktop window should open showing the city within 1 second. No player interaction needed.

## Run All Tests

```bash
./gradlew check                # all modules
./gradlew :domain:check        # HardCodedCityGeneratorTest (tile counts, connectivity)
./gradlew :app:check           # RenderFrameTest (snapshot sequencing, α clamp)
```

## Verify 60 FPS (SC-002)

1. Launch with `./gradlew :composeApp:run`.
2. Observe stderr output — each frame logs a line like `[Render] frame 123456789 α=0.421`.
3. Count lines per second or check timestamp deltas — should be ≥ 60 lines/sec on the reference machine.

## Key Files at a Glance

| File | What to edit | PR |
|------|--------------|----|
| `domain/city/Building.kt` | Add `occupiedTiles` field + init guard | PR-1 |
| `domain/city/CityGenerator.kt` | Create interface | PR-1 |
| `domain/city/HardCodedCityGenerator.kt` | Implement city stub | PR-2 |
| `domain/commonTest/.../HardCodedCityGeneratorTest.kt` | Tile count + BFS connectivity tests | PR-2 |
| `app/game/RenderFrame.kt` | Create data class | PR-3 |
| `app/game/GameViewModel.kt` | Add `renderFrame` + inject `CityGenerator` | PR-3 |
| `app/game/GameLoop.kt` | Pass `tickNs` to `onTick` | PR-3 |
| `app/util/GameLogger.kt` | Create logger singleton | PR-3 |
| `composeApp/desktopMain/Main.kt` | Wire `CityGenerator` + `GameLogger` | PR-3 |
| `composeApp/androidMain/MainActivity.kt` | Wire `CityGenerator` + `GameLogger` | PR-3 |
| `ui/game/CityPalette.kt` | Colour constants | PR-4 |
| `ui/game/ViewportTransform.kt` | Pan/zoom state data class + clamp logic | PR-4 |
| `ui/game/CityRenderer.kt` | `DrawScope` extension per tile type | PR-4 |
| `ui/game/GameScreen.kt` | `withFrameNanos` loop + gesture modifiers | PR-4 |

## Constants to Know

| Constant | Value | Location |
|----------|-------|----------|
| `TILE_SIZE_DP` | `64f` | `CityRenderer.kt` |
| `NORMAL_TICKS_PER_SEC` | `7` | `GameLoop.kt` (tick scheduler target at 1× speed) |
| `tickIntervalNs` | Measured per tick: `currentTickNs − prevTickNs` | `GameLoop.kt` → `RenderFrame` |
| Pan clamp overlap | 10% of city dimension | `ViewportTransform` clamping |
| Max zoom (single tile) | ~⅓ of shorter viewport side | `ViewportTransform` clamping |

## Acceptance Test Checklist (manual)

- [ ] City visible within 1 second of cold launch (SC-001)
- [ ] ≥ 200 road tiles, ≥ 50 building tiles, ≥ 20 intersections visible (FR-002)
- [ ] All 9 road/intersection tile types visually distinguishable (SC-004)
- [ ] Adjacent road tiles connect without gaps or colour breaks (SC-005)
- [ ] Turn tiles show a smooth curve, not a rectangular diagonal band (FR-013)
- [ ] Roundabout shows a circular island in its centre (FR-016)
- [ ] Buildings spanning ≥ 3 tiles render as a single rounded region (SC-006)
- [ ] Drag pans the map; map stays partially visible at edges (FR-020, FR-024)
- [ ] Scroll wheel (desktop) zooms centred on pointer (FR-022)
- [ ] Pinch gesture (Android) zooms centred on midpoint (FR-021)
- [ ] Frame-time lines visible on stderr during idle display (SC-002 observation)
- [ ] `RenderFrame.prevSnapshot` ≠ `nextSnapshot` after first tick (SC-008)
