# Contract: CityGenerator

**Layer**: `domain`  
**Package**: `syncro.domain.city`  
**Branch**: `002-city-rendering-state`

## Interface Definition

```kotlin
interface CityGenerator {
    fun generate(): City
}
```

## Behavioural Contract

| Guarantee | Description |
|-----------|-------------|
| **Determinism** | `generate()` MUST return an equivalent `City` on every call (same tiles, same topology, same buildings). |
| **Completeness** | The returned `City` MUST contain tiles, a fully constructed `TopologyGraph`, and a non-empty `buildings` map (for any real generator). |
| **Connectivity** | Every road tile in the returned `City` MUST be reachable from every other road tile via the `TopologyGraph`. |
| **Building consistency** | Every `Building.occupiedTiles` entry MUST correspond to a `BuildingPart` tile in `city.tiles`. Every `Building.entrances` entry MUST be a `TilePos` of a road tile that directly neighbours the building footprint; each building MUST have 1–2 entrance tiles. |
| **No side effects** | `generate()` MUST NOT mutate external state, write to files, or read from the network. |
| **No clock/random dependency** | `generate()` MUST NOT call `GameClock` or `Random`; it is a pure constructor function. |

## Known Implementations

| Class | Location | Purpose |
|-------|----------|---------|
| `HardCodedCityGenerator` | `domain/city/HardCodedCityGenerator.kt` | Fixed hand-authored city for this branch |

## Extension Point

Future implementations (e.g., `ProceduralCityGenerator`) MUST satisfy the same behavioural contract. Swapping implementations requires only changing the constructor injection site in `Main.kt` / `MainActivity` — zero changes to domain simulation or UI rendering code (FR-005).

## Injection Site

```kotlin
// composeApp/src/desktopMain/kotlin/syncro/Main.kt
val cityGenerator: CityGenerator = HardCodedCityGenerator()
val initialSession = initialSessionState(config, cityGenerator)
val viewModel = GameViewModel(engine, cityGenerator, initialSession, scope)
```
