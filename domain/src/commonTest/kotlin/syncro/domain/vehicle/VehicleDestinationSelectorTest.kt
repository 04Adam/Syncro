package syncro.domain.vehicle

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GaussianSpatialMap
import syncro.domain.simulation.SelectionFailureReason

class VehicleDestinationSelectorTest {

    // 40x40 grid: center=(19.5,19.5), cityRadius=20, sigma=20*(20/50)=8.0
    private val tiles: Map<TilePos, TileType> =
        (0 until 40).flatMap { c -> (0 until 40).map { r -> TilePos(c, r) to TileType.StraightH } }.toMap()

    private val originId       = BuildingId("origin-residential")
    private val centralOfficeId   = BuildingId("central-office")
    private val peripheralOfficeId = BuildingId("peripheral-office")
    private val garageId       = BuildingId("garage")
    private val mallId         = BuildingId("mall")
    private val dealershipId   = BuildingId("dealership")
    private val vehicleId      = VehicleId("v1")

    private fun building(id: BuildingId, type: BuildingType, col: Int, row: Int) =
        Building(id, type, 0, emptyList(), setOf(TilePos(col, row)))

    // Buildings: origin near center; central Office near center; peripheral Office at far corner
    private val buildings = mapOf(
        originId          to building(originId,          BuildingType.Residential,    20, 20),
        centralOfficeId   to building(centralOfficeId,   BuildingType.Office,         21, 21),
        peripheralOfficeId to building(peripheralOfficeId, BuildingType.Office,        0,  0),
        garageId          to building(garageId,          BuildingType.MultiLevelGarage, 22, 20),
        mallId            to building(mallId,            BuildingType.ShoppingMall,   20, 22),
        dealershipId      to building(dealershipId,      BuildingType.CarDealership,  18, 18),
    )

    private val config       = BalanceConfig()
    private val gaussianMap  = GaussianSpatialMap.compute(tiles, config)
    private val rushWeights  = config.typeWeightsByPhase.getValue(DayPhase.MORNING_RUSH)

    @Test
    fun `office buildings collectively receive plurality of 1000 MORNING_RUSH selections`() {
        val selector = VehicleDestinationSelector(NoOpCapturingLogger(), Random(42))
        val counts = mutableMapOf<BuildingId, Int>()

        repeat(1000) {
            val chosen = selector.select(vehicleId, originId, DayPhase.MORNING_RUSH, buildings, rushWeights, gaussianMap)
            if (chosen != null) counts[chosen] = (counts[chosen] ?: 0) + 1
        }

        val officeTotal = (counts[centralOfficeId] ?: 0) + (counts[peripheralOfficeId] ?: 0)
        assertTrue(officeTotal > (counts[garageId] ?: 0), "Office should exceed MultiLevelGarage")
        assertTrue(officeTotal > (counts[mallId] ?: 0),   "Office should exceed ShoppingMall")
        assertTrue(officeTotal > (counts[dealershipId] ?: 0), "Office should exceed CarDealership")
    }

    @Test
    fun `central office receives at least 2x more selections than peripheral office`() {
        val selector = VehicleDestinationSelector(NoOpCapturingLogger(), Random(42))
        var centralCount    = 0
        var peripheralCount = 0

        repeat(1000) {
            when (selector.select(vehicleId, originId, DayPhase.MORNING_RUSH, buildings, rushWeights, gaussianMap)) {
                centralOfficeId    -> centralCount++
                peripheralOfficeId -> peripheralCount++
                else               -> Unit
            }
        }

        // peripheral may be 0; add 1 to avoid division by zero
        val ratio = centralCount.toFloat() / (peripheralCount + 1).toFloat()
        assertTrue(ratio >= 2f, "Central/peripheral ratio must be ≥ 2, got $ratio (central=$centralCount, peripheral=$peripheralCount)")
    }

    @Test
    fun `each call produces exactly one log event`() {
        val logger   = CapturingLogger()
        val selector = VehicleDestinationSelector(logger, Random(42))

        repeat(1000) {
            logger.events.clear()
            selector.select(vehicleId, originId, DayPhase.MORNING_RUSH, buildings, rushWeights, gaussianMap)
            assertEquals(1, logger.events.size, "Expected exactly 1 log event per call")
        }
    }

    @Test
    fun `no vehicle is ever assigned its own origin building`() {
        val selector = VehicleDestinationSelector(NoOpCapturingLogger(), Random(42))

        repeat(1000) {
            val chosen = selector.select(vehicleId, originId, DayPhase.MORNING_RUSH, buildings, rushWeights, gaussianMap)
            assertNotEquals(originId, chosen, "Vehicle must not be assigned to its own building")
        }
    }

    @Test
    fun `EVENING_RUSH bias — Residential and MultiLevelGarage collectively exceed 50 percent`() {
        val residentialDstId = BuildingId("residential-dst")
        val eveningBuildings = buildings + (residentialDstId to building(residentialDstId, BuildingType.Residential, 20, 19))
        val eveningWeights = config.typeWeightsByPhase.getValue(DayPhase.EVENING_RUSH)
        val selector = VehicleDestinationSelector(NoOpCapturingLogger(), Random(99))
        var homewardCount = 0

        repeat(1000) {
            val chosen = selector.select(vehicleId, originId, DayPhase.EVENING_RUSH, eveningBuildings, eveningWeights, gaussianMap)
            if (chosen == residentialDstId || chosen == garageId) homewardCount++
        }

        assertTrue(
            homewardCount > 500,
            "Expected Residential+MultiLevelGarage > 50% during EVENING_RUSH, got $homewardCount/1000",
        )
    }

    @Test
    fun `LATE_EVENING departure probability is exactly 0_0f in BalanceConfig`() {
        val p = config.departureParamsByPhase.getValue(DayPhase.LATE_EVENING).departureProbabilityPerBuilding
        assertEquals(0.0f, p)
    }

    @Test
    fun `no-candidate city returns null and logs DestinationSelectionFailed`() {
        val singleTiles    = mapOf(TilePos(0, 0) to TileType.StraightH)
        val singleBuildings = mapOf(originId to building(originId, BuildingType.Residential, 0, 0))
        val singleMap      = GaussianSpatialMap.compute(singleTiles, config)

        val logger   = CapturingLogger()
        val selector = VehicleDestinationSelector(logger, Random(42))

        val result = selector.select(vehicleId, originId, DayPhase.MORNING_RUSH, singleBuildings, rushWeights, singleMap)

        assertNull(result, "Should return null when origin is the only building")
        assertEquals(1, logger.events.size)
        val event = logger.events.single()
        assertTrue(event is GameLogEvent.DestinationSelectionFailed)
        assertEquals(SelectionFailureReason.NO_VALID_CANDIDATES, (event as GameLogEvent.DestinationSelectionFailed).reason)
    }
}

private class CapturingLogger : GameLogger {
    val events = mutableListOf<GameLogEvent>()
    override fun log(event: GameLogEvent) { events.add(event) }
}

private class NoOpCapturingLogger : GameLogger {
    override fun log(event: GameLogEvent) = Unit
}
