# syncro Development Guidelines

Auto-generated from all feature plans. Last updated: 2026-05-24

## Active Technologies
- Local filesystem — single JSON session file via kotlinx.serialization; (001-core-game-spec)
- N/A — city is static in-memory for the duration of the session (002-city-rendering-state)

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
- 002-city-rendering-state: Added Kotlin 2.3, JRE 26 + Compose Multiplatform (latest stable), kotlinx.coroutines
- 001-core-game-spec: Added Kotlin 2.3, JRE 26 + Compose Multiplatform (latest stable), kotlinx.coroutines,
- 001-core-game-spec: Skeleton branch — domain data structures, topology graph, NS simulation model, signal automation tier (ManualControl → FixedTime → InductiveLoop → Camera), roundabout single-phase model

<!-- MANUAL ADDITIONS START -->
<!-- MANUAL ADDITIONS END -->
