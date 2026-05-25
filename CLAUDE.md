# syncro Development Guidelines

Auto-generated from all feature plans. Last updated: 2026-05-25

## Active Technologies
- Local filesystem — single JSON session file via kotlinx.serialization; (001-core-game-spec)
- N/A — city is static in-memory for the duration of the session (002-city-rendering-state)
- Kotlin 2.3, JRE 26 + kotlinx.coroutines, kotlinx.serialization (both already in project) (004-day-night-cycle)
- N/A for this branch (no new persistence) (004-day-night-cycle)
- N/A — no new persistence; `VehicleState.Moving` gains new fields with `= 0` / (005-ns-vehicle-movement)

- Kotlin 2.3, JRE 26 + Compose Multiplatform (latest stable), kotlinx.coroutines, kotlinx.serialization (001-core-game-spec)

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
specs/001-core-game-spec/                      # design docs for this feature
```

## Commands

```bash
./gradlew check                          # run all tests
./gradlew :domain:check                  # domain unit tests only
./gradlew :app:check                     # app integration tests only
./gradlew :composeApp:run                # launch desktop app
./gradlew :composeApp:assembleDebug      # build Android APK
./gradlew detekt                         # lint
./gradlew clean                          # clean build outputs
```

## Code Style

- Sealed classes/interfaces for all ADTs (VehicleState, SignalTier, TrafficEvent, etc.)
- Immutable data classes everywhere in domain; mutable state only in app-layer ViewModels
- Coroutines + StateFlow/SharedFlow — no raw threads or java.util.concurrent
- GameClock and Random injected as interfaces in domain for deterministic tests
- Layer tags in PR titles: [domain], [app], [ui]
- Constitution Check section required in every PR description

## Recent Changes
- 005-ns-vehicle-movement: Added Kotlin 2.3, JRE 26 + Compose Multiplatform (latest stable), kotlinx.coroutines, kotlinx.serialization
- 004-day-night-cycle: DayPhase extensions (EARLY_MORNING, AFTERNOON, LATE_EVENING), GameTourPhase sealed class (DaySimulation, NightUpgrade), GaussianSpatialMap for destination weighting, VehicleDestinationSelector with evening-bias, VehicleDepartureScheduler with Bernoulli trials per phase, CityExpansion + City.revealExpansion(), CityGenerator.generateExpansion() default method, NoOpCityExpansionGenerator, DayCycleOrchestrator (phase tracking, midnight force-park, endNight, floor/ceil vehicle distribution across CarDealerships), all in domain/ and app/
- 003-road-topology-graph: TopologyGraph with multi-target Dijkstra, TileLocation, building entrance/exit maps, corrected turn-tile cell counts, all in domain/ only

<!-- MANUAL ADDITIONS START -->
<!-- MANUAL ADDITIONS END -->
