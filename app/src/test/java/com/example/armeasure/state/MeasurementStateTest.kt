package com.example.armeasure.state

import com.example.armeasure.math.MeasurementUnit
import com.example.armeasure.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementStateTest {

    @Test
    fun trackingLoss_freezesPointPlacement() {
        val engine = MeasurementEngine()

        // Tracking lost -> reticle cleared and cannot place point
        val lostState = engine.onFrameUpdate(
            trackingStatus = TrackingStatus.EXCESSIVE_MOTION,
            rawHitPosition = Vec3(0f, 0f, -1f),
            hitSource = HitSource.DEPTH,
        )
        assertFalse(lostState.canAddPoint)
        assertNull(lostState.reticleTarget)

        val (_, outcome) = engine.addPointFromReticle()
        assertEquals(AddPointOutcome.Ignored, outcome)
    }

    @Test
    fun placingThreePointsAndSnappingToFirst_closesPolygonAndComputesArea() {
        val engine = MeasurementEngine(snapRadiusMeters = 0.03f)

        // Point 1: (0, 0, 0)
        engine.onFrameUpdate(TrackingStatus.TRACKING, Vec3(0f, 0f, 0f), HitSource.DEPTH)
        val (_, o1) = engine.addPointFromReticle()
        assertTrue(o1 is AddPointOutcome.AddedNewPoint)

        // Point 2: (2, 0, 0)
        engine.onFrameUpdate(TrackingStatus.TRACKING, Vec3(2f, 0f, 0f), HitSource.DEPTH)
        val (s2, o2) = engine.addPointFromReticle()
        assertTrue(o2 is AddPointOutcome.AddedNewPoint)
        assertEquals(1, s2.segments.size)
        assertEquals(2f, s2.totalDistanceMeters, 1e-4f)

        // Point 3: (2, 0, 2)
        engine.onFrameUpdate(TrackingStatus.TRACKING, Vec3(2f, 0f, 2f), HitSource.PLANE)
        engine.addPointFromReticle()

        // Aim within 1.5 cm of Point 1 -> should snap and close triangle
        val snapState = engine.onFrameUpdate(TrackingStatus.TRACKING, Vec3(0.015f, 0f, 0f), HitSource.DEPTH)
        assertTrue(snapState.reticleTarget?.isSnapped == true)
        assertEquals("pt_1", snapState.reticleTarget?.snappedToPointId)

        val (closedState, oClose) = engine.addPointFromReticle()
        assertTrue(oClose is AddPointOutcome.SnappedToExisting)
        assertTrue((oClose as AddPointOutcome.SnappedToExisting).closedPolygon)
        assertTrue(closedState.isPolygonClosed)
        assertFalse(closedState.canAddPoint)
        assertNotNull(closedState.polygonAreaSquareMeters)
        // Right triangle with legs 2m and 2m -> area = 2.0 m^2
        assertEquals(2f, closedState.polygonAreaSquareMeters!!, 1e-4f)
    }

    @Test
    fun undoAndClear_restorePreviousStateCleanly() {
        val engine = MeasurementEngine()

        engine.onFrameUpdate(TrackingStatus.TRACKING, Vec3(0f, 0f, 0f), HitSource.DEPTH)
        engine.addPointFromReticle()
        engine.onFrameUpdate(TrackingStatus.TRACKING, Vec3(1f, 0f, 0f), HitSource.DEPTH)
        engine.addPointFromReticle()

        assertEquals(2, engine.state.points.size)
        assertEquals(1, engine.state.segments.size)

        val afterUndo = engine.undoLast()
        assertEquals(1, afterUndo.points.size)
        assertEquals(0, afterUndo.segments.size)

        val afterClear = engine.clearAll()
        assertTrue(afterClear.points.isEmpty())
        assertTrue(afterClear.segments.isEmpty())
    }

    @Test
    fun toggleUnit_switchesBetweenMetricAndImperial() {
        val engine = MeasurementEngine()
        assertEquals(MeasurementUnit.METRIC, engine.state.unit)
        assertEquals(MeasurementUnit.IMPERIAL, engine.toggleUnit().unit)
        assertEquals(MeasurementUnit.METRIC, engine.toggleUnit().unit)
    }
}
