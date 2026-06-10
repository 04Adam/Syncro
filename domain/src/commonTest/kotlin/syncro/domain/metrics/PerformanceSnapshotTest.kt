package syncro.domain.metrics

import syncro.domain.city.BuildingId
import syncro.domain.city.CardinalDir
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.EdgeId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.VehicleId
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.UpgradeInventory
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class PerformanceSnapshotTest {

    private val city: City = HardCodedCityGenerator().generate(Random(0))
    private val edge = EdgeId("e0")

    private fun moving(id: String, velocity: Int): Vehicle {
        val route = listOf(edge)
        return Vehicle(
            id = VehicleId(id),
            homeBuilding = BuildingId("home"),
            currentDestination = CellPos(edge, 0),
            state = VehicleState.Moving(
                position = CellPos(edge, 0),
                velocity = velocity,
                stationaryTicks = 0,
                remainingRoute = route,
                wholeRoute = route,
                scheduledPerfectTravelTicks = 1,
            ),
        )
    }

    private val xIid = IntersectionId(TilePos(12, 6))

    private fun approachEdge(arm: CardinalDir): EdgeId {
        val inputNode = city.topology.intersections.getValue(xIid).inputs.getValue(arm)
        return city.topology.edges.values
            .first { !it.isIntersectionPath && it.to == inputNode }.id
    }

    private fun queued(id: String, edgeId: EdgeId, cell: Int): Vehicle {
        val route = listOf(edgeId, EdgeId("internal"))
        return Vehicle(
            id = VehicleId(id),
            homeBuilding = BuildingId("home"),
            currentDestination = CellPos(edgeId, 0),
            state = VehicleState.Moving(
                position = CellPos(edgeId, cell),
                velocity = 0,
                stationaryTicks = 0,
                remainingRoute = route,
                wholeRoute = route,
                scheduledPerfectTravelTicks = 1,
            ),
        )
    }

    private fun parked(id: String): Vehicle = Vehicle(
        id = VehicleId(id),
        homeBuilding = BuildingId("home"),
        currentDestination = CellPos(edge, 0),
        state = VehicleState.Parked(buildingId = BuildingId("home"), dwellRemainingTicks = 10),
    )

    private fun session(vehicles: List<Vehicle>): SessionState = SessionState(
        city = city,
        vehicles = vehicles,
        greenways = emptyList(),
        activeEvents = emptyList(),
        time = GameTime(day = 1, tick = 0, hourOfDay = 8f, phase = DayPhase.MORNING_RUSH),
        inventory = UpgradeInventory(0f, emptySet(), emptyMap(), emptySet()),
        performanceHistory = emptyList(),
        config = BalanceConfig(),
        randomSeed = 0L,
        totalPenaltyTicks = 0,
        savedAt = 0L,
        intersectionControl = emptyMap(),
        signalOutput = emptyMap(),
        phaseSchedulerState = emptyMap(),
    )

    @Test
    fun carCountCountsOnlyMovingVehicles() {
        val snapshot = computePerformanceSnapshot(session(listOf(moving("a", 3), moving("b", 0), parked("c"))))
        assertEquals(2, snapshot.carCount)
    }

    @Test
    fun avgVelocityIsMeanOverMovingVehicles() {
        // velocities 4, 2, 0 over 3 moving vehicles → mean 2.0; parked excluded
        val snapshot = computePerformanceSnapshot(session(listOf(moving("a", 4), moving("b", 2), moving("c", 0), parked("p"))))
        assertEquals(2f, snapshot.avgVelocity)
    }

    @Test
    fun avgVelocityIsZeroWithNoMovingVehicles() {
        assertEquals(0f, computePerformanceSnapshot(session(listOf(parked("p")))).avgVelocity)
        assertEquals(0f, computePerformanceSnapshot(session(emptyList())).avgVelocity)
    }

    @Test
    fun avgQueueLengthIsTotalQueuedOverInputNodeCount() {
        val edgeId = approachEdge(CardinalDir.W)
        val cellCount = city.topology.edges.getValue(edgeId).cellCount
        val vehicles = (0 until 3).map { queued("q$it", edgeId, cellCount - 1 - it) }
        val inputNodeCount = city.topology.nodes.values.count { it.isInput }

        val snapshot = computePerformanceSnapshot(session(vehicles))
        assertEquals(3f / inputNodeCount, snapshot.avgQueueLength)
    }

    @Test
    fun avgQueueLengthIsZeroWithNoVehicles() {
        assertEquals(0f, computePerformanceSnapshot(session(emptyList())).avgQueueLength)
    }
}
