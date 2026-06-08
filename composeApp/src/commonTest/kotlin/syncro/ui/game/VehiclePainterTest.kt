package syncro.ui.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.vehicle.VehicleState

class VehiclePainterTest {

    // Straight horizontal LaneGeometry from x=xStart to x=xStart+length, y=yConst.
    private fun hLane(edgeId: EdgeId, xStart: Float, length: Float, yConst: Float = 0f): LaneGeometry =
        LaneGeometry(
            edgeId = edgeId,
            points = listOf(
                PathPoint(0f, xStart, yConst, 0f),
                PathPoint(0.5f, xStart + length * 0.5f, yConst, 0f),
                PathPoint(1f, xStart + length, yConst, 0f),
            ),
        )

    // Straight vertical LaneGeometry from y=0 to y=length at x=xConst.
    private fun vLane(edgeId: EdgeId, length: Float, xConst: Float = 0f): LaneGeometry =
        LaneGeometry(
            edgeId = edgeId,
            points = listOf(
                PathPoint(0f, xConst, 0f, 0f),
                PathPoint(0.5f, xConst, length * 0.5f, 0f),
                PathPoint(1f, xConst, length, 0f),
            ),
        )

    private fun moving(edgeId: EdgeId, cell: Int, velocity: Int, route: List<EdgeId>) =
        VehicleState.Moving(CellPos(edgeId, cell), velocity = velocity, remainingRoute = route, wholeRoute = route, scheduledPerfectTravelTicks = 0)

    // T035: when both states share the same arc-length position (velocity=0, same cell),
    //       arcLengthHermite must return the same frame at all t values — no lunge-and-return.
    @Test
    fun v0AntiovershootGuard() {
        val id = EdgeId("e1")
        val geom = hLane(id, 0f, 3f)
        val geometry = GeometryCache(mapOf(id to geom), emptyMap())
        val path = VehicleRenderedPath(
            routeSignature = listOf(id),
            edgeStartArcLengths = floatArrayOf(0f, 3f),
            arcLengthPerCell = floatArrayOf(1f),
            totalArcLength = 3f,
        )
        val state = moving(id, 1, 0, listOf(id))
        val f0 = arcLengthHermite(state, state, 0, 0, 0f, path, geometry)
        val f1 = arcLengthHermite(state, state, 0, 0, 0.5f, path, geometry)
        val f2 = arcLengthHermite(state, state, 0, 0, 1f, path, geometry)
        assertEquals(f0.x, f1.x, 1e-5f, "x must be identical at t=0 and t=0.5")
        assertEquals(f0.x, f2.x, 1e-5f, "x must be identical at t=0 and t=1")
        assertEquals(f0.y, f1.y, 1e-5f, "y must be identical at t=0 and t=0.5")
        assertEquals(f0.y, f2.y, 1e-5f, "y must be identical at t=0 and t=1")
    }

    // T036: velocity-0 departure ease-in — prev stopped, next moving one cell forward.
    //       t=0 must land at prev position, t=1 at next position, t=0.5 strictly between them.
    @Test
    fun velocity0DepartureEaseIn() {
        val id = EdgeId("e1")
        val route = listOf(id)
        val geom = hLane(id, 0f, 3f)
        val geometry = GeometryCache(mapOf(id to geom), emptyMap())
        // 3 cells, arcLengthPerCell=1: cell-0 centre at s=0.5, cell-1 centre at s=1.5.
        val path = VehicleRenderedPath(
            routeSignature = route,
            edgeStartArcLengths = floatArrayOf(0f, 3f),
            arcLengthPerCell = floatArrayOf(1f),
            totalArcLength = 3f,
        )
        val prev = moving(id, 0, 0, route)
        val next = moving(id, 1, 1, route)

        val fAt0 = arcLengthHermite(prev, next, 0, 0, 0f, path, geometry)
        val fAt1 = arcLengthHermite(prev, next, 0, 0, 1f, path, geometry)
        val fMid = arcLengthHermite(prev, next, 0, 0, 0.5f, path, geometry)

        // t=0 → prev cell centre (x=0.5 on a [0,3] horizontal lane)
        assertEquals(0.5f, fAt0.x, 0.01f, "t=0 must be at prev position")
        // t=1 → next cell centre (x=1.5)
        assertEquals(1.5f, fAt1.x, 0.01f, "t=1 must be at next position")
        // t=0.5 strictly between
        assertTrue(fMid.x > fAt0.x, "t=0.5 must be ahead of t=0")
        assertTrue(fMid.x < fAt1.x, "t=0.5 must be behind t=1")
    }

    // T037: multi-edge interpolation — vehicle traverses from E1-cell-2 to E3-cell-1 in one tick,
    //       crossing E2 entirely. Verifies correct edge placement at t=0, 0.2, and 1.
    @Test
    fun multiEdgeInterpolationCorrectness() {
        val e1 = EdgeId("e1")
        val e2 = EdgeId("e2")
        val e3 = EdgeId("e3")
        val route = listOf(e1, e2, e3)
        // E1: horizontal 0→3 at y=0; E2: vertical 0→2 at x=5; E3: horizontal 0→4 at y=10.
        val geomE1 = hLane(e1, 0f, 3f, yConst = 0f)
        val geomE2 = vLane(e2, 2f, xConst = 5f)
        val geomE3 = hLane(e3, 0f, 4f, yConst = 10f)
        val geometry = GeometryCache(mapOf(e1 to geomE1, e2 to geomE2, e3 to geomE3), emptyMap())
        // Arc lengths: E1=3, E2=2, E3=4. edgeStartArcLengths=[0,3,5,9].
        val path = VehicleRenderedPath(
            routeSignature = route,
            edgeStartArcLengths = floatArrayOf(0f, 3f, 5f, 9f),
            arcLengthPerCell = floatArrayOf(1f, 2f / 3f, 4f / 3f),
            totalArcLength = 9f,
        )
        // prev: E1 cell=2 velocity=5 → sN = 2.5; next: E3 cell=1 velocity=5 → sNext = 7.0
        val prev = moving(e1, 2, 5, route)
        val next = moving(e3, 1, 5, route)

        val fAt0 = arcLengthHermite(prev, next, 0, 2, 0f, path, geometry)
        val fAt02 = arcLengthHermite(prev, next, 0, 2, 0.2f, path, geometry)
        val fAt1 = arcLengthHermite(prev, next, 0, 2, 1f, path, geometry)

        // t=0 → on E1: y=0, x ≈ 2.5
        assertEquals(0f, fAt0.y, 0.01f, "t=0 must be on E1 (y=0)")
        assertEquals(2.5f, fAt0.x, 0.01f, "t=0 must be at E1-cell-2 centre (x=2.5)")
        // t=0.2 → inside E2: x=5 (E2 is vertical at x=5)
        assertEquals(5f, fAt02.x, 0.01f, "t=0.2 must be on E2 (x=5)")
        // t=1 → on E3: y=10, localProg=0.5 → x=2
        assertEquals(10f, fAt1.y, 0.01f, "t=1 must be on E3 (y=10)")
        assertEquals(2f, fAt1.x, 0.01f, "t=1 must be at E3-cell-1 centre (x=2)")

        // s(t) is monotone: verify hermite1D values are strictly increasing over [0,1]
        val sN = path.arcLengthAt(0, 2)    // 2.5
        val sNext = path.arcLengthAt(2, 1) // 7.0
        val (m0, m1) = fritschCarlsonClamp(
            m0 = 5 * path.arcLengthPerCell[0] * VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE,
            m1 = 5 * path.arcLengthPerCell[2] * VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE,
            secant = sNext - sN,
        )
        var prevS = Float.NEGATIVE_INFINITY
        for (step in 0..10) {
            val tVal = step / 10f
            val s = hermite1D(sN, sNext, m0, m1, tVal)
            assertTrue(s >= prevS, "s(t) must be non-decreasing at t=$tVal: $s >= $prevS")
            prevS = s
        }
    }

    // T039: near-full-cycle route — first and last edges share the same EdgeId.
    //       indexOf returns the first occurrence (index 0) for the last edge, causing
    //       sNext < sN and the Hermite to sweep the vehicle backward through the whole route.
    //       The fix: wholeRoute.size - remainingRoute.size gives the correct last-occurrence index.
    @Test
    fun nearFullCycleRouteUsesCorrectRouteIndex() {
        val e1 = EdgeId("e1")
        val e2 = EdgeId("e2")
        // Route [e1, e2, e1]: e1 appears at index 0 and index 2 (near-full-cycle).
        val wholeRoute = listOf(e1, e2, e1)
        // e1: x ∈ [0,3] at y=0 (arc=3); e2: x ∈ [3,7] at y=0 (arc=4).
        // edgeStartArcLengths=[0,3,7,10]; arcLengthPerCell: e1→1, e2→4/3, e1→1.
        val geomE1 = hLane(e1, 0f, 3f, yConst = 0f)
        val geomE2 = hLane(e2, 3f, 4f, yConst = 0f)
        val geometry = GeometryCache(mapOf(e1 to geomE1, e2 to geomE2), emptyMap())
        val path = VehicleRenderedPath(
            routeSignature = wholeRoute,
            edgeStartArcLengths = floatArrayOf(0f, 3f, 7f, 10f),
            arcLengthPerCell = floatArrayOf(1f, 4f / 3f, 1f),
            totalArcLength = 10f,
        )
        // prevState: on e2 (index 1), cell=2 → sN ≈ 6.33; remainingRoute=[e2,e1].
        val prevState = VehicleState.Moving(
            position = CellPos(e2, 2),
            velocity = 1,
            remainingRoute = listOf(e2, e1),
            wholeRoute = wholeRoute,
            scheduledPerfectTravelTicks = 0,
        )
        // nextState: on LAST e1 (index 2), cell=0 → sNext_correct=7.5; remainingRoute=[e1].
        val nextState = VehicleState.Moving(
            position = CellPos(e1, 0),
            velocity = 1,
            remainingRoute = listOf(e1),
            wholeRoute = wholeRoute,
            scheduledPerfectTravelTicks = 0,
        )

        // Correct index = wholeRoute.size - remainingRoute.size; indexOf returns first occurrence (0).
        val nextIdx_correct = nextState.wholeRoute.size - nextState.remainingRoute.size  // 2
        val nextIdx_wrong   = path.routeSignature.indexOf(nextState.position.edgeId)      // 0

        assertEquals(2, nextIdx_correct, "correct next index must be last occurrence (2)")
        assertEquals(0, nextIdx_wrong,   "indexOf returns first occurrence (0) — the bug")

        // prevIdx is unambiguous (e2 appears only once).
        val prevIdx = prevState.wholeRoute.size - prevState.remainingRoute.size  // 1

        // At t=0.5: with correct indices sNext>sN (forward); with wrong nextIdx sNext<sN (backward).
        // Forward: vehicle has advanced past prevState x≈6.33, so x > 6 on e2 near its end.
        // Backward (bug): vehicle swept back to near the start of e2, so x < 4.
        val correctFrame = arcLengthHermite(prevState, nextState, prevIdx, nextIdx_correct, 0.5f, path, geometry)
        val wrongFrame   = arcLengthHermite(prevState, nextState, prevIdx, nextIdx_wrong,   0.5f, path, geometry)

        assertTrue(correctFrame.x > 6f, "correct index: vehicle must have advanced past prevState (x>6), got ${correctFrame.x}")
        assertTrue(wrongFrame.x   < 4f, "wrong index (indexOf): vehicle is swept backward to near route start (x<4), got ${wrongFrame.x}")
    }

    // T038: fritschCarlsonClamp with large tangents (sum would exceed 3×secant) reduces them,
    //       and the resulting hermite1D stays within [s0, s1].
    @Test
    fun monotoneClampPreventsOvershoot() {
        val (m0, m1) = fritschCarlsonClamp(10f, 10f, 1f)
        assertTrue(m0 / 1f + m1 / 1f <= 3f + 1e-5f, "scaled sum must be ≤ 3×secant")
        val s0 = 0f
        val s1 = 1f
        for (step in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val s = hermite1D(s0, s1, m0, m1, step)
            assertTrue(s >= s0 - 1e-5f, "s($step)=$s must be ≥ s0=$s0")
            assertTrue(s <= s1 + 1e-5f, "s($step)=$s must be ≤ s1=$s1")
        }
    }
}
