package syncro.app.game

import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.CityEvolution
import syncro.domain.city.CityGenerator
import syncro.domain.city.EdgeId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DayCycleOrchestratorTest {

    private val config = BalanceConfig()
    private val testCity = HardCodedCityGenerator().generate(Random(0L))

    private fun timeAt(hour: Int) = GameTime(
        day = 1,
        tick = 0,
        hourOfDay = hour.toFloat(),
        phase = DayPhase.of(hour),
    )

    private fun orchestrator(scope: kotlinx.coroutines.CoroutineScope, seed: Long = 0L) =
        DayCycleOrchestrator(
            cityGenerator = HardCodedCityGenerator(),
            logger = NoOpGameLogger,
            scope = scope,
            config = config,
            cityGenRandom = Random(seed),
            orchestratorRandom = Random(seed),
            initialCity = testCity,
        )

    // ── Phase-sequence tests (T023) ───────────────────────────────────────────

    @Test
    fun `phase sequence advances through all 7 daytime phases in order`() = runTest {
        val orch = orchestrator(this)

        assertEquals(DayPhase.EARLY_MORNING, orch.currentPhase)

        orch.onTick(timeAt(7), emptyList())
        assertEquals(DayPhase.MORNING_RUSH, orch.currentPhase)

        orch.onTick(timeAt(9), emptyList())
        assertEquals(DayPhase.MIDDAY, orch.currentPhase)

        orch.onTick(timeAt(14), emptyList())
        assertEquals(DayPhase.MIDDAY_RUSH, orch.currentPhase)

        orch.onTick(timeAt(16), emptyList())
        assertEquals(DayPhase.AFTERNOON, orch.currentPhase)

        orch.onTick(timeAt(17), emptyList())
        assertEquals(DayPhase.EVENING_RUSH, orch.currentPhase)

        orch.onTick(timeAt(21), emptyList())
        assertEquals(DayPhase.LATE_EVENING, orch.currentPhase)
    }

    @Test
    fun `each phase boundary fires exactly one phase transition`() = runTest {
        val orch = orchestrator(this)

        val boundaries = listOf(
            7  to DayPhase.MORNING_RUSH,
            9  to DayPhase.MIDDAY,
            14 to DayPhase.MIDDAY_RUSH,
            16 to DayPhase.AFTERNOON,
            17 to DayPhase.EVENING_RUSH,
            21 to DayPhase.LATE_EVENING,
        )

        for ((hour, expectedPhase) in boundaries) {
            val before = orch.currentPhase

            orch.onTick(timeAt(hour), emptyList())
            val after = orch.currentPhase

            assertEquals(expectedPhase, after, "Expected transition to $expectedPhase at hour $hour")
            assertTrue(before != after, "Expected phase change at hour $hour")

            orch.onTick(timeAt(hour), emptyList())
            assertEquals(after, orch.currentPhase, "Unexpected extra transition at hour $hour")
        }
    }

    @Test
    fun `rush phases have departure probability at least 3x MIDDAY`() {
        val params = config.departureParamsByPhase
        val middayP = params.getValue(DayPhase.MIDDAY).departureProbabilityPerBuilding

        val rushPhases = listOf(DayPhase.MORNING_RUSH, DayPhase.MIDDAY_RUSH, DayPhase.EVENING_RUSH)
        for (phase in rushPhases) {
            val rushP = params.getValue(phase).departureProbabilityPerBuilding
            assertTrue(
                rushP >= 3f * middayP,
                "Expected $phase ($rushP) >= 3x MIDDAY ($middayP)",
            )
        }
    }

    @Test
    fun `LATE_EVENING departure probability is exactly 0_0f`() {
        val p = config.departureParamsByPhase
            .getValue(DayPhase.LATE_EVENING)
            .departureProbabilityPerBuilding
        assertEquals(0.0f, p)
    }

    // ── T035: Night-cycle tests ───────────────────────────────────────────────

    @Test
    fun `onTick during NIGHT is a no-op`() = runTest {
        val orch = orchestrator(this)

        orch.onTick(timeAt(21), emptyList())
        orch.onTick(timeAt(0), emptyList())   // midnight → NIGHT
        assertEquals(DayPhase.NIGHT, orch.currentPhase)

        val result = orch.onTick(timeAt(1), emptyList())

        assertEquals(DayPhase.NIGHT, orch.currentPhase, "phase must not change during mid-NIGHT ticks")
        assertTrue(result.vehiclesToCreate.isEmpty(), "NIGHT tick must produce no vehicles")
        assertTrue(result.vehiclesToPark.isEmpty(),   "NIGHT tick must park no vehicles")
    }

    @Test
    fun `endNight returns false when not in NIGHT phase`() = runTest {
        val orch = orchestrator(this)
        assertFalse(orch.endNight(), "endNight must return false during EARLY_MORNING")

        orch.onTick(timeAt(21), emptyList())
        assertFalse(orch.endNight(), "endNight must return false during LATE_EVENING")
    }

    @Test
    fun `auto-endNight fires when clock crosses into EARLY_MORNING`() = runTest {
        val orch = orchestrator(this)
        orch.onTick(timeAt(6), emptyList())   // drain Day 1
        orch.onTick(timeAt(21), emptyList())  // LATE_EVENING
        orch.onTick(timeAt(0), emptyList())   // midnight → NIGHT
        assertEquals(DayPhase.NIGHT, orch.currentPhase)

        val result = orch.onTick(timeAt(6), emptyList())  // dawn → auto-endNight

        assertEquals(DayPhase.EARLY_MORNING, orch.currentPhase)
        assertTrue(result.vehiclesToCreate.isNotEmpty(), "auto-endNight must produce morning vehicles")
        assertTrue(result.vehiclesToPark.isEmpty())
    }

    @Test
    fun `mid-NIGHT ticks produce no vehicles or parks`() = runTest {
        val orch = orchestrator(this)
        orch.onTick(timeAt(6), emptyList())   // drain Day 1
        orch.onTick(timeAt(21), emptyList())  // LATE_EVENING
        orch.onTick(timeAt(0), emptyList())   // midnight → NIGHT

        for (hour in 1..5) {
            val result = orch.onTick(timeAt(hour), emptyList())
            assertTrue(result.vehiclesToCreate.isEmpty(), "hour $hour must produce no vehicles")
            assertTrue(result.vehiclesToPark.isEmpty(),   "hour $hour must park no vehicles")
            assertEquals(DayPhase.NIGHT, orch.currentPhase, "phase must stay NIGHT at hour $hour")
        }
    }

    @Test
    fun `Day 1 initialization creates exactly vehicleCountBase vehicles`() = runTest {
        val orch = orchestrator(this)
        val expected = config.vehicleCountBase.roundToInt()

        // First DaySimulation tick drains initial vehicles
        val result = orch.onTick(timeAt(6), emptyList())
        assertEquals(expected, result.vehiclesToCreate.size,
            "Day 1 must create exactly $expected vehicles")
        assertTrue(result.vehiclesToCreate.all { it.state is VehicleState.Parked },
            "All Day 1 vehicles must start Parked")
    }

    @Test
    fun `Day 1 vehicles are distributed with floor-ceil split across CarDealership buildings`() = runTest {
        val orch = orchestrator(this)
        val result = orch.onTick(timeAt(6), emptyList())

        val city = testCity
        val dealerships = city.buildings.values.filter { it.type == BuildingType.CarDealership }

        val n = config.vehicleCountBase.roundToInt()   // 20
        val m = dealerships.size                       // 3
        val floorCount = n / m                         // 6
        val ceilCount  = floorCount + 1                // 7

        val countByBuilding = result.vehiclesToCreate
            .map { (it.state as VehicleState.Parked).buildingId }
            .groupingBy { it }
            .eachCount()

        assertEquals(n, result.vehiclesToCreate.size, "Total vehicle count must equal $n")
        for (d in dealerships) {
            val count = countByBuilding[d.id] ?: 0
            assertTrue(count == floorCount || count == ceilCount,
                "Dealership ${d.id} must have $floorCount or $ceilCount vehicles, got $count")
        }
    }

    @Test
    fun `endNight vehicle count is within formula range for day 2`() = runTest {
        val orch = orchestrator(this, seed = 99L)

        // Drain Day 1 vehicles
        orch.onTick(timeAt(6), emptyList())

        // Advance to midnight
        orch.onTick(timeAt(21), emptyList())
        orch.onTick(timeAt(0), emptyList())
        assertTrue(orch.endNight())
        assertEquals(DayPhase.EARLY_MORNING, orch.currentPhase)

        val result = orch.onTick(timeAt(6), emptyList())
        val count = result.vehiclesToCreate.size

        // Day 2: base = vehicleCountBase + vehicleCountGrowthPerDay * 2
        val day2Base = config.vehicleCountBase + config.vehicleCountGrowthPerDay * 2  // 30f
        val minCount = (day2Base * (1f - config.vehicleCountRngVariance)).roundToInt()
        val maxCount = (day2Base * (1f + config.vehicleCountRngVariance)).roundToInt()

        assertTrue(count in minCount..maxCount,
            "Day 2 vehicle count $count must be in [$minCount, $maxCount]")
    }

    @Test
    fun `force-park collects in-transit vehicles at midnight crossing`() = runTest {
        val orch = orchestrator(this)
        orch.onTick(timeAt(6), emptyList())  // drain Day 1

        val movingCell = CellPos(EdgeId("test-edge"), 0)
        val movingVehicle = Vehicle(
            id                 = VehicleId("moving-v1"),
            homeBuilding       = BuildingId("home"),
            currentDestination = movingCell,
            state              = VehicleState.Moving(movingCell, remainingRoute = listOf(EdgeId("test-edge")), wholeRoute = listOf(EdgeId("test-edge")), scheduledPerfectTravelTicks = 0),
        )
        val parkedVehicle = Vehicle(
            id                 = VehicleId("parked-v2"),
            homeBuilding       = BuildingId("home"),
            currentDestination = movingCell,
            state              = VehicleState.Parked(BuildingId("some-building"), 0),
        )

        orch.onTick(timeAt(21), emptyList())  // LATE_EVENING

        val result = orch.onTick(timeAt(0), listOf(movingVehicle, parkedVehicle))

        assertEquals(DayPhase.NIGHT, orch.currentPhase)
        assertTrue(movingVehicle.id in result.vehiclesToPark,
            "Moving vehicle must be force-parked at midnight")
        assertFalse(parkedVehicle.id in result.vehiclesToPark,
            "Parked vehicle must NOT be included in force-park list")
    }

    @Test
    fun `generateEvolution is called exactly once per night cycle`() = runTest {
        val spy = SpyCityGenerator(HardCodedCityGenerator())
        val orch = DayCycleOrchestrator(
            cityGenerator = spy,
            logger = NoOpGameLogger,
            scope = this,
            config = config,
            cityGenRandom = Random(0),
            orchestratorRandom = Random(0),
            initialCity = testCity,
        )
        orch.onTick(timeAt(6), emptyList())  // drain Day 1

        assertEquals(0, spy.evolutionCallCount, "generateEvolution must not be called outside night")

        orch.onTick(timeAt(21), emptyList())
        orch.onTick(timeAt(0), emptyList())  // midnight crossing — generateEvolution called here

        assertEquals(1, spy.evolutionCallCount, "generateEvolution must be called exactly once at midnight")

        orch.endNight()
        assertEquals(1, spy.evolutionCallCount, "endNight must not call generateEvolution")
    }

    @Test
    fun `no CarDealership buildings logs NoDealershipBuildingsWarning and creates zero vehicles`() = runTest {
        val log = CapturingLogger()
        val orch = DayCycleOrchestrator(
            cityGenerator = NoDealershipGenerator(),
            logger = log,
            scope = this,
            config = config,
            cityGenRandom = Random(0),
            orchestratorRandom = Random(0),
            initialCity = NoDealershipGenerator().generate(Random(0)),
        )
        assertTrue(log.events.any { it is GameLogEvent.NoDealershipBuildingsWarning },
            "Expected NoDealershipBuildingsWarning during Day 1 init")

        val day1 = orch.onTick(timeAt(6), emptyList())
        assertTrue(day1.vehiclesToCreate.isEmpty(), "No vehicles when no CarDealership buildings")

        // Also fires in endNight
        log.events.clear()
        orch.onTick(timeAt(21), emptyList())
        orch.onTick(timeAt(0), emptyList())
        orch.endNight()
        assertTrue(log.events.any { it is GameLogEvent.NoDealershipBuildingsWarning },
            "Expected NoDealershipBuildingsWarning during endNight")
    }

    @Test
    fun `VehiclesCreated is logged at Day 1 init and after endNight`() = runTest {
        val log = CapturingLogger()
        val orch = DayCycleOrchestrator(
            cityGenerator = HardCodedCityGenerator(),
            logger = log,
            scope = this,
            config = config,
            cityGenRandom = Random(0),
            orchestratorRandom = Random(0),
            initialCity = testCity,
        )
        val day1Event = log.events.filterIsInstance<GameLogEvent.VehiclesCreated>().single()
        assertEquals(config.vehicleCountBase.roundToInt(), day1Event.count)
        assertEquals(1, day1Event.day)

        log.events.clear()
        orch.onTick(timeAt(6), emptyList())   // drain Day 1
        orch.onTick(timeAt(21), emptyList())
        orch.onTick(timeAt(0), emptyList())   // midnight
        orch.endNight()

        val day2Event = log.events.filterIsInstance<GameLogEvent.VehiclesCreated>().single()
        assertEquals(2, day2Event.day)
        assertTrue(day2Event.count > 0)
    }

    @Test
    fun `no Residential buildings logs NoResidentialBuildingsWarning and creates zero vehicles`() = runTest {
        val log = CapturingLogger()
        val orch = DayCycleOrchestrator(
            cityGenerator = NoResidentialGenerator(),
            logger = log,
            scope = this,
            config = config,
            cityGenRandom = Random(0),
            orchestratorRandom = Random(0),
            initialCity = NoResidentialGenerator().generate(Random(0)),
        )
        assertTrue(log.events.any { it is GameLogEvent.NoResidentialBuildingsWarning },
            "Expected NoResidentialBuildingsWarning during Day 1 init")

        val day1 = orch.onTick(timeAt(6), emptyList())
        assertTrue(day1.vehiclesToCreate.isEmpty(), "No vehicles when no Residential buildings")
    }
}

// ── Test doubles ─────────────────────────────────────────────────────────────

private class CapturingLogger : GameLogger {
    val events = mutableListOf<GameLogEvent>()
    override fun log(event: GameLogEvent) { events.add(event) }
}

private class SpyCityGenerator(private val delegate: CityGenerator) : CityGenerator by delegate {
    var evolutionCallCount = 0
    override fun generateEvolution(current: City, random: Random): CityEvolution {
        evolutionCallCount++
        return CityEvolution.empty()
    }
}

/** A city with Residential buildings but no CarDealership. */
private class NoDealershipGenerator : CityGenerator {
    override fun generate(random: Random): City {
        val tiles = mapOf(TilePos(0, 0) to TileType.StraightH)
        val buildings = mapOf(
            BuildingId("res1") to Building(
                id                = BuildingId("res1"),
                type              = BuildingType.Residential,
                entrances         = emptyList(),
                occupiedTiles     = setOf(TilePos(0, 0)),
            ),
        )
        return City.create(tiles, buildings, 1)
    }
}

/** A city with a CarDealership but no Residential buildings. */
private class NoResidentialGenerator : CityGenerator {
    override fun generate(random: Random): City {
        val tiles = mapOf(TilePos(0, 0) to TileType.StraightH)
        val buildings = mapOf(
            BuildingId("dealer1") to Building(
                id                = BuildingId("dealer1"),
                type              = BuildingType.CarDealership,
                entrances         = emptyList(),
                occupiedTiles     = setOf(TilePos(0, 0)),
            ),
        )
        return City.create(tiles, buildings, 1)
    }
}
