# Feature Specification: City Rendering and Initial State

**Feature Branch**: `002-city-rendering-state`
**Created**: 2026-05-23
**Status**: Draft
**Input**: City rendering and initial state — hard-coded city stub, tile rendering, pan/zoom viewport, and 60FPS-ready rendering loop architecture.

## User Scenarios & Testing *(mandatory)*

### User Story 1 — City Appears at Game Start (Priority: P1)

A player launches the game for the first time. Within one second the full city map appears on
screen: a network of roads, intersections, roundabouts, and building clusters. The city is styled
in soft pastel tones. Roads are smooth and rounded; turn tiles curve naturally; buildings form
coherent block shapes. The player can immediately orient themselves by seeing the road layout.

**Why this priority**: Without a rendered city there is nothing to interact with. All future
features — vehicles, traffic lights, HUD — layer on top of this visual foundation. An empty or
black screen blocks every subsequent story.

**Independent Test**: Launch the desktop app. Without any interaction, verify that a city with
roads, intersections, and buildings is visible on screen within 1 second. A black or blank
canvas is a failure; any legible city layout is a pass.

**Acceptance Scenarios**:

1. **Given** the game is freshly started, **When** the main screen appears, **Then** a city
   with at least 200 road tiles, at least 50 building tiles, and at least 20 intersections is
   visible on the canvas.
2. **Given** the city is rendered, **When** a player inspects any road tile, **Then** adjacent
   road tiles of compatible types join visually without gaps, misaligned edges, or abrupt
   colour breaks.
3. **Given** the city is rendered, **When** a player inspects a building cluster, **Then** all
   tiles belonging to the same building appear as a single rounded region, not a grid of
   individual boxes.
4. **Given** the city is rendered, **When** a player inspects any turn tile, **Then** the road
   bends in a smooth curve connecting the two open sides — not a rectangular corner.
5. **Given** the city is rendered, **When** a player inspects a roundabout tile, **Then** a
   small circular reserved area is visible in the centre of the intersection.

---

### User Story 2 — Pan and Zoom Exploration (Priority: P2)

The player wants to explore different parts of the city. They drag a finger (or mouse) to pan
the viewport and use a pinch gesture on Android (or scrollwheel on desktop) to zoom in and out.
The map responds immediately with no perceptible lag. At maximum zoom the road lanes fill most
of the screen; at minimum zoom the entire city fits comfortably in view.

**Why this priority**: The city is too large to fit on screen at once at full detail. Pan and
zoom are required for any meaningful interaction with intersections or individual road segments,
which are core game mechanics in future branches.

**Independent Test**: Launch the app. Drag anywhere on the city — the map must follow the finger.
Scroll the mouse wheel (desktop) or pinch (Android) — the map must zoom centred on the gesture
point. Verify that the viewport never becomes completely blank (city always partially visible).

**Acceptance Scenarios**:

1. **Given** the city is displayed, **When** the player drags the viewport, **Then** the map
   pans smoothly in the direction of the drag with no perceptible stutter.
2. **Given** the city is displayed, **When** the player uses a pinch-close gesture (Android)
   or scrolls the wheel downward (desktop), **Then** the city zooms out, revealing more tiles.
3. **Given** the city is displayed, **When** the player uses a pinch-open gesture (Android)
   or scrolls the wheel upward (desktop), **Then** the city zooms in, enlarging visible tiles.
4. **Given** the player zooms out to the minimum level, **When** they attempt to zoom out
   further, **Then** the zoom level is clamped and the city remains fully visible on screen.
5. **Given** the player pans to the edge of the city, **When** they attempt to pan beyond the
   city boundary, **Then** the city remains partially visible and does not disappear off-screen.

---

### User Story 3 — Smooth Rendering Loop (Priority: P3)

While the city is on screen, the game loop ticks the simulation at 6–8 times per second. The
renderer draws at the display's native refresh rate (60–120 FPS). The screen never stutters,
tears, or exhibits visible frame drops during idle city display. When vehicle movement is
implemented in a future branch, the engine can be dropped into the existing rendering
architecture without redesign: the renderer already tracks the two most recent simulation
snapshots and the wall-clock time of the last tick, ready to compute interpolation.

**Why this priority**: If the rendering architecture is not designed for interpolation from the
start, retrofitting it later would require invasive changes to both the view-model and the
composable layer. The correct loop structure must be established now.

**Independent Test**: Launch the app in a development build. With the city idle and no vehicles,
observe the FPS values emitted to stderr via the shared game logger — one log entry appears per
simulation tick, reporting the number of frames rendered during that tick's interpolation window.
The developer verifies that the reported FPS is ≥ 60 sustained over the test window. Inspect the
view-model: it MUST expose the two most recent session snapshots and the nanosecond timestamp
of the most recent tick. These fields are present and populated even with an empty vehicle list.

**Acceptance Scenarios**:

1. **Given** the city is displayed and the simulation is ticking at 7 ticks/second, **When**
   the frame-rate is measured over 5 seconds, **Then** the measured frame rate is ≥ 60 FPS on
   the reference desktop machine.
2. **Given** the view-model publishes a new simulation snapshot after each tick, **When** the
   renderer reads this data, **Then** it has access to the previous snapshot, the current
   snapshot, and the wall-clock nanosecond timestamp of the current tick.
3. **Given** the rendering loop runs between ticks, **When** a frame is drawn, **Then** an
   interpolation factor α = (now − lastTickNs) / tickIntervalNs clamped to [0.0, 1.0] can be
   computed, where `tickIntervalNs` is the dynamically measured duration between the previous
   tick and the current tick (from the most recent `RenderFrame`), not a fixed constant; the
   factor is computed each frame even though it is not yet consumed.

---

### Edge Cases

- What happens when the hard-coded city generator produces a tile that has no matching
  rendering variant? (The city must only use tile types defined in `TileType`; any unexpected
  type falls back to an empty background tile with a visible error-colour fill so the gap is
  obvious during development.)
- What happens if the player zooms in so far that a single tile is larger than the screen?
  (Zoom is clamped so that no single tile exceeds roughly one-third of the smaller viewport
  dimension.)
- What happens if the player pans so that the entire city is off-screen?
  (Pan is clamped to maintain at least a 10 % overlap between the city bounding box and the
  viewport in both axes.)
- What happens on a display with refresh rate above 60 Hz (e.g., 120 Hz)? (The rendering
  loop runs at the display's native rate; more frames are produced between ticks, and α
  covers a finer range. No simulation logic changes.)
- What happens when the hard-coded city has two buildings with the same `BuildingId` occupying
  non-contiguous tile clusters? (Each contiguous cluster of tiles sharing the same `BuildingId`
  is rendered as a separate coherent region; gaps between clusters are not bridged.)

## Requirements *(mandatory)*

### Functional Requirements

**City Generator Interface**

- **FR-001**: The domain layer MUST define a `CityGenerator` interface with a single `generate()`
  method that returns a fully populated `City` (including tile grid, topology graph, and building
  registry). This interface MUST be the sole contract through which a `City` is produced at
  session start; no other code path may construct a `City` for the initial session.
- **FR-002**: A `HardCodedCityGenerator` MUST implement `CityGenerator` and always return the
  same fixed `City` containing at minimum 200 road tiles (straight and turn variants), 50
  building tiles (spread across at least 5 distinct building clusters with distinct `BuildingId`s),
  and 20 intersection tiles (a mix of `IntersectionX`, `IntersectionT`, and `Roundabout`).
  Every building in the hard-coded city MUST have a rectangular footprint (1×N, M×1, or M×N
  tiles); L-shaped or other non-rectangular footprints MUST NOT appear in the hard-coded city.
  Every building MUST have between 1 and 2 entrance tiles (`Building.entrances`, as `List<TilePos>`),
  each pointing to a road tile that directly neighbours the building footprint.
- **FR-003**: Every road tile in the hard-coded city MUST be reachable from every other road tile
  via the topology graph — there MUST be no isolated road segments or disconnected sub-networks.
- **FR-004**: The hard-coded city MUST include all tile types defined in `TileType` except
  `Empty` (i.e., it MUST contain at least one `StraightH`, `StraightV`, `TurnNE`, `TurnNW`,
  `TurnSE`, `TurnSW`, `IntersectionX`, `IntersectionT`, and `Roundabout` tile).
- **FR-005**: `CityGenerator` MUST be injected into the session initialiser in the app layer;
  swapping from `HardCodedCityGenerator` to any future `ProceduralCityGenerator` MUST require
  no changes to domain simulation code or UI rendering code.

**Rendering Loop Architecture**

- **FR-006**: `GameViewModel` MUST expose, in addition to the current `gameState`, a dedicated
  rendering signal that publishes the two most recent consecutive session snapshots
  (`prevSnapshot` and `nextSnapshot`) alongside the wall-clock nanosecond timestamp of the most
  recent tick (`lastTickNs`) and the measured tick interval in nanoseconds (`tickIntervalNs`).
  `tickIntervalNs` MUST be computed fresh for every tick as the wall-clock duration elapsed since
  the immediately preceding tick (`currentTickNs − prevTickNs`); it MUST NOT be derived from any
  fixed-rate constant. Because `GameLoop` adjusts its tick cadence in response to
  `speedMultiplier`, the value of `tickIntervalNs` varies at runtime and MUST accurately reflect
  the actual elapsed duration between the two consecutive ticks represented by `prevSnapshot` and
  `nextSnapshot`.
- **FR-007**: The canvas rendering composable MUST be driven by a `withFrameNanos` loop running
  at the display's native refresh rate, not by `collectAsState` recomposition.
- **FR-008**: Each frame of the rendering loop MUST compute an interpolation factor
  α = clamp((frameTimeNs − lastTickNs) / tickIntervalNs, 0.0, 1.0), where `tickIntervalNs`
  is the dynamically measured field from the most recent `RenderFrame` (see FR-006) — never a
  compile-time or configuration constant. This factor MUST be passed to all draw calls so that
  future vehicle-position interpolation requires only reading the factor — no architectural
  change.
- **FR-009**: City tile drawing MUST NOT depend on α (tiles are static between city-growth
  events); the α parameter flows through the draw call signature as a reserved future argument.
- **FR-010**: No simulation logic may run inside the `withFrameNanos` loop. The `GameLoop` tick
  cadence at normal speed (`speedMultiplier` = 1×) targets 6–8 ticks per real-world second;
  applying `speedMultiplier` adjusts the cadence proportionally, which is why `tickIntervalNs`
  MUST be measured dynamically per-tick (FR-006) rather than derived from a fixed-rate constant.

**City Tile Rendering**

- **FR-011**: Each tile MUST be rendered at a fixed logical size of **64 dp**, scaled uniformly
  by the current zoom level. All zoom-level calculations (FR-023) MUST treat 64 dp as the
  canonical unscaled tile dimension.
- **FR-012**: Straight road tiles (`StraightH`, `StraightV`) MUST be rendered as a rounded
  rectangle with a road-surface fill and a subtle stroke border distinct from the background.
- **FR-013**: Turn road tiles (`TurnNE`, `TurnNW`, `TurnSE`, `TurnSW`) MUST be rendered with
  a curved arc path that smoothly connects the two open cardinal sides of the tile; the tile
  MUST NOT have a rectangular road band across its diagonal.
- **FR-014**: Intersection tiles (`IntersectionX`, `IntersectionT`, `Roundabout`) MUST use the
  same road-surface fill as straight road tiles so that road lanes connect visually without
  colour breaks at intersection boundaries.
- **FR-015**: `IntersectionT` tiles MUST be rendered correctly for all four `missingArm`
  orientations (`N`, `S`, `E`, `W`); the arm on the missing side MUST be absent from the
  rendered shape.
- **FR-016**: `Roundabout` tiles MUST be rendered as an X-shaped road area with a small filled
  circular region in the centre representing the traffic island; the circle MUST be visually
  distinct from (but harmonious with) the road surface.
- **FR-017**: The `Building` domain entity MUST carry an `occupiedTiles: Set<TilePos>` field
  listing every `BuildingPart` tile that belongs to it. All building footprints MUST be
  rectangular (1×N, M×1, or M×N). The renderer iterates `city.buildings.values` and, for each
  building, draws the minimum bounding rectangle of its `occupiedTiles` as a single
  rounded-rectangle region. Individual tile boundaries within the same building MUST NOT
  be drawn.
- **FR-018**: The visual fill colour of a building region MUST vary by `BuildingType`
  (Residential, Office, ShoppingMall, MultiLevelGarage, CarDealership), using distinct but
  harmonious pastel colours from the game palette.
- **FR-019**: `Empty` tiles MUST be rendered as the background colour only; no road or building
  graphics are drawn.

**Viewport: Pan and Zoom**

- **FR-020**: The viewport MUST support one-finger drag (Android) or left-mouse-button drag
  (desktop) to pan the city map.
- **FR-021**: The viewport MUST support two-finger pinch (Android) to zoom in and out; the zoom
  origin MUST be the midpoint of the two fingers.
- **FR-022**: The viewport MUST support mouse scrollwheel (desktop) to zoom in and out; the
  zoom origin MUST be the current pointer position.
- **FR-023**: The minimum zoom level MUST ensure the entire hard-coded city fits within the
  viewport with a small margin; the maximum zoom level MUST ensure a single tile is no larger
  than approximately one-third of the shorter viewport dimension.
- **FR-024**: Pan MUST be clamped so the city bounding box always overlaps the viewport by at
  least 10 % of the city width or height in both axes.
- **FR-025**: Pan and zoom state MUST be maintained in the UI layer and MUST NOT affect any
  domain or app-layer state.
- **FR-025a**: On first render, the viewport MUST be initialised to the minimum zoom level with
  the camera centered on the geometric bounding-box center of all city tiles, so the entire
  city is immediately visible without any player interaction.

**Visual Design — Colour Palette**

- **FR-026**: The game MUST use the following pastel colour palette consistently:
  - **Background / empty tiles**: warm off-white (`#F5F2EB`)
  - **Road surface**: soft warm-grey (`#DDD8CF`)
  - **Road border stroke**: slightly darker warm-grey (`#C4BFB6`)
  - **Roundabout island**: muted sage green (`#B8CABA`)
  - **Residential buildings**: soft coral/rose (`#E8A090`)
  - **Office buildings**: dusty slate-blue (`#8FAFC4`)
  - **Shopping mall buildings**: warm amber (`#E8C07A`)
  - **Multi-level garage buildings**: light taupe (`#C4B8A8`)
  - **Car dealership buildings**: pale lavender (`#B8A8C8`)
- **FR-027**: All rendered shapes (road tiles, buildings, roundabout island) MUST use rounded
  corners with a corner radius proportional to the tile size; sharp 90° corners MUST NOT appear
  anywhere in the city render.
- **FR-028**: Building regions MUST cast a subtle drop shadow (offset diagonally, low opacity)
  to give them visual depth relative to the road surface, consistent with the Mini Motorways
  reference aesthetic.

### Key Entities

- **CityGenerator**: Domain interface — single `generate()` method returning a `City`. The only
  gateway through which a session's initial city is constructed.
- **HardCodedCityGenerator**: Concrete domain implementation of `CityGenerator` — always
  returns the same fixed city meeting the minimum tile-count requirements. Each `Building` in
  the returned city MUST have its `occupiedTiles` populated with the correct `TilePos` values,
  and its `entrances` populated with 1–2 neighbouring road `TilePos` values. Entrance rendering
  is out of scope for this branch; the entrances field is populated for correctness only.
- **RenderFrame**: App-layer data structure holding the two most recent consecutive session
  snapshots (`prevSnapshot`, `nextSnapshot`), the nanosecond wall-clock timestamp of the latest
  tick (`lastTickNs`), and the measured tick interval in nanoseconds (`tickIntervalNs`).
  `tickIntervalNs` is the actual wall-clock duration between the previous tick and the current
  tick, computed dynamically each tick as `currentTickNs − prevTickNs` — not a fixed constant.
  Published by `GameViewModel` for the rendering loop.
- **ViewportTransform**: UI-layer value holding the current pan offset and zoom scale. Derived
  exclusively from gesture input; never stored in domain or app layer.
- **CityPalette**: UI-layer constants object defining all colour values listed in FR-026.
- **BuildingRegion**: Derived at render time from `building.occupiedTiles` — the minimum
  bounding rectangle that encompasses all tiles in a building's footprint; used to draw the
  unified building visual with a single rounded-rectangle shape.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The city is fully visible on screen within 1 second of the game process starting,
  measured from process launch to first fully-painted frame on the reference desktop machine.
- **SC-002**: City rendering achieves ≥ 60 FPS sustained over a 10-second window on the
  reference desktop machine with the hard-coded city and no vehicles active. Verified by the
  developer by observing FPS values emitted to stderr via the shared game logger — one log
  entry per simulation tick reports the frame count rendered during that tick's interpolation
  window, making the output human-readable at the tick cadence (≈ 7 lines/second); this
  criterion is not covered by automated tests.
- **SC-003**: Pan and zoom gestures respond within a single display frame (≤ 16 ms at 60 Hz)
  with no perceptible lag between gesture input and viewport movement.
- **SC-004**: All 9 distinct road/intersection tile types are visually distinguishable without
  labelling when a playtester views a static screenshot of the city.
- **SC-005**: Adjacent straight road tiles and compatible intersection tiles connect visually
  without gaps, colour breaks, or misaligned borders, verified by visual inspection of the
  hard-coded city at default zoom.
- **SC-006**: A building spanning 3 or more tiles renders as a single rounded region with no
  visible tile seams inside the region.
- **SC-007**: When vehicle movement is implemented in the subsequent branch, the engineer can
  insert linear position interpolation using the `α` factor exposed by the rendering loop
  without modifying `GameLoop`, `SimulationEngine`, or any domain data class.
- **SC-008**: The `RenderFrame` data structure is populated with both snapshots and the tick
  timestamp after every simulation tick, verifiable by unit test or debug log output.

## Clarifications

### Session 2026-05-24

- Architecture decision rebased from `001-core-game-spec`: `Building.entrances` is `List<TilePos>` (entrance tiles, not entrance cells). `HardCodedCityGenerator` MUST now populate `entrances` with 1–2 road `TilePos` values per building that directly neighbour the building footprint. Rendering of entrances is out of scope for this branch.

### Session 2026-05-23

- Q: How should building tile membership (TilePos → BuildingId mapping) be recorded in the domain model? → A: Add `val occupiedTiles: Set<TilePos>` to the `Building` entity; the building owns its tile footprint. The renderer iterates `city.buildings.values` and draws each building's `occupiedTiles` set as a unified region — no city-level TilePos→BuildingId map is required.
- Q: What should the viewport show when the game first loads? → A: Minimum zoom (entire city fits within the viewport with a small margin), centered on the city's geometric bounding-box center.
- Q: For buildings with non-rectangular footprints, what shape outlines the rendered region? → A: Always use the minimum bounding rectangle. The hard-coded city MUST only use rectangular building footprints (1×N, M×1, or M×N blocks) so bounding-rectangle rendering is always exact. Non-rectangular footprints and polygon-union rendering are deferred to future branches.
- Q: What is the base logical tile size in density-independent units (FR-011)? → A: 64 dp. All zoom-level calculations treat 64 dp as the canonical unscaled tile dimension.
- Q: What corner radius proportion should be used for rounded shapes (FR-027)? → A: Implementation-defined constant — not a spec concern. The spec mandates rounded corners that scale with tile size; the exact proportion is a named constant in code, freely adjustable without a spec change.
- Q: How should the ≥60 FPS requirement (SC-002) be verified, and what logging mechanism supports it? → A: Developer-verified only (no automated test). One log entry is emitted per simulation tick (not per frame) via the shared game logger, reporting the FPS measured over that tick's interpolation window (frames rendered ÷ tick duration). This produces a readable stream at ≈ 7 lines/second rather than ≈ 60+ lines/second of raw frame timestamps. The logger is a cross-cutting utility available to all future branches.
- Q: Should `tickIntervalNs` in `RenderFrame` be a fixed constant derived from `NORMAL_TICKS_PER_SEC` or measured dynamically? → A: Dynamically measured. `GameLoop` captures the wall-clock timestamp at each tick and computes `tickIntervalNs = currentTickNs − prevTickNs`. The value is stored in `RenderFrame` and changes whenever `speedMultiplier` alters the tick cadence. No fixed-rate constant may be used for interpolation; doing so would produce incorrect α values whenever the game runs at a speed other than 1×.

## Assumptions

- The hard-coded city is the only city in this branch; procedural generation is explicitly
  deferred to a future branch. The `CityGenerator` interface is the extension point for that
  future work.
- City growth (adding tiles at night) is not implemented in this branch; the `City` object is
  static for the duration of a session.
- Vehicles, traffic lights, HUD overlays, and the upgrade panel are not rendered in this
  branch; only the tile grid and building regions are drawn.
- Building entrances (`Building.entrances`) are populated by `HardCodedCityGenerator` for
  domain correctness but are not rendered in this branch; entrance rendering is deferred to a
  future branch.
- The hard-coded city is designed by hand (in code) to be visually representative and
  well-connected, not procedurally generated or loaded from a file.
- The reference desktop machine is a mid-range development machine capable of running Compose
  Desktop at 60 FPS for typical UI workloads; no GPU-specific optimisations are required.
- Platform-specific gesture handling (Android `PointerInputScope` for pinch, desktop
  scrollwheel via `onPointerEvent`) is handled in platform-conditional composable code or
  through Compose Multiplatform's shared pointer-input API; the rendering logic itself is
  shared.
- The `withFrameNanos` rendering loop is implemented in the shared `commonMain` composable
  layer; no platform-specific rendering code is required.
- The colour palette defined in FR-026 is fixed for this branch; theming or colour-scheme
  switching is out of scope.
- Drop shadows on buildings (FR-028) are rendered via canvas operations (e.g., drawing a
  slightly offset, semi-transparent copy of the building region); no external shadow-rendering
  library is used.
- Zoom and pan state are lost when the app is closed or the composable leaves the composition;
  session persistence of viewport position is out of scope for this branch.
- A shared game logger that writes to stderr is introduced in this branch as a cross-cutting
  utility; per-tick FPS output from the rendering loop is its first consumer. All future branches
  may use the same component for diagnostic output.
