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
import syncro.domain.traffic.IntersectionControl
import syncro.domain.traffic.PhaseSchedulerState
import syncro.domain.traffic.SignalOutput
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

    // ── Roundabout arc-length proportionality ─────────────────────────────────

    /**
     * With the per-edge velocity cap (vMaxRoundabout=1) and zero dawdling, a vehicle advances
     * exactly 1 cell per tick on any roundabout path regardless of the global road vMax.
     * Transit time therefore equals path cell count: 2/4/6/8 ticks for the 4 roundabout exits.
     *
     * Without the cap, a vehicle would accelerate on longer paths (e.g. the 8-cell U-turn path
     * is cleared in ~4 ticks at vMax=5, the same time as a 2-cell path takes 2 ticks — a 2×
     * artificial speed-up compared to the expected 4× ratio).
     */
    @Test
    fun roundaboutTransitTimeEqualsPathLengthWithPerEdgeCap() {
        // Road vMax=5 (realistic); per-edge cap on roundabout paths is vMaxRoundabout=1.
        val config = BalanceConfig(vMax = 5f, vMaxRoundabout = 1, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        for (cellCount in listOf(2, 4, 6, 8)) {
            val fix = roundaboutSinglePathFixture(cellCount, maxVelocity = config.vMaxRoundabout)
            val vehicle = movingVehicle(
                "v",
                position = CellPos(fix.ringId, 0),
                velocity = 0,
                route = listOf(fix.ringId, fix.exitId),
            )
            var state = sessionWith(listOf(vehicle), config)

            var ticks = 0
            while (true) {
                state = engine.tick(state, fix.graph, Random(0))
                ticks++
                val pos = (state.vehicles.single().state as VehicleState.Moving).position
                if (pos.edgeId != fix.ringId) break
                check(ticks <= cellCount + 4) {
                    "Vehicle still on $cellCount-cell path after $ticks ticks — possible infinite loop"
                }
            }

            assertEquals(cellCount, ticks,
                "A $cellCount-cell roundabout path should take exactly $cellCount ticks " +
                    "(per-edge cap vMaxRoundabout=1, no dawdling). " +
                    "Fewer ticks would indicate artificial acceleration on longer arcs.")
        }
    }

    /**
     * A vehicle approaching the roundabout at full road speed (vMax=5) must arrive at cell 0
     * of the ring — not skip deep into it.  The gap-computation speed-limit boundary caps the
     * visible gap to `remainingApproachCells + vMaxRoundabout`, forcing NS braking before entry.
     */
    @Test
    fun vehicleApproachingRoundaboutAtHighSpeedEntersAtCellZero() {
        val config = BalanceConfig(vMax = 5f, vMaxRoundabout = 1, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        // approach (10 cells) → 8-cell U-turn ring → exit (20 cells)
        val fix = roundaboutApproachFixture(approachCells = 10, ringCells = 8,
                                            maxVelocity = config.vMaxRoundabout)
        // Vehicle starts at cell 0 of approach at full speed.
        val vehicle = movingVehicle("v", CellPos(fix.approachId, 0), velocity = 5,
                                    route = listOf(fix.approachId, fix.ringId, fix.exitId))
        var state = sessionWith(listOf(vehicle), config)

        // Run until the vehicle first appears on the ring edge.
        var entryCell: Int? = null
        for (tick in 1..20) {
            state = engine.tick(state, fix.graph, Random(0))
            val pos = (state.vehicles.single().state as VehicleState.Moving).position
            if (pos.edgeId == fix.ringId) { entryCell = pos.cell; break }
        }

        assertNotNull(entryCell, "Vehicle should reach the ring within 20 ticks")
        assertEquals(0, entryCell,
            "Vehicle should enter the ring at cell 0, not skip to cell $entryCell. " +
                "A skipped entry means the speed-limit boundary is not capping the gap correctly.")
    }

    // ── T049: intersection "look left" entry rule ─────────────────────────────

    /**
     * At a regular intersection, a vehicle from arm W must yield to a vehicle from arm N
     * (N is to W's left when heading east). When a vehicle from N is at N's entry cell (cell 0),
     * the W-arm vehicle must be blocked from entering, even though the intersection centre is free.
     */
    @Test
    fun intersectionLookLeftBlocksEntryWhenPriorityVehicleAtEntry() {
        val config = BalanceConfig(vMax = 5f, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val fix = intersectionLookLeftFixture()

        // V1 (N arm, priority): already at cell 0 of path_N (entry).
        val v1 = movingVehicle("v1", CellPos(fix.pathNId, 0), velocity = 1,
            route = listOf(fix.pathNId, fix.exitNId))
        // V2 (W arm, yields): at last approach cell, trying to enter path_W.
        val v2 = movingVehicle("v2", CellPos(fix.approachWId, 0), velocity = 1,
            route = listOf(fix.approachWId, fix.pathWId, fix.exitWId))

        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v2After = result.vehicles.first { it.id.value == "v2" }.state as VehicleState.Moving
        assertEquals(fix.approachWId, v2After.position.edgeId,
            "V2 (W arm) must not enter the intersection while V1 (N arm) is at N's entry cell")
    }

    /**
     * A vehicle at the exit cell (cell 2) of the priority path must still block the yielding
     * vehicle from entering. Previously only entry and centre cells were checked; the car
     * near the exit was invisible to the conflict check.
     */
    @Test
    fun intersectionEntryBlockedByExitCellVehicle() {
        val config = BalanceConfig(vMax = 5f, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val fix = intersectionLookLeftFixture()

        // V1 (N arm, priority): at cell 2 — the last/exit cell of the 3-cell path_N.
        val v1 = movingVehicle("v1", CellPos(fix.pathNId, 2), velocity = 1,
            route = listOf(fix.pathNId, fix.exitNId))
        // V2 (W arm, yields): at approach, trying to enter path_W.
        val v2 = movingVehicle("v2", CellPos(fix.approachWId, 0), velocity = 1,
            route = listOf(fix.approachWId, fix.pathWId, fix.exitWId))

        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v2After = result.vehicles.first { it.id.value == "v2" }.state as VehicleState.Moving
        assertEquals(fix.approachWId, v2After.position.edgeId,
            "V2 (W arm) must not enter while V1 is still at exit cell of path_N")
    }

    /**
     * When the priority path's entry AND centre are both free, the yielding vehicle may enter.
     */
    @Test
    fun intersectionEntryAllowedWhenPriorityPathFree() {
        val config = BalanceConfig(vMax = 5f, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val fix = intersectionLookLeftFixture()

        // No vehicle on the N-arm path — W-arm vehicle should enter freely.
        val v2 = movingVehicle("v2", CellPos(fix.approachWId, 0), velocity = 1,
            route = listOf(fix.approachWId, fix.pathWId, fix.exitWId))

        val result = engine.tick(sessionWith(listOf(v2), config), fix.graph, Random(0))

        val v2After = result.vehicles.first { it.id.value == "v2" }.state as VehicleState.Moving
        assertEquals(fix.pathWId, v2After.position.edgeId,
            "V2 (W arm) must enter the intersection when N-arm path is clear")
    }

    // ── T050: roundabout cell-conflict admission check ────────────────────────

    /**
     * A vehicle waiting to enter ring_A cell 0 must be blocked when another vehicle occupies
     * ring_B cell 2, which shares the same physical ring position as ring_A cell 0.
     * The conflict check must fire before the speed-limit boundary return so it is never bypassed.
     */
    @Test
    fun roundaboutCellConflictBlocksAdmissionAtCellZero() {
        val config = BalanceConfig(vMax = 5f, vMaxRoundabout = 1, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val fix = roundaboutConflictFixture()

        // V1 at the last approach cell, about to enter ring_A; ring_A cell 0 itself is free.
        val v1 = movingVehicle("v1", CellPos(fix.approachId, 0), velocity = 1,
            route = listOf(fix.approachId, fix.ringAId, fix.exitAId))
        // V2 sits at ring_B cell 2 — the cell that conflicts with ring_A cell 0.
        val v2 = movingVehicle("v2", CellPos(fix.ringBId, 2), velocity = 0,
            route = listOf(fix.ringBId, fix.exitBId))

        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        assertEquals(fix.approachId, v1After.position.edgeId,
            "V1 must not enter ring_A while ring_B cell 2 (conflict cell) is occupied")
        assertEquals(0, v1After.position.cell, "V1 must remain at approach cell 0")
    }

    /**
     * "Look left" rule: a vehicle entering ring_A at cell 0 (arm-s entry, addr (s,0)) must be
     * blocked when a vehicle occupies the last position of the upstream segment (addr (s-1,1)).
     * Without this check the entering vehicle would merge with the passing/exiting upstream vehicle.
     */
    @Test
    fun roundaboutAdjacentSegmentConflictBlocksEntry() {
        val config = BalanceConfig(vMax = 5f, vMaxRoundabout = 1, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val fix = roundaboutAdjacentConflictFixture()

        // V1 at last approach cell, about to enter ring_A (addr s=1, entry cell addr (1,0)).
        val v1 = movingVehicle("v1", CellPos(fix.approachId, 0), velocity = 1,
            route = listOf(fix.approachId, fix.ringAId, fix.exitAId))
        // V2 at ring_B cell 1 — last cell of a 2-cell N-arm path at addr (0,1),
        // which is the upstream adjacent position for the W-arm entry (addr (1,0)).
        val v2 = movingVehicle("v2", CellPos(fix.ringBId, 1), velocity = 0,
            route = listOf(fix.ringBId, fix.exitBId))

        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        assertEquals(fix.approachId, v1After.position.edgeId,
            "V1 must not enter ring_A while ring_B cell 1 (upstream adjacent cell) is occupied")
        assertEquals(0, v1After.position.cell, "V1 must remain at approach cell 0")
    }

    /**
     * A vehicle already on ring_A (at cell 0) must be blocked from advancing to cell 1 when
     * ring_B's exit cell (cell 5, the last cell of a 6-cell path) is occupied and shares the
     * same physical ring position as ring_A cell 1. The conflict check must apply to all ring
     * cells, not just cell 0, so stuck exit-cell vehicles block mid-ring movement.
     */
    @Test
    fun roundaboutExitCellConflictBlocksMidRingAdvancement() {
        val config = BalanceConfig(vMax = 5f, vMaxRoundabout = 1, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        // Re-use the same fixture; ring_A cell 1 conflicts with ring_B cell 2+1=3... actually
        // we need a fixture where ring_A cell 1 conflicts with ring_B LAST CELL (cell 5).
        val fix = roundaboutExitConflictFixture()

        // V1 already on ring_A at cell 0, wants to advance to cell 1.
        val v1 = movingVehicle("v1", CellPos(fix.ringAId, 0), velocity = 1,
            route = listOf(fix.ringAId, fix.exitAId))
        // V2 stuck at ring_B cell 5 (last cell = exit cell), which conflicts with ring_A cell 1.
        val v2 = movingVehicle("v2", CellPos(fix.ringBId, 5), velocity = 0,
            route = listOf(fix.ringBId, fix.exitBId))

        val result = engine.tick(sessionWith(listOf(v1, v2), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        assertEquals(fix.ringAId, v1After.position.edgeId,
            "V1 must stay on ring_A when ring_B exit cell (cell 5) conflicts with ring_A cell 1")
        assertEquals(0, v1After.position.cell, "V1 must not advance past cell 0")
    }

    /** When the conflicting cell is free, the vehicle must be admitted to the ring normally. */
    @Test
    fun roundaboutAdmissionAllowedWhenConflictCellFree() {
        val config = BalanceConfig(vMax = 5f, vMaxRoundabout = 1, dawdlingProbability = 0f)
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val fix = roundaboutConflictFixture()

        // V1 alone: ring_A cell 0 is free and no conflict cell is occupied.
        val v1 = movingVehicle("v1", CellPos(fix.approachId, 0), velocity = 1,
            route = listOf(fix.approachId, fix.ringAId, fix.exitAId))

        val result = engine.tick(sessionWith(listOf(v1), config), fix.graph, Random(0))

        val v1After = result.vehicles.first { it.id.value == "v1" }.state as VehicleState.Moving
        assertEquals(fix.ringAId, v1After.position.edgeId,
            "V1 must be admitted to ring_A when no conflict cell is occupied")
        assertEquals(0, v1After.position.cell, "V1 must enter at cell 0")
    }

    // ── T-VM-010..013: signal-phase gate + go-on-red ─────────────────────────

    /** T-VM-010: a vehicle at the stop line on a red phase must stop (velocity = 0). */
    @Test
    fun vehicleStopsAtRedLight() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val iid = fix.graph.intersections.keys.single()
        val redPhase = SignalPhase("red", emptySet())  // internal path not in greenPaths → red

        val v = movingVehicle("v", CellPos(fix.approachId, 4), velocity = 1,
            route = listOf(fix.approachId, fix.internalId, fix.exitId))
        val state = sessionWith(listOf(v), config).copy(
            signalOutput = mapOf(iid to SignalOutput(redPhase, null, Int.MAX_VALUE))
        )

        val result = engine.tick(state, fix.graph, Random(0))

        val after = result.vehicles.single().state as VehicleState.Moving
        assertEquals(0, after.velocity, "Vehicle should stop at red light")
        assertEquals(CellPos(fix.approachId, 4), after.position, "Vehicle must not cross the stop line on red")
    }

    /** T-VM-011: a vehicle on a green phase must enter the intersection. */
    @Test
    fun vehicleProceedsOnGreen() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val iid = fix.graph.intersections.keys.single()
        val greenPhase = SignalPhase("green", setOf(fix.internalId))

        val v = movingVehicle("v", CellPos(fix.approachId, 4), velocity = 1,
            route = listOf(fix.approachId, fix.internalId, fix.exitId))
        val state = sessionWith(listOf(v), config).copy(
            signalOutput = mapOf(iid to SignalOutput(greenPhase, null, Int.MAX_VALUE))
        )

        val result = engine.tick(state, fix.graph, Random(0))

        val after = result.vehicles.single().state as VehicleState.Moving
        assertEquals(fix.internalId, after.position.edgeId, "Vehicle must enter intersection on green")
    }

    /**
     * T-VM-012a: a vehicle with velocity=3 and gap=0 to the stop line is committed
     * (velocity - gap = 3 >= threshold 2) and enters the intersection on red.
     */
    @Test
    fun goOnRedCommittedVehicleEntersOnRed() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f, goOnRedVelocityThreshold = 2)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val iid = fix.graph.intersections.keys.single()
        val redPhase = SignalPhase("red", emptySet())

        // Vehicle at last approach cell (cell 4): gap=0 when signal gate fires. velocity=3 → 3-0=3>=2.
        val v = movingVehicle("v", CellPos(fix.approachId, 4), velocity = 3,
            route = listOf(fix.approachId, fix.internalId, fix.exitId))
        val state = sessionWith(listOf(v), config).copy(
            signalOutput = mapOf(iid to SignalOutput(redPhase, null, Int.MAX_VALUE))
        )

        val result = engine.tick(state, fix.graph, Random(0))

        val after = result.vehicles.single().state as VehicleState.Moving
        assertNotEquals(fix.approachId, after.position.edgeId,
            "Committed vehicle (velocity-gap >= threshold) must enter intersection on red")
    }

    /**
     * T-VM-012b: a vehicle with velocity=2 and gap=1 to the stop line is not committed
     * (velocity - gap = 1 < threshold 2) and must stop before the intersection.
     */
    @Test
    fun goOnRedNonCommittedVehicleStops() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f, goOnRedVelocityThreshold = 2)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val iid = fix.graph.intersections.keys.single()
        val redPhase = SignalPhase("red", emptySet())

        // Vehicle at approach cell 3: one free cell (cell 4) before the stop line → gap=1 when gate fires.
        // velocity=2 → 2-1=1 < 2 → stops.
        val v = movingVehicle("v", CellPos(fix.approachId, 3), velocity = 2,
            route = listOf(fix.approachId, fix.internalId, fix.exitId))
        val state = sessionWith(listOf(v), config).copy(
            signalOutput = mapOf(iid to SignalOutput(redPhase, null, Int.MAX_VALUE))
        )

        val result = engine.tick(state, fix.graph, Random(0))

        val after = result.vehicles.single().state as VehicleState.Moving
        assertEquals(fix.approachId, after.position.edgeId,
            "Non-committed vehicle (velocity-gap < threshold) must not cross the stop line")
        assertEquals(CellPos(fix.approachId, 4), after.position,
            "Vehicle must stop at the last approach cell (one before the stop line)")
    }

    /**
     * T-VM-013: a vehicle already inside the intersection (cell > 0) must not be re-gated
     * when the phase changes to red mid-transit.
     */
    @Test
    fun vehicleAlreadyInsideIntersectionNotReGated() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val fix = singleInternalPathTopology()
        val engine: VehicleMovementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger)

        val iid = fix.graph.intersections.keys.single()
        val redPhase = SignalPhase("red", emptySet())

        // Vehicle already at internal cell 1 — past cell 0, so the signal gate never fires.
        val v = movingVehicle("v", CellPos(fix.internalId, 1), velocity = 1,
            route = listOf(fix.internalId, fix.exitId))
        val state = sessionWith(listOf(v), config).copy(
            signalOutput = mapOf(iid to SignalOutput(redPhase, null, Int.MAX_VALUE))
        )

        val result = engine.tick(state, fix.graph, Random(0))

        val after = result.vehicles.single().state as VehicleState.Moving
        assertNotEquals(CellPos(fix.internalId, 1), after.position,
            "Vehicle already inside intersection must advance even when phase is red")
        assertTrue(after.velocity > 0, "Vehicle inside intersection must not be stopped by signal gate")
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private data class IntersectionTopologyFixture(
        val graph: TopologyGraph,
        val approachId: EdgeId,
        val internalId: EdgeId,
        val exitId: EdgeId,
    )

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
            phases = listOf(SignalPhase("p0", setOf(internalId))),
            cellConflicts = emptyMap(),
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
            phases = listOf(SignalPhase("p0", setOf(int1Id, int2Id))),
            cellConflicts = emptyMap(),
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

    private data class RoundaboutApproachFixture(
        val graph: TopologyGraph,
        val approachId: EdgeId,
        val ringId: EdgeId,
        val exitId: EdgeId,
    )

    /** approach road → roundabout internal path (with [maxVelocity] cap) → exit road. */
    private fun roundaboutApproachFixture(
        approachCells: Int,
        ringCells: Int,
        maxVelocity: Int,
    ): RoundaboutApproachFixture {
        val approachId = EdgeId("approach")
        val ringId     = EdgeId("ring")
        val exitId     = EdgeId("exit")
        val intId      = IntersectionId(TilePos(5, 5))

        val srcOut  = TopologyNode(NodeId("src_out"),  IntersectionId(TilePos(0, 5)),  CardinalDir.E, isInput = false)
        val intInW  = TopologyNode(NodeId("int_in_W"), intId, CardinalDir.W, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"),intId, CardinalDir.E, isInput = false)
        val dstIn   = TopologyNode(NodeId("dst_in"),   IntersectionId(TilePos(10, 5)), CardinalDir.W, isInput = true)

        val approach = TopologyEdge(approachId, srcOut.id,  intInW.id,  approachCells, isIntersectionPath = false)
        val ring     = TopologyEdge(ringId,     intInW.id,  intOutE.id, ringCells,     isIntersectionPath = true,
                                    maxVelocity = maxVelocity)
        val exit     = TopologyEdge(exitId,     intOutE.id, dstIn.id,   20,            isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs  = mapOf(CardinalDir.W to intInW.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(ringId),
            phases = listOf(SignalPhase("p0", setOf(ringId))),
            cellConflicts = emptyMap(),
        )
        return RoundaboutApproachFixture(
            TopologyGraph(
                nodes = mapOf(srcOut.id to srcOut, intInW.id to intInW, intOutE.id to intOutE, dstIn.id to dstIn),
                edges = mapOf(approachId to approach, ringId to ring, exitId to exit),
                intersections = mapOf(intId to intersection),
            ),
            approachId, ringId, exitId,
        )
    }

    /** Single roundabout internal path of [cellCount] cells with [maxVelocity] cap, followed by a long exit road. */
    private fun roundaboutSinglePathFixture(cellCount: Int, maxVelocity: Int = Int.MAX_VALUE): RoundaboutFixture {
        val ringId = EdgeId("ring_$cellCount")
        val exitId = EdgeId("exit_$cellCount")
        val intId = IntersectionId(TilePos(5, 5))

        val intInW  = TopologyNode(NodeId("int_in_W_$cellCount"),  intId, CardinalDir.W, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E_$cellCount"), intId, CardinalDir.E, isInput = false)
        val dstIn   = TopologyNode(NodeId("dst_in_$cellCount"), IntersectionId(TilePos(10, 5)), CardinalDir.W, isInput = true)

        val ring = TopologyEdge(ringId, intInW.id, intOutE.id, cellCount, isIntersectionPath = true,
                                maxVelocity = maxVelocity)
        val exit = TopologyEdge(exitId, intOutE.id, dstIn.id, 20, isIntersectionPath = false)

        val intersection = TopologyIntersection(
            id = intId,
            inputs  = mapOf(CardinalDir.W to intInW.id),
            outputs = mapOf(CardinalDir.E to intOutE.id),
            internalPaths = setOf(ringId),
            phases = listOf(SignalPhase("p0", setOf(ringId))),
            cellConflicts = emptyMap(),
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

    private data class RoundaboutConflictFixture(
        val graph: TopologyGraph,
        val approachId: EdgeId,
        val ringAId: EdgeId,
        val exitAId: EdgeId,
        val ringBId: EdgeId,
        val exitBId: EdgeId,
    )

    /**
     * Two roundabout internal paths in the same intersection.
     * ring_A: 2-cell path (W-input → N-output).
     * ring_B: 6-cell path (E-input → S-output).
     * cellConflicts: ring_A cell 0 ↔ ring_B cell 2 (same physical ring position).
     * A 1-cell approach road feeds ring_A; ring_B needs no approach (V2 spawns on it directly).
     */
    private fun roundaboutConflictFixture(): RoundaboutConflictFixture {
        val approachId = EdgeId("approach_A")
        val ringAId    = EdgeId("ring_A")
        val exitAId    = EdgeId("exit_A")
        val ringBId    = EdgeId("ring_B")
        val exitBId    = EdgeId("exit_B")
        val intId      = IntersectionId(TilePos(5, 5))

        val srcOut  = TopologyNode(NodeId("src_out"),   IntersectionId(TilePos(0, 5)), CardinalDir.E, isInput = false)
        val intInW  = TopologyNode(NodeId("int_in_W"),  intId, CardinalDir.W, isInput = true)
        val intOutN = TopologyNode(NodeId("int_out_N"), intId, CardinalDir.N, isInput = false)
        val intInE  = TopologyNode(NodeId("int_in_E"),  intId, CardinalDir.E, isInput = true)
        val intOutS = TopologyNode(NodeId("int_out_S"), intId, CardinalDir.S, isInput = false)
        val dstAIn  = TopologyNode(NodeId("dst_A_in"), IntersectionId(TilePos(5, 0)),  CardinalDir.S, isInput = true)
        val dstBIn  = TopologyNode(NodeId("dst_B_in"), IntersectionId(TilePos(5, 10)), CardinalDir.N, isInput = true)

        val approach = TopologyEdge(approachId, srcOut.id,  intInW.id,  1, isIntersectionPath = false)
        val ringA    = TopologyEdge(ringAId,    intInW.id,  intOutN.id, 2, isIntersectionPath = true,  maxVelocity = 1)
        val exitA    = TopologyEdge(exitAId,    intOutN.id, dstAIn.id,  5, isIntersectionPath = false)
        val ringB    = TopologyEdge(ringBId,    intInE.id,  intOutS.id, 6, isIntersectionPath = true,  maxVelocity = 1)
        val exitB    = TopologyEdge(exitBId,    intOutS.id, dstBIn.id,  5, isIntersectionPath = false)

        val cellA0 = CellPos(ringAId, 0)
        val cellB2 = CellPos(ringBId, 2)
        val cellConflicts = mapOf(cellA0 to listOf(cellB2), cellB2 to listOf(cellA0))

        val intersection = TopologyIntersection(
            id = intId,
            inputs  = mapOf(CardinalDir.W to intInW.id, CardinalDir.E to intInE.id),
            outputs = mapOf(CardinalDir.N to intOutN.id, CardinalDir.S to intOutS.id),
            internalPaths = setOf(ringAId, ringBId),
            phases = listOf(SignalPhase("p0", setOf(ringAId, ringBId))),
            cellConflicts = cellConflicts,
        )
        val graph = TopologyGraph(
            nodes = mapOf(
                srcOut.id to srcOut, intInW.id to intInW, intOutN.id to intOutN,
                intInE.id to intInE, intOutS.id to intOutS, dstAIn.id to dstAIn, dstBIn.id to dstBIn,
            ),
            edges = mapOf(approachId to approach, ringAId to ringA, exitAId to exitA, ringBId to ringB, exitBId to exitB),
            intersections = mapOf(intId to intersection),
        )
        return RoundaboutConflictFixture(graph, approachId, ringAId, exitAId, ringBId, exitBId)
    }

    private data class IntersectionLookLeftFixture(
        val graph: TopologyGraph,
        val approachWId: EdgeId,
        val pathWId: EdgeId,
        val exitWId: EdgeId,
        val pathNId: EdgeId,
        val exitNId: EdgeId,
    )

    /**
     * Minimal intersection with two conflicting internal paths:
     *   path_N: 3-cell path from N arm (priority). Entry = cell 0, centre = cell 1.
     *   path_W: 3-cell path from W arm (yields to N). Entry = cell 0, centre = cell 1.
     * cellConflicts: path_W cell 0 blocked by path_N cell 0 (entry) and path_N cell 1 (centre).
     * A 1-cell approach road feeds path_W. path_N has no approach (V1 starts directly on it).
     */
    private fun intersectionLookLeftFixture(): IntersectionLookLeftFixture {
        val approachWId = EdgeId("approach_W")
        val pathWId     = EdgeId("path_W")
        val exitWId     = EdgeId("exit_W")
        val pathNId     = EdgeId("path_N")
        val exitNId     = EdgeId("exit_N")
        val intId       = IntersectionId(TilePos(5, 5))

        val srcOut  = TopologyNode(NodeId("src_out"),    IntersectionId(TilePos(0, 5)), CardinalDir.E, isInput = false)
        val intInW  = TopologyNode(NodeId("int_in_W"),   intId, CardinalDir.W, isInput = true)
        val intOutE = TopologyNode(NodeId("int_out_E"),  intId, CardinalDir.E, isInput = false)
        val intInN  = TopologyNode(NodeId("int_in_N"),   intId, CardinalDir.N, isInput = true)
        val intOutS = TopologyNode(NodeId("int_out_S"),  intId, CardinalDir.S, isInput = false)
        val dstW    = TopologyNode(NodeId("dst_W"), IntersectionId(TilePos(10, 5)), CardinalDir.W, isInput = true)
        val dstN    = TopologyNode(NodeId("dst_N"), IntersectionId(TilePos(5, 10)), CardinalDir.N, isInput = true)

        val approach = TopologyEdge(approachWId, srcOut.id, intInW.id, 1, isIntersectionPath = false)
        val pathW    = TopologyEdge(pathWId, intInW.id, intOutE.id, 3, isIntersectionPath = true)
        val exitW    = TopologyEdge(exitWId, intOutE.id, dstW.id,   5, isIntersectionPath = false)
        val pathN    = TopologyEdge(pathNId, intInN.id, intOutS.id, 3, isIntersectionPath = true)
        val exitN    = TopologyEdge(exitNId, intOutS.id, dstN.id,   5, isIntersectionPath = false)

        // N arm is to W arm's left (W heading east, left = north).
        // W-arm path yields to N-arm path: path_W entry blocked by ALL cells of path_N.
        // N entry blocked by W entry only (right-of-way: N waits only when W is at boundary).
        val centreN = CellPos(pathNId, 1)
        val entryN  = CellPos(pathNId, 0)
        val entryW  = CellPos(pathWId, 0)
        val centreW = CellPos(pathWId, 1)
        val allPathNCells = (0 until 3).map { CellPos(pathNId, it) }
        val cellConflicts = mapOf(
            entryW  to allPathNCells,              // W yields to N: blocked by all cells of path_N
            entryN  to listOf(entryW),             // N blocked when W is at entry
            centreW to listOf(centreN),            // mutual centre conflict
            centreN to listOf(centreW),
        )

        val intersection = TopologyIntersection(
            id = intId,
            inputs  = mapOf(CardinalDir.W to intInW.id, CardinalDir.N to intInN.id),
            outputs = mapOf(CardinalDir.E to intOutE.id, CardinalDir.S to intOutS.id),
            internalPaths = setOf(pathWId, pathNId),
            phases = listOf(SignalPhase("p0", setOf(pathWId, pathNId))),
            cellConflicts = cellConflicts,
        )
        val graph = TopologyGraph(
            nodes = mapOf(
                srcOut.id to srcOut, intInW.id to intInW, intOutE.id to intOutE,
                intInN.id to intInN, intOutS.id to intOutS, dstW.id to dstW, dstN.id to dstN,
            ),
            edges = mapOf(approachWId to approach, pathWId to pathW, exitWId to exitW, pathNId to pathN, exitNId to exitN),
            intersections = mapOf(intId to intersection),
        )
        return IntersectionLookLeftFixture(graph, approachWId, pathWId, exitWId, pathNId, exitNId)
    }

    private data class RoundaboutAdjacentConflictFixture(
        val graph: TopologyGraph,
        val approachId: EdgeId,
        val ringAId: EdgeId,
        val exitAId: EdgeId,
        val ringBId: EdgeId,
        val exitBId: EdgeId,
    )

    /**
     * Two roundabout internal paths in the same intersection.
     * ring_A: 2-cell W-arm path (startSeg=1), cell 0 at ring addr (1, 0).
     * ring_B: 2-cell N-arm path (startSeg=0), cell 1 (last) at ring addr (0, 1).
     * Adjacent-position conflict: ring_A cell 0 ↔ ring_B cell 1 (upstream segment last position).
     * A 1-cell approach road feeds ring_A; V2 spawns directly on ring_B.
     */
    private fun roundaboutAdjacentConflictFixture(): RoundaboutAdjacentConflictFixture {
        val approachId = EdgeId("approach_adj")
        val ringAId    = EdgeId("ring_A_adj")
        val exitAId    = EdgeId("exit_A_adj")
        val ringBId    = EdgeId("ring_B_adj")
        val exitBId    = EdgeId("exit_B_adj")
        val intId      = IntersectionId(TilePos(5, 5))

        val srcOut  = TopologyNode(NodeId("src_out_adj"),   IntersectionId(TilePos(0, 5)), CardinalDir.E, isInput = false)
        val intInW  = TopologyNode(NodeId("int_in_W_adj"),  intId, CardinalDir.W, isInput = true)
        val intOutS = TopologyNode(NodeId("int_out_S_adj"), intId, CardinalDir.S, isInput = false)
        val intInN  = TopologyNode(NodeId("int_in_N_adj"),  intId, CardinalDir.N, isInput = true)
        val intOutW = TopologyNode(NodeId("int_out_W_adj"), intId, CardinalDir.W, isInput = false)
        val dstAIn  = TopologyNode(NodeId("dst_A_adj"), IntersectionId(TilePos(5, 10)), CardinalDir.N, isInput = true)
        val dstBIn  = TopologyNode(NodeId("dst_B_adj"), IntersectionId(TilePos(0, 5)),  CardinalDir.E, isInput = true)

        val approach = TopologyEdge(approachId, srcOut.id,  intInW.id,  1, isIntersectionPath = false)
        // ring_A: W arm (startSeg=1), first exit → S arm, 2 cells. Cell 0 = addr (1,0).
        val ringA    = TopologyEdge(ringAId,    intInW.id,  intOutS.id, 2, isIntersectionPath = true,  maxVelocity = 1)
        val exitA    = TopologyEdge(exitAId,    intOutS.id, dstAIn.id,  5, isIntersectionPath = false)
        // ring_B: N arm (startSeg=0), first exit → W arm, 2 cells. Cell 1 = addr (0,1).
        val ringB    = TopologyEdge(ringBId,    intInN.id,  intOutW.id, 2, isIntersectionPath = true,  maxVelocity = 1)
        val exitB    = TopologyEdge(exitBId,    intOutW.id, dstBIn.id,  5, isIntersectionPath = false)

        // Adjacent-position conflict: ring_A cell 0 (addr 1,0) ↔ ring_B cell 1 (addr 0,1).
        // This models the "look left" rule: W-arm entry must yield to N-arm traffic at last N-W position.
        val cellA0 = CellPos(ringAId, 0)
        val cellB1 = CellPos(ringBId, 1)
        val cellConflicts = mapOf(cellA0 to listOf(cellB1), cellB1 to listOf(cellA0))

        val intersection = TopologyIntersection(
            id = intId,
            inputs  = mapOf(CardinalDir.W to intInW.id, CardinalDir.N to intInN.id),
            outputs = mapOf(CardinalDir.S to intOutS.id, CardinalDir.W to intOutW.id),
            internalPaths = setOf(ringAId, ringBId),
            phases = listOf(SignalPhase("p0", setOf(ringAId, ringBId))),
            cellConflicts = cellConflicts,
        )
        val graph = TopologyGraph(
            nodes = mapOf(
                srcOut.id to srcOut, intInW.id to intInW, intOutS.id to intOutS,
                intInN.id to intInN, intOutW.id to intOutW, dstAIn.id to dstAIn, dstBIn.id to dstBIn,
            ),
            edges = mapOf(approachId to approach, ringAId to ringA, exitAId to exitA, ringBId to ringB, exitBId to exitB),
            intersections = mapOf(intId to intersection),
        )
        return RoundaboutAdjacentConflictFixture(graph, approachId, ringAId, exitAId, ringBId, exitBId)
    }

    private data class RoundaboutExitConflictFixture(
        val graph: TopologyGraph,
        val ringAId: EdgeId,
        val exitAId: EdgeId,
        val ringBId: EdgeId,
        val exitBId: EdgeId,
    )

    /**
     * Two roundabout internal paths in the same intersection.
     * ring_A: 2-cell path. ring_B: 6-cell path.
     * cellConflicts: ring_A cell 1 (last cell of A) ↔ ring_B cell 5 (last / exit cell of B).
     * No approach road — V1 starts directly on ring_A cell 0.
     */
    private fun roundaboutExitConflictFixture(): RoundaboutExitConflictFixture {
        val ringAId = EdgeId("ring_A_exit")
        val exitAId = EdgeId("exit_A_exit")
        val ringBId = EdgeId("ring_B_exit")
        val exitBId = EdgeId("exit_B_exit")
        val intId   = IntersectionId(TilePos(5, 5))

        val intInW  = TopologyNode(NodeId("int_in_W_e"),  intId, CardinalDir.W, isInput = true)
        val intOutN = TopologyNode(NodeId("int_out_N_e"), intId, CardinalDir.N, isInput = false)
        val intInE  = TopologyNode(NodeId("int_in_E_e"),  intId, CardinalDir.E, isInput = true)
        val intOutS = TopologyNode(NodeId("int_out_S_e"), intId, CardinalDir.S, isInput = false)
        val dstAIn  = TopologyNode(NodeId("dst_A_e"), IntersectionId(TilePos(5, 0)),  CardinalDir.S, isInput = true)
        val dstBIn  = TopologyNode(NodeId("dst_B_e"), IntersectionId(TilePos(5, 10)), CardinalDir.N, isInput = true)

        val ringA = TopologyEdge(ringAId, intInW.id, intOutN.id, 2, isIntersectionPath = true, maxVelocity = 1)
        val exitA = TopologyEdge(exitAId, intOutN.id, dstAIn.id, 5, isIntersectionPath = false)
        val ringB = TopologyEdge(ringBId, intInE.id, intOutS.id, 6, isIntersectionPath = true, maxVelocity = 1)
        val exitB = TopologyEdge(exitBId, intOutS.id, dstBIn.id, 5, isIntersectionPath = false)

        // ring_A cell 1 (last cell) and ring_B cell 5 (last / exit cell) share the same ring position.
        val cellA1 = CellPos(ringAId, 1)
        val cellB5 = CellPos(ringBId, 5)
        val cellConflicts = mapOf(cellA1 to listOf(cellB5), cellB5 to listOf(cellA1))

        val intersection = TopologyIntersection(
            id = intId,
            inputs  = mapOf(CardinalDir.W to intInW.id, CardinalDir.E to intInE.id),
            outputs = mapOf(CardinalDir.N to intOutN.id, CardinalDir.S to intOutS.id),
            internalPaths = setOf(ringAId, ringBId),
            phases = listOf(SignalPhase("p0", setOf(ringAId, ringBId))),
            cellConflicts = cellConflicts,
        )
        val graph = TopologyGraph(
            nodes = mapOf(
                intInW.id to intInW, intOutN.id to intOutN,
                intInE.id to intInE, intOutS.id to intOutS,
                dstAIn.id to dstAIn, dstBIn.id to dstBIn,
            ),
            edges = mapOf(ringAId to ringA, exitAId to exitA, ringBId to ringB, exitBId to exitB),
            intersections = mapOf(intId to intersection),
        )
        return RoundaboutExitConflictFixture(graph, ringAId, exitAId, ringBId, exitBId)
    }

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
            phases = listOf(SignalPhase("p0", setOf(ringId))),
            cellConflicts = emptyMap(),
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
        phases = listOf(SignalPhase("${id.tilePos.col}_${id.tilePos.row}_p0", emptySet())),
        cellConflicts = emptyMap(),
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
            scheduledPerfectTravelTicks = 0,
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
            scheduledPerfectTravelTicks = 0,
        ),
    )

    private fun sessionWith(vehicles: List<Vehicle>, config: BalanceConfig): SessionState =
        sessionWithCity(vehicles, config, City.create(emptyMap(), emptyMap(), day = 1, config = config))

    private fun sessionWithCity(vehicles: List<Vehicle>, config: BalanceConfig, city: City): SessionState {
        val intersections = city.topology.intersections
        return SessionState(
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
            randomSeed = 0L,
            totalPenaltyTicks = 0,
            savedAt = 0L,
            intersectionControl = intersections.mapValues {
                IntersectionControl(SignalTier.ManualControl(), emptySet(), config.defaultCycleLengthTicks)
            },
            // All internal paths green: matches the pre-gate effective state for VME-isolated tests.
            // Tests that exercise signal gating set signalOutput explicitly via .copy().
            signalOutput = intersections.mapValues { (_, intersection) ->
                val allGreen = SignalPhase(
                    id = "${intersection.id.tilePos.col}_${intersection.id.tilePos.row}_all",
                    greenPaths = intersection.internalPaths,
                )
                SignalOutput(allGreen, null, Int.MAX_VALUE)
            },
            phaseSchedulerState = intersections.mapValues { PhaseSchedulerState(0f) },
        )
    }

    // ── Single-vehicle guaranteed arrival (regression for applyDepartures destination mismatch) ──

    /**
     * With only one vehicle, there is no traffic to block it. The vehicle must always reach
     * its intended destination. Runs across multiple source/destination building pairs taken
     * from the full HardCodedCityGenerator layout to cover varied routes.
     */
    @Test
    fun singleVehicleGuaranteedArrivalAcrossMultipleSourceDestinationPairs() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val city = HardCodedCityGenerator().generate(Random(0))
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
                for (tick in 1..800) {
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
                assertTrue(arrived, "Vehicle from $sourceId to $destId never arrived within 800 ticks")

                if (++scenariosRun >= 25) break@outer
            }
        }
        assertTrue(scenariosRun > 0, "No valid source/destination pairs found — check HardCodedCityGenerator entrances")
    }

    // ── §5 economy: reward on arrival, elapsedTicks accounting ─────────────────

    /** Moving vehicle already parked on its destination entrance cell, with explicit travel times. */
    private fun arrivedVehicle(id: String, entrance: CellPos, edgeId: EdgeId, perfect: Int, elapsed: Int) =
        Vehicle(
            id = VehicleId(id),
            homeBuilding = BuildingId("home"),
            currentDestination = entrance,
            state = VehicleState.Moving(
                position = entrance,
                velocity = 1,
                stationaryTicks = 0,
                remainingRoute = listOf(edgeId),
                wholeRoute = listOf(edgeId),
                scheduledPerfectTravelTicks = perfect,
                elapsedTicks = elapsed,
            ),
        )

    // T-ECO-01: elapsed == perfect → efficiency 1.0 → full base reward.
    @Test
    fun economyFullRewardWhenElapsedEqualsPerfect() {
        val config = BalanceConfig()
        val edgeId = EdgeId("eco")
        val entrance = CellPos(edgeId, 2)
        val topology = singleEdgeTopologyWithEntrance(edgeId, cellCount = 3, entranceCellIndex = 2, buildingId = BuildingId("dst"))
        val logger = CapturingLogger()
        val engine = VehicleMovementEngineImpl(config, logger)

        val result = engine.tick(sessionWith(listOf(arrivedVehicle("v1", entrance, edgeId, perfect = 10, elapsed = 10)), config), topology, Random(0))

        val earned = logger.events.filterIsInstance<GameLogEvent.CurrencyEarned>().single()
        assertEquals(config.baseTripReward, earned.amount, 1e-3f)
        assertEquals(config.baseTripReward, earned.newTotal, 1e-3f)
        assertEquals(config.baseTripReward, result.inventory.currency, 1e-3f)
    }

    // T-ECO-02: elapsed == 2× perfect → efficiency 0.5 → half base reward.
    @Test
    fun economyHalfRewardAtDoublePerfectTime() {
        val config = BalanceConfig()
        val edgeId = EdgeId("eco")
        val entrance = CellPos(edgeId, 2)
        val topology = singleEdgeTopologyWithEntrance(edgeId, cellCount = 3, entranceCellIndex = 2, buildingId = BuildingId("dst"))
        val logger = CapturingLogger()
        val engine = VehicleMovementEngineImpl(config, logger)

        engine.tick(sessionWith(listOf(arrivedVehicle("v1", entrance, edgeId, perfect = 10, elapsed = 20)), config), topology, Random(0))

        val earned = logger.events.filterIsInstance<GameLogEvent.CurrencyEarned>().single()
        assertEquals(config.baseTripReward * 0.5f, earned.amount, 1e-3f)
    }

    // T-ECO-03: DestinationReached carries the Moving travel-time fields at arrival.
    @Test
    fun economyDestinationReachedCarriesTravelTimes() {
        val config = BalanceConfig()
        val edgeId = EdgeId("eco")
        val entrance = CellPos(edgeId, 2)
        val topology = singleEdgeTopologyWithEntrance(edgeId, cellCount = 3, entranceCellIndex = 2, buildingId = BuildingId("dst"))
        val logger = CapturingLogger()
        val engine = VehicleMovementEngineImpl(config, logger)

        engine.tick(sessionWith(listOf(arrivedVehicle("v1", entrance, edgeId, perfect = 7, elapsed = 13)), config), topology, Random(0))

        val reached = logger.events.filterIsInstance<GameLogEvent.DestinationReached>().single()
        assertEquals(7, reached.perfectTravelTicks)
        assertEquals(13, reached.elapsedTicks)
    }

    // T-ECO-04: elapsedTicks increments exactly once per NS tick.
    @Test
    fun economyElapsedTicksIncrementsOncePerTick() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val edgeId = EdgeId("long")
        val topology = singleEdgeTopology(edgeId, cellCount = 120)
        val engine = VehicleMovementEngineImpl(config, NoOpGameLogger)
        val vehicle = Vehicle(
            id = VehicleId("v1"),
            homeBuilding = BuildingId("home"),
            currentDestination = CellPos(edgeId, 119),
            state = VehicleState.Moving(
                position = CellPos(edgeId, 0),
                velocity = 1,
                stationaryTicks = 0,
                remainingRoute = listOf(edgeId),
                wholeRoute = listOf(edgeId),
                scheduledPerfectTravelTicks = 0,
                elapsedTicks = 0,
            ),
        )

        var state = sessionWith(listOf(vehicle), config)
        val n = 5
        repeat(n) { state = engine.tick(state, topology, Random(0)) }

        val moving = state.vehicles.single().state as VehicleState.Moving
        assertEquals(n, moving.elapsedTicks)
    }

    // T-ECO-05: scheduledPerfectTravelTicks is invariant across a trip (tick 1 == arrival).
    @Test
    fun economyScheduledPerfectTravelTicksIsInvariantAcrossTrip() {
        val config = BalanceConfig(dawdlingProbability = 0f, vMax = 5f)
        val edgeId = EdgeId("eco5")
        val entrance = CellPos(edgeId, 10)
        val topology = singleEdgeTopologyWithEntrance(edgeId, cellCount = 11, entranceCellIndex = 10, buildingId = BuildingId("dst"))
        val logger = CapturingLogger()
        val engine = VehicleMovementEngineImpl(config, logger)
        val vehicle = Vehicle(
            id = VehicleId("v1"),
            homeBuilding = BuildingId("home"),
            currentDestination = entrance,
            state = VehicleState.Moving(
                position = CellPos(edgeId, 0),
                velocity = 1,
                stationaryTicks = 0,
                remainingRoute = listOf(edgeId),
                wholeRoute = listOf(edgeId),
                scheduledPerfectTravelTicks = 42,
                elapsedTicks = 0,
            ),
        )

        var state = engine.tick(sessionWith(listOf(vehicle), config), topology, Random(0))
        assertEquals(42, (state.vehicles.single().state as VehicleState.Moving).scheduledPerfectTravelTicks)

        var ticks = 1
        while (state.vehicles.single().state is VehicleState.Moving && ticks < 100) {
            state = engine.tick(state, topology, Random(0))
            ticks++
        }
        val reached = logger.events.filterIsInstance<GameLogEvent.DestinationReached>().single()
        assertEquals(42, reached.perfectTravelTicks)
    }

    // T-ECO-08: two vehicles arriving in the same tick each earn, wallet accumulates both.
    @Test
    fun economyTwoArrivalsSameTickAccumulate() {
        val config = BalanceConfig()
        val edgeId = EdgeId("eco")
        val e1 = CellPos(edgeId, 2)
        val e2 = CellPos(edgeId, 4)
        val topology = singleEdgeTopology(edgeId, cellCount = 5).copy(
            entranceMap = mapOf(e1 to BuildingId("b1"), e2 to BuildingId("b2")),
            buildingEntrancesMap = mapOf(BuildingId("b1") to listOf(e1), BuildingId("b2") to listOf(e2)),
        )
        val logger = CapturingLogger()
        val engine = VehicleMovementEngineImpl(config, logger)
        val vehicles = listOf(
            arrivedVehicle("v1", e1, edgeId, perfect = 10, elapsed = 10),
            arrivedVehicle("v2", e2, edgeId, perfect = 10, elapsed = 10),
        )

        val result = engine.tick(sessionWith(vehicles, config), topology, Random(0))

        val earned = logger.events.filterIsInstance<GameLogEvent.CurrencyEarned>()
        assertEquals(2, earned.size)
        assertEquals(2f * config.baseTripReward, result.inventory.currency, 1e-3f)
    }

    private class CapturingLogger : GameLogger {
        val events = mutableListOf<GameLogEvent>()
        override fun log(event: GameLogEvent) { events.add(event) }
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
