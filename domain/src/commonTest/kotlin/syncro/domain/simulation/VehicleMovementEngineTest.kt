package syncro.domain.simulation

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import syncro.domain.city.BuildingId
import syncro.domain.city.CardinalDir
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.EdgeId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.IntersectionId
import syncro.domain.city.NodeId
import syncro.domain.city.TilePos
import syncro.domain.city.TileLocation
import syncro.domain.city.TopologyEdge
import syncro.domain.city.TopologyGraph
import syncro.domain.city.TopologyIntersection
import syncro.domain.city.TopologyNode
import syncro.domain.city.VehicleId
import syncro.domain.city.shortestPath
import syncro.domain.events.TrafficEvent
import syncro.domain.greenway.Greenway
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.traffic.SignalPhase
import syncro.domain.traffic.SignalTier
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

/**
 * Tests for VehicleMovementEngine (FR-001..FR-007, FR-012, FR-014, FR-015, FR-032, FR-033).
 *
 * NS model:
 *   1. Acceleration: if v < vMax and gap > v, v++
 *   2. Braking: if gap ≤ v, v = gap
 *   3. Dawdling: with probability p, v = max(0, v-1)
 *   4. Movement: pos += v cells along the route
 */
class VehicleMovementEngineTest {

    // ── T006: deterministic 20-tick straight-corridor (FR-033, SC-001) ────────

    @Test
    fun deterministicCorridor20TicksMatchesHandComputedNs() {
        // p=0 makes the simulation fully deterministic — matches pure NS rules
        // without any random draws. The "fixed seed" requirement of FR-033 is
        // satisfied trivially (any seed yields the same sequence).
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val edgeId = EdgeId("corridor_E1")
        val topology = singleEdgeTopology(edgeId, cellCount = 120)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // Six vehicles spaced one cell apart (gap=1) on a long single edge.
        // Initial: positions [10, 8, 6, 4, 2, 0], all velocity=1.
        val initialPositions = listOf(10, 8, 6, 4, 2, 0)
        val vehicles = initialPositions.mapIndexed { idx, cell ->
            movingVehicle("v$idx", CellPos(edgeId, cell), velocity = 1, route = listOf(edgeId))
        }

        // Hand-computed expected positions (see test docs at end of file).
        // Each row is one tick; six columns are vehicles v0..v5.
        val expected = listOf(
            listOf(12, 9, 7, 5, 3, 1),    // tick 1
            listOf(15, 11, 8, 6, 4, 2),   // tick 2
            listOf(19, 14, 10, 7, 5, 3),  // tick 3
            listOf(24, 18, 13, 9, 6, 4),  // tick 4
            listOf(29, 23, 17, 12, 8, 5), // tick 5
            listOf(34, 28, 22, 16, 11, 7),
            listOf(39, 33, 27, 21, 15, 10),
            listOf(44, 38, 32, 26, 20, 14),
            listOf(49, 43, 37, 31, 25, 19),
            listOf(54, 48, 42, 36, 30, 24),
            listOf(59, 53, 47, 41, 35, 29),
            listOf(64, 58, 52, 46, 40, 34),
            listOf(69, 63, 57, 51, 45, 39),
            listOf(74, 68, 62, 56, 50, 44),
            listOf(79, 73, 67, 61, 55, 49),
            listOf(84, 78, 72, 66, 60, 54),
            listOf(89, 83, 77, 71, 65, 59),
            listOf(94, 88, 82, 76, 70, 64),
            listOf(99, 93, 87, 81, 75, 69),
            listOf(104, 98, 92, 86, 80, 74), // tick 20
        )

        var state = sessionWith(vehicles, config)
        for ((tickIdx, expectedRow) in expected.withIndex()) {
            state = engine.tick(state, topology, Random(0L))
            val moving = state.vehicles.map { v -> (v.state as VehicleState.Moving).position.cell }
            assertEquals(
                expectedRow,
                moving,
                "Cell positions at tick ${tickIdx + 1} mismatch hand-computed NS sequence",
            )
        }
    }

    // ── T007: cell-exclusivity invariant across 50 varied seeds (FR-032, SC-002)

    @Test
    fun cellExclusivityHoldsAcrossManySeeds() {
        val config = BalanceConfig(dawdlingProbability = 0.1f, vMax = 5f)
        val edgeId = EdgeId("invariant_E1")
        val topology = singleEdgeTopology(edgeId, cellCount = 200)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // 12 vehicles tightly packed; dawdling can create varied dynamics.
        val initialCells = listOf(0, 2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22)

        repeat(50) { seedIdx ->
            val random = Random(seedIdx.toLong() * 17L + 3L)
            val vehicles = initialCells.mapIndexed { i, cell ->
                movingVehicle("v$i", CellPos(edgeId, cell), velocity = 1, route = listOf(edgeId))
            }
            var state = sessionWith(vehicles, config)
            repeat(40) { tick ->
                state = engine.tick(state, topology, random)
                val cellPositions = state.vehicles
                    .mapNotNull { v -> (v.state as? VehicleState.Moving)?.position }
                val distinct = cellPositions.toSet()
                if (cellPositions.size != distinct.size) {
                    fail("Two vehicles share a cell at seed=$seedIdx tick=$tick: $cellPositions")
                }
            }
        }
    }

    // ── T008: arrival deceleration + transition to Parked (FR-003, FR-012) ───

    @Test
    fun finalEdgeArrivalDeceleratesAndParks() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val edgeId = EdgeId("final_edge")
        val cellCount = 30
        val entranceCellIdx = 12
        val buildingId = BuildingId("dest_building")
        val topology = singleEdgeTopologyWithEntrance(
            edgeId = edgeId,
            cellCount = cellCount,
            entranceCellIndex = entranceCellIdx,
            buildingId = buildingId,
        )
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // Vehicle starts at cell 0, v=1, on its final edge (remainingRoute size 1).
        // It must decelerate so it arrives at cell 12 exactly, never overshoots.
        val vehicle = movingVehicleWithDestination(
            id = "arriving",
            position = CellPos(edgeId, 0),
            velocity = 1,
            route = listOf(edgeId),
            destination = CellPos(edgeId, entranceCellIdx),
        )

        var state = sessionWith(listOf(vehicle), config)
        // Track positions across ticks until the vehicle parks.
        val visitedPositions = mutableListOf<Int>()
        var parkedAtTick: Int? = null
        for (tick in 1..15) {
            state = engine.tick(state, topology, Random(0L))
            val v = state.vehicles.single()
            when (val s = v.state) {
                is VehicleState.Moving -> {
                    visitedPositions += s.position.cell
                    // Invariant: never overshoot the entrance cell while Moving.
                    assertTrue(
                        s.position.cell <= entranceCellIdx,
                        "Vehicle overshot entrance cell at tick $tick: pos=${s.position.cell}",
                    )
                }
                is VehicleState.Parked -> {
                    parkedAtTick = tick
                    assertEquals(buildingId, s.buildingId, "Parked at wrong building")
                    break
                }
            }
        }
        assertNotNull(parkedAtTick, "Vehicle never transitioned to Parked within 15 ticks")
        // Decelerate naturally — final visited cell should be the entrance cell.
        assertEquals(
            entranceCellIdx,
            visitedPositions.last(),
            "Final Moving position was not the entrance cell: $visitedPositions",
        )
    }

    // ── T021: stationaryTicks lifecycle (FR-014, FR-015) ─────────────────────

    @Test
    fun stationaryTicksIncrementsEachBlockedTickAndResetsOnFirstAdvance() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val edgeId = EdgeId("blocked_edge")
        val topology = singleEdgeTopology(edgeId, cellCount = 100)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val blocker = movingVehicle("blocker", CellPos(edgeId, 10), velocity = 0, route = listOf(edgeId))
        var blocked = movingVehicle("blocked", CellPos(edgeId, 9), velocity = 3, route = listOf(edgeId))

        // Fresh blocker each iteration keeps it at cell 10, maintaining gap = 0 for blocked.
        repeat(5) { tick ->
            val result = engine.tick(sessionWith(listOf(blocked, blocker), config), topology, Random(0))
            blocked = result.vehicles.first { it.id.value == "blocked" }
            val ms = blocked.state as VehicleState.Moving
            assertEquals(tick + 1, ms.stationaryTicks, "stationaryTicks after ${tick + 1} blocked ticks")
            assertEquals(0, ms.velocity, "velocity must be 0 when blocked at tick ${tick + 1}")
            assertEquals(CellPos(edgeId, 9), ms.position, "position must not change when blocked")
        }

        // Remove the blocker — vehicle must resume and reset stationaryTicks on the first advance.
        val result = engine.tick(sessionWith(listOf(blocked), config), topology, Random(0))
        val unblocked = result.vehicles.single().state as VehicleState.Moving
        assertTrue(unblocked.position.cell > 9, "position must advance after unblocking")
        assertEquals(0, unblocked.stationaryTicks, "stationaryTicks must reset to 0 on first advance")
        assertTrue(unblocked.velocity > 0, "velocity must be positive after unblocking")
    }

    // ── T015: intersection admission (FR-004) ─────────────────────────────────

    @Test
    fun intersectionAdmissionProceedsWhenInternalPathHeadIsFree() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val v1 = movingVehicle("v1", CellPos(fix.approachId, 4), velocity = 1, route = listOf(fix.approachId, fix.internalId, fix.exitId))
        val result = engine.tick(sessionWith(listOf(v1), config), fix.graph, Random(0))

        val state = result.vehicles.single().state as VehicleState.Moving
        assertEquals(fix.internalId, state.position.edgeId, "Vehicle should enter internal path when head is free")
    }

    @Test
    fun intersectionAdmissionBlockedWhenInternalPathHeadIsOccupied() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val v1 = movingVehicle("v1", CellPos(fix.approachId, 4), velocity = 1, route = listOf(fix.approachId, fix.internalId, fix.exitId))
        val blocker = movingVehicle("v2", CellPos(fix.internalId, 0), velocity = 1, route = listOf(fix.internalId, fix.exitId))
        val result = engine.tick(sessionWith(listOf(v1, blocker), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        assertEquals(fix.approachId, v1After.position.edgeId, "V1 should remain on approach when internal-path head is occupied")
        assertEquals(0, v1After.velocity, "V1 velocity should be 0 when blocked at intersection admission")
    }

    // ── Signal phase blocking and cycling ────────────────────────────────────

    @Test
    fun signalPhaseBlocksEntryWhenPathIsRed() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = redPhasedTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val v1 = movingVehicle("v1", CellPos(fix.approachId, 4), velocity = 1, route = listOf(fix.approachId, fix.internalId, fix.exitId))
        // Phase 0 (duration 3) has empty greenPaths; vehicle blocked until phase 1 is active.
        val result = engine.tick(sessionWith(listOf(v1), config), fix.graph, Random(0))

        val v1After = result.vehicles.single().state as VehicleState.Moving
        assertEquals(fix.approachId, v1After.position.edgeId, "Vehicle should be blocked when signal phase is red")
        assertEquals(0, v1After.velocity, "Velocity should be 0 when blocked by red signal")
    }

    @Test
    fun signalPhaseCyclesAndVehicleEntersWhenGreen() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = redPhasedTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val v1 = movingVehicle("v1", CellPos(fix.approachId, 4), velocity = 1, route = listOf(fix.approachId, fix.internalId, fix.exitId))
        var state = sessionWith(listOf(v1), config)

        // Ticks 1-2: phase 0 active (empty green set) → blocked
        repeat(2) { state = engine.tick(state, fix.graph, Random(0)) }
        val afterRed = state.vehicles.single().state as VehicleState.Moving
        assertEquals(fix.approachId, afterRed.position.edgeId, "Vehicle still on approach during red phase")

        // Tick 3: phase 0 expires (advancePhases runs first, then moves), phase 1 activates → admitted
        state = engine.tick(state, fix.graph, Random(0))
        val afterGreen = state.vehicles.single().state as VehicleState.Moving
        assertEquals(fix.internalId, afterGreen.position.edgeId, "Vehicle should enter internal path after phase turns green")
    }

    @Test
    fun collisionMatrixBlocksConflictingIntersectionPath() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = conflictingPathsTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // v1 approaches path1 at cell 0; v2 occupies path2 which conflicts with path1.
        // Both paths are green in the same phase, but the collision matrix must block v1.
        val v1 = movingVehicle("v1", CellPos(fix.approach1Id, 4), velocity = 1, route = listOf(fix.approach1Id, fix.path1Id, fix.exitId))
        val v2 = movingVehicle("v2", CellPos(fix.path2Id, 1), velocity = 0, route = listOf(fix.path2Id, fix.exitId))
        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        assertEquals(fix.approach1Id, v1After.position.edgeId, "V1 should be blocked by collision matrix when conflicting path is occupied")
        assertEquals(0, v1After.velocity, "V1 velocity should be 0 when blocked by collision matrix")
    }

    // ── T016: output-node conflict — exactly one vehicle advances (FR-006) ───

    @Test
    fun outputNodeConflictExactlyOneVehicleAdvancesWhenTwoTargetSameCell() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = dualInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // Both vehicles at last cell of their respective internal paths (cellCount=3, cell=2).
        // With v=1 each advances 2 cells → exit_E cell 1; conflict on the same target cell.
        val v1 = movingVehicle("v1", CellPos(fix.internal1Id, 2), velocity = 1, route = listOf(fix.internal1Id, fix.exitId))
        val v2 = movingVehicle("v2", CellPos(fix.internal2Id, 2), velocity = 1, route = listOf(fix.internal2Id, fix.exitId))
        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val onExit = result.vehicles.filter { (it.state as VehicleState.Moving).position.edgeId == fix.exitId }
        val notOnExit = result.vehicles.filter { (it.state as VehicleState.Moving).position.edgeId != fix.exitId }
        assertEquals(1, onExit.size, "Exactly one vehicle should advance to the exit edge")
        assertEquals(1, notOnExit.size, "Exactly one vehicle should remain on its internal path")
        assertEquals(0, (notOnExit.single().state as VehicleState.Moving).velocity, "Losing vehicle must have velocity = 0")
    }

    // ── T017: roundabout ring edges block via cell-occupancy identically to road edges ──

    @Test
    fun roundaboutRingEdgesBlockViaOccupancyIdenticallyToRoadEdges() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = roundaboutRingTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // V2 directly ahead of V1 (gap = 0) on the roundabout ring (isIntersectionPath = true).
        val v1 = movingVehicle("v1", CellPos(fix.ringId, 2), velocity = 2, route = listOf(fix.ringId, fix.exitId))
        val v2 = movingVehicle("v2", CellPos(fix.ringId, 3), velocity = 2, route = listOf(fix.ringId, fix.exitId))
        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        val v2After = result.vehicles.first { it.id.value == "v2" }.state as VehicleState.Moving

        assertEquals(fix.ringId, v1After.position.edgeId, "V1 should remain on ring edge when blocked")
        assertEquals(2, v1After.position.cell, "V1 should not advance when gap = 0")
        assertEquals(0, v1After.velocity, "V1 velocity should be 0 when blocked by V2")
        assertNotEquals(CellPos(fix.ringId, 3), v2After.position, "V2 should advance from its initial cell")
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private data class IntersectionTopologyFixture(
        val graph: TopologyGraph,
        val approachId: EdgeId,
        val internalId: EdgeId,
        val exitId: EdgeId,
    )

    /** approach → internal path that is only green in phase 1 (phase 0 has empty green set, duration=3). */
    private fun redPhasedTopology(): IntersectionTopologyFixture {
        val approachId = EdgeId("approach")
        val internalId = EdgeId("internal")
        val exitId = EdgeId("exit")
        val intId = IntersectionId(TilePos(5, 0))

        val srcOut = TopologyNode(NodeId("src_out"), IntersectionId(TilePos(0, 0)), CardinalDir.E, isInput = false)
        val intInW = TopologyNode(NodeId("int_in_W"), intId, CardinalDir.W, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"), intId, CardinalDir.E, isInput = false)
        val dstIn = TopologyNode(NodeId("dst_in"), IntersectionId(TilePos(10, 0)), CardinalDir.W, isInput = true)

        val approach = TopologyEdge(approachId, srcOut.id, intInW.id, 5, isIntersectionPath = false)
        val internal = TopologyEdge(internalId, intInW.id, intOutE.id, 3, isIntersectionPath = true)
        val exit = TopologyEdge(exitId, intOutE.id, dstIn.id, 5, isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs = mapOf(CardinalDir.W to intInW.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(internalId),
            // Phase 0: nothing green (red), duration 3.  Phase 1: internal green, duration 70.
            phases = listOf(
                SignalPhase("p0", emptySet(), 3),
                SignalPhase("p1", setOf(internalId), 70),
            ),
            conflicts = emptySet(),
            signalTier = SignalTier.ManualControl,
            automations = emptySet(),
        )
        val graph = TopologyGraph(
            nodes = mapOf(srcOut.id to srcOut, intInW.id to intInW, intOutE.id to intOutE, dstIn.id to dstIn),
            edges = mapOf(approachId to approach, internalId to internal, exitId to exit),
            intersections = mapOf(intId to intersection),
            internalPathToIntersection = mapOf(internalId to intId),
        )
        return IntersectionTopologyFixture(graph, approachId, internalId, exitId)
    }

    private data class ConflictingPathsFixture(
        val graph: TopologyGraph,
        val approach1Id: EdgeId,
        val path1Id: EdgeId,
        val path2Id: EdgeId,
        val exitId: EdgeId,
    )

    /** Two conflicting internal paths in the same green phase; path2 is pre-occupied. */
    private fun conflictingPathsTopology(): ConflictingPathsFixture {
        val approach1Id = EdgeId("approach1")
        val path1Id = EdgeId("path1")
        val path2Id = EdgeId("path2")
        val exitId = EdgeId("exit")
        val intId = IntersectionId(TilePos(5, 5))

        val srcOutW = TopologyNode(NodeId("src_out_W"), IntersectionId(TilePos(0, 5)), CardinalDir.E, isInput = false)
        val intInW = TopologyNode(NodeId("int_in_W"), intId, CardinalDir.W, isInput = true)
        val intInN = TopologyNode(NodeId("int_in_N"), intId, CardinalDir.N, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"), intId, CardinalDir.E, isInput = false)
        val dstIn = TopologyNode(NodeId("dst_in"), IntersectionId(TilePos(10, 5)), CardinalDir.W, isInput = true)

        val approach1 = TopologyEdge(approach1Id, srcOutW.id, intInW.id, 5, isIntersectionPath = false)
        val p1edge = TopologyEdge(path1Id, intInW.id, intOutE.id, 3, isIntersectionPath = true)
        val p2edge = TopologyEdge(path2Id, intInN.id, intOutE.id, 3, isIntersectionPath = true)
        val exit = TopologyEdge(exitId, intOutE.id, dstIn.id, 5, isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs = mapOf(CardinalDir.W to intInW.id, CardinalDir.N to intInN.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(path1Id, path2Id),
            phases = listOf(SignalPhase("p0", setOf(path1Id, path2Id), 70)),
            conflicts = setOf(path1Id to path2Id),
            signalTier = SignalTier.ManualControl,
            automations = emptySet(),
        )
        val graph = TopologyGraph(
            nodes = mapOf(srcOutW.id to srcOutW, intInW.id to intInW, intInN.id to intInN, intOutE.id to intOutE, dstIn.id to dstIn),
            edges = mapOf(approach1Id to approach1, path1Id to p1edge, path2Id to p2edge, exitId to exit),
            intersections = mapOf(intId to intersection),
            internalPathToIntersection = mapOf(path1Id to intId, path2Id to intId),
        )
        return ConflictingPathsFixture(graph, approach1Id, path1Id, path2Id, exitId)
    }

    /** approach (5 cells) → internal path (3 cells, isIntersectionPath=true) → exit (5 cells). */
    private fun singleInternalPathTopology(): IntersectionTopologyFixture {
        val approachId = EdgeId("approach")
        val internalId = EdgeId("internal")
        val exitId = EdgeId("exit")
        val intId = IntersectionId(TilePos(5, 0))

        val srcOut = TopologyNode(NodeId("src_out"), IntersectionId(TilePos(0, 0)), CardinalDir.E, isInput = false)
        val intInW = TopologyNode(NodeId("int_in_W"), intId, CardinalDir.W, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"), intId, CardinalDir.E, isInput = false)
        val dstIn = TopologyNode(NodeId("dst_in"), IntersectionId(TilePos(10, 0)), CardinalDir.W, isInput = true)

        val approach = TopologyEdge(approachId, srcOut.id, intInW.id, 5, isIntersectionPath = false)
        val internal = TopologyEdge(internalId, intInW.id, intOutE.id, 3, isIntersectionPath = true)
        val exit = TopologyEdge(exitId, intOutE.id, dstIn.id, 5, isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs = mapOf(CardinalDir.W to intInW.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(internalId),
            phases = listOf(SignalPhase("p0", setOf(internalId), 70)),
            conflicts = emptySet(),
            signalTier = SignalTier.ManualControl,
            automations = emptySet(),
        )
        return IntersectionTopologyFixture(
            TopologyGraph(
                nodes = mapOf(srcOut.id to srcOut, intInW.id to intInW, intOutE.id to intOutE, dstIn.id to dstIn),
                edges = mapOf(approachId to approach, internalId to internal, exitId to exit),
                intersections = mapOf(intId to intersection),
            ),
            approachId, internalId, exitId,
        )
    }

    private data class DualApproachFixture(
        val graph: TopologyGraph,
        val internal1Id: EdgeId,
        val internal2Id: EdgeId,
        val exitId: EdgeId,
    )

    /**
     * Two internal paths (W→E and N→E) from the same intersection, both exiting to one road edge.
     * Supports the output-node conflict test: both paths lead to the same exit cells.
     */
    private fun dualInternalPathTopology(): DualApproachFixture {
        val int1Id = EdgeId("internal_WE")
        val int2Id = EdgeId("internal_NE")
        val exitId = EdgeId("exit_E")
        val intId = IntersectionId(TilePos(5, 5))

        val intInW = TopologyNode(NodeId("int_in_W"), intId, CardinalDir.W, isInput = true)
        val intInN = TopologyNode(NodeId("int_in_N"), intId, CardinalDir.N, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"), intId, CardinalDir.E, isInput = false)
        val dstE = TopologyNode(NodeId("dst_E"), IntersectionId(TilePos(10, 5)), CardinalDir.W, isInput = true)

        val internal1 = TopologyEdge(int1Id, intInW.id, intOutE.id, 3, isIntersectionPath = true)
        val internal2 = TopologyEdge(int2Id, intInN.id, intOutE.id, 3, isIntersectionPath = true)
        val exit = TopologyEdge(exitId, intOutE.id, dstE.id, 5, isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs = mapOf(CardinalDir.W to intInW.id, CardinalDir.N to intInN.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(int1Id, int2Id),
            phases = listOf(SignalPhase("p0", setOf(int1Id, int2Id), 70)),
            conflicts = emptySet(),
            signalTier = SignalTier.ManualControl,
            automations = emptySet(),
        )
        return DualApproachFixture(
            TopologyGraph(
                nodes = mapOf(intInW.id to intInW, intInN.id to intInN, intOutE.id to intOutE, dstE.id to dstE),
                edges = mapOf(int1Id to internal1, int2Id to internal2, exitId to exit),
                intersections = mapOf(intId to intersection),
            ),
            int1Id, int2Id, exitId,
        )
    }

    private data class RoundaboutFixture(val graph: TopologyGraph, val ringId: EdgeId, val exitId: EdgeId)

    /** Roundabout ring segment (isIntersectionPath=true, 6 cells) followed by an exit road edge. */
    private fun roundaboutRingTopology(): RoundaboutFixture {
        val ringId = EdgeId("ring")
        val exitId = EdgeId("exit")
        val intId = IntersectionId(TilePos(5, 5))

        val intInW = TopologyNode(NodeId("int_in_W"), intId, CardinalDir.W, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"), intId, CardinalDir.E, isInput = false)
        val dstIn = TopologyNode(NodeId("dst_in"), IntersectionId(TilePos(10, 5)), CardinalDir.W, isInput = true)

        val ring = TopologyEdge(ringId, intInW.id, intOutE.id, 6, isIntersectionPath = true)
        val exit = TopologyEdge(exitId, intOutE.id, dstIn.id, 5, isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs = mapOf(CardinalDir.W to intInW.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(ringId),
            phases = listOf(SignalPhase("p0", setOf(ringId), 70)),
            conflicts = emptySet(),
            signalTier = SignalTier.ManualControl,
            automations = emptySet(),
        )
        return RoundaboutFixture(
            TopologyGraph(
                nodes = mapOf(intInW.id to intInW, intOutE.id to intOutE, dstIn.id to dstIn),
                edges = mapOf(ringId to ring, exitId to exit),
                intersections = mapOf(intId to intersection),
            ),
            ringId, exitId,
        )
    }

    /** Synthetic topology with one road-lane edge bracketed by two stub intersections. */
    private fun singleEdgeTopology(edgeId: EdgeId, cellCount: Int): TopologyGraph {
        val outNode = TopologyNode(NodeId("source_out"), IntersectionId(TilePos(0, 0)), CardinalDir.E, isInput = false)
        val inNode = TopologyNode(NodeId("dest_in"), IntersectionId(TilePos(10, 0)), CardinalDir.W, isInput = true)
        val edge = TopologyEdge(edgeId, outNode.id, inNode.id, cellCount, isIntersectionPath = false)
        val cellIndex = (0 until cellCount).associate { cell ->
            CellPos(edgeId, cell) to TileLocation(TilePos(cell, 0), edgeId, progression = 1f)
        }
        val srcInt = stubIntersection(outNode.intersectionId, outputs = mapOf(CardinalDir.E to outNode.id))
        val dstInt = stubIntersection(inNode.intersectionId, inputs = mapOf(CardinalDir.W to inNode.id))
        return TopologyGraph(
            nodes = mapOf(outNode.id to outNode, inNode.id to inNode),
            edges = mapOf(edgeId to edge),
            intersections = mapOf(srcInt.id to srcInt, dstInt.id to dstInt),
            cellPosIndex = cellIndex,
        )
    }

    /** Variant of [singleEdgeTopology] that marks one cell as a building entrance. */
    private fun singleEdgeTopologyWithEntrance(
        edgeId: EdgeId,
        cellCount: Int,
        entranceCellIndex: Int,
        buildingId: BuildingId,
    ): TopologyGraph {
        val base = singleEdgeTopology(edgeId, cellCount)
        val entranceCell = CellPos(edgeId, entranceCellIndex)
        return base.copy(
            entranceMap = mapOf(entranceCell to buildingId),
            buildingEntrancesMap = mapOf(buildingId to listOf(entranceCell)),
        )
    }

    private fun stubIntersection(
        id: IntersectionId,
        inputs: Map<CardinalDir, NodeId> = emptyMap(),
        outputs: Map<CardinalDir, NodeId> = emptyMap(),
    ): TopologyIntersection = TopologyIntersection(
        id = id,
        inputs = inputs,
        outputs = outputs,
        internalPaths = emptySet(),
        phases = listOf(SignalPhase("${id.tilePos.col}_${id.tilePos.row}_p0", emptySet(), 70)),
        conflicts = emptySet(),
        signalTier = SignalTier.ManualControl,
        automations = emptySet(),
    )

    private fun movingVehicle(
        id: String,
        position: CellPos,
        velocity: Int,
        route: List<EdgeId>,
    ): Vehicle = Vehicle(
        id = VehicleId(id),
        homeBuilding = BuildingId("home"),
        currentDestination = CellPos(route.last(), 0),
        state = VehicleState.Moving(
            position = position,
            velocity = velocity,
            stationaryTicks = 0,
            remainingRoute = route,
            wholeRoute = route,
        ),
    )

    private fun movingVehicleWithDestination(
        id: String,
        position: CellPos,
        velocity: Int,
        route: List<EdgeId>,
        destination: CellPos,
    ): Vehicle = Vehicle(
        id = VehicleId(id),
        homeBuilding = BuildingId("home"),
        currentDestination = destination,
        state = VehicleState.Moving(
            position = position,
            velocity = velocity,
            stationaryTicks = 0,
            remainingRoute = route,
            wholeRoute = route,
        ),
    )

    private fun sessionWith(vehicles: List<Vehicle>, config: BalanceConfig): SessionState =
        sessionWithCity(vehicles, config, City.create(emptyMap(), emptyMap(), day = 1, config = config))

    private fun sessionWithCity(vehicles: List<Vehicle>, config: BalanceConfig, city: City): SessionState =
        SessionState(
            city = city,
            vehicles = vehicles,
            greenways = emptyList<Greenway>(),
            activeEvents = emptyList<TrafficEvent>(),
            time = GameTime(day = 1, tick = 0, hourOfDay = 8f, phase = DayPhase.MORNING_RUSH),
            inventory = UpgradeInventory(
                currency = 0f,
                ownedGlobalUpgrades = emptySet(),
                intersectionUpgrades = emptyMap(),
                roadUpgrades = emptySet(),
            ),
            performanceHistory = emptyList<PerformanceSnapshot>(),
            config = config,
            isPaused = false,
            randomSeed = 0L,
            totalPenaltyTicks = 0,
            savedAt = 0L,
        )

    // ── Single-vehicle guaranteed arrival (regression for applyDepartures destination mismatch) ──

    /**
     * With only one vehicle, there is no traffic to block it. The vehicle must always reach
     * its intended destination. Runs across multiple source/destination building pairs taken
     * from the full HardCodedCityGenerator layout to cover varied routes.
     */
    @Test
    fun singleVehicleGuaranteedArrivalAcrossMultipleSourceDestinationPairs() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val city = HardCodedCityGenerator().generate()
        val topology = city.topology
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val random = Random(0)

        var scenariosRun = 0
        outer@ for ((sourceId, _) in city.buildings) {
            val exitCell = topology.exitMap[sourceId]?.firstOrNull() ?: continue
            for ((destId, _) in city.buildings) {
                if (destId == sourceId) continue
                val destEntrances = topology.buildingEntrancesMap[destId] ?: continue
                val pathResult = topology.shortestPath(exitCell, destEntrances) ?: continue
                val route = pathResult.route
                val destEntrance = pathResult.destination

                val vehicle = movingVehicleWithDestination(
                    id = "v",
                    position = exitCell,
                    velocity = 1,
                    route = route,
                    destination = destEntrance,
                )

                var state = sessionWithCity(listOf(vehicle), config, city)
                var arrived = false
                // Budget 2000: signal-phase waits (up to 3×phaseDuration per intersection)
                // add to base travel time, so 800 is no longer sufficient for worst-case routes.
                for (tick in 1..2000) {
                    state = engine.tick(state, topology, random)
                    val v = state.vehicles.singleOrNull() ?: break
                    if (v.state is VehicleState.Parked) {
                        assertEquals(
                            destId,
                            (v.state as VehicleState.Parked).buildingId,
                            "Tick $tick: vehicle from $sourceId arrived at wrong building (expected $destId)",
                        )
                        arrived = true
                        break
                    }
                }
                assertTrue(arrived, "Vehicle from $sourceId to $destId never arrived within 2000 ticks")

                if (++scenariosRun >= 25) break@outer
            }
        }
        assertTrue(scenariosRun > 0, "No valid source/destination pairs found — check HardCodedCityGenerator entrances")
    }
}

/*
 * Hand-computed expected positions for the deterministic corridor test (T006).
 *
 * Initial state: 6 vehicles on a single long edge, p=0 dawdling, vMax=5.
 *   positions = [10, 8, 6, 4, 2, 0], velocities = [1, 1, 1, 1, 1, 1]
 *
 * NS rules per FR-002 (no dawdling at p=0):
 *   1. Acceleration: if v < vMax and gap > v, v++
 *   2. Braking:      v = min(v, gap)
 *   3. Dawdling:     skipped (p=0)
 *   4. Movement:     pos += v
 *
 * All gaps computed from tick-N-1 state (FR-007 atomic pass).
 *
 * Tick-by-tick trace (each row is the post-tick state):
 *   Tick 1: pos=[12, 9, 7, 5, 3, 1]      v=[2, 1, 1, 1, 1, 1]
 *   Tick 2: pos=[15, 11, 8, 6, 4, 2]     v=[3, 2, 1, 1, 1, 1]
 *   Tick 3: pos=[19, 14, 10, 7, 5, 3]    v=[4, 3, 2, 1, 1, 1]
 *   Tick 4: pos=[24, 18, 13, 9, 6, 4]    v=[5, 4, 3, 2, 1, 1]
 *   Tick 5: pos=[29, 23, 17, 12, 8, 5]   v=[5, 5, 4, 3, 2, 1]
 *   Tick 6: pos=[34, 28, 22, 16, 11, 7]  v=[5, 5, 5, 4, 3, 2]
 *   Tick 7: pos=[39, 33, 27, 21, 15, 10] v=[5, 5, 5, 5, 4, 3]
 *   Tick 8: pos=[44, 38, 32, 26, 20, 14] v=[5, 5, 5, 5, 5, 4]
 *   Tick 9: pos=[49, 43, 37, 31, 25, 19] v=[5, 5, 5, 5, 5, 5]
 *   Tick 10+: steady state; each vehicle advances +5 per tick at v=5.
 */
