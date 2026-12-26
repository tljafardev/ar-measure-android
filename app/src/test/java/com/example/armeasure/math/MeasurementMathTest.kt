package com.example.armeasure.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sqrt

class MeasurementMathTest {

    @Test
    fun euclideanDistance_3D_matchesPythagoreanTheorem() {
        val a = Vec3(1f, 2f, 3f)
        val b = Vec3(4f, 6f, 3f)
        assertEquals(5f, MeasurementMath.euclideanDistance(a, b), 1e-5f)

        val c = Vec3(0f, 0f, 0f)
        val d = Vec3(1f, 1f, 1f)
        assertEquals(sqrt(3f), MeasurementMath.euclideanDistance(c, d), 1e-5f)
    }

    @Test
    fun midpoint_computesExactCenter() {
        val mid = MeasurementMath.midpoint(Vec3(0f, 2f, -4f), Vec3(4f, 6f, 2f))
        assertEquals(Vec3(2f, 4f, -1f), mid)
    }

    @Test
    fun cylinderOrientation_handlesUpDownAndHorizontalVectors() {
        // +Y aligned -> identity quaternion
        val qUp = MeasurementMath.cylinderOrientation(Vec3(0f, 0f, 0f), Vec3(0f, 2f, 0f))
        assertEquals(0f, qUp.x, 1e-4f)
        assertEquals(0f, qUp.y, 1e-4f)
        assertEquals(0f, qUp.z, 1e-4f)
        assertEquals(1f, qUp.w, 1e-4f)

        // -Y antiparallel -> 180 deg around +X
        val qDown = MeasurementMath.cylinderOrientation(Vec3(0f, 2f, 0f), Vec3(0f, 0f, 0f))
        assertEquals(1f, qDown.x, 1e-4f)
        assertEquals(0f, qDown.w, 1e-4f)

        // +X horizontal -> unit quaternion
        val qHoriz = MeasurementMath.cylinderOrientation(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f))
        val norm = sqrt(qHoriz.x * qHoriz.x + qHoriz.y * qHoriz.y + qHoriz.z * qHoriz.z + qHoriz.w * qHoriz.w)
        assertEquals(1f, norm, 1e-4f)
    }

    @Test
    fun findSnapTarget_returnsNearestPointWithinRadius() {
        val existing = listOf(
            "pt_1" to Vec3(0f, 0f, 0f),
            "pt_2" to Vec3(1f, 0f, 0f),
        )

        val hitWithin2cm = MeasurementMath.findSnapTarget(
            candidate = Vec3(0.015f, 0.01f, 0f),
            existingPoints = existing,
            snapRadiusMeters = 0.025f,
        )
        assertNotNull(hitWithin2cm)
        assertEquals("pt_1", hitWithin2cm!!.pointId)

        val hitOutsideRadius = MeasurementMath.findSnapTarget(
            candidate = Vec3(0.10f, 0f, 0f),
            existingPoints = existing,
            snapRadiusMeters = 0.025f,
        )
        assertNull(hitOutsideRadius)
    }

    @Test
    fun computePolygonArea_worksOnHorizontalAndVerticalPlanes() {
        // 2m x 3m rectangle on horizontal floor (XZ plane) -> 6 m^2
        val floorRect = listOf(
            Vec3(0f, 0f, 0f),
            Vec3(2f, 0f, 0f),
            Vec3(2f, 0f, 3f),
            Vec3(0f, 0f, 3f),
        )
        assertEquals(6f, MeasurementMath.computePolygonAreaSquareMeters(floorRect), 1e-4f)

        // 1.5m x 2m rectangle on vertical wall (XY plane) -> 3 m^2
        val wallRect = listOf(
            Vec3(0f, 0f, -1f),
            Vec3(1.5f, 0f, -1f),
            Vec3(1.5f, 2f, -1f),
            Vec3(0f, 2f, -1f),
        )
        assertEquals(3f, MeasurementMath.computePolygonAreaSquareMeters(wallRect), 1e-4f)
    }

    @Test
    fun formatDistance_supportsMetricAndImperial() {
        assertEquals("5.0 mm", MeasurementMath.formatDistance(0.005f, MeasurementUnit.METRIC))
        assertEquals("42.5 cm", MeasurementMath.formatDistance(0.425f, MeasurementUnit.METRIC))
        assertEquals("1.85 m", MeasurementMath.formatDistance(1.85f, MeasurementUnit.METRIC))

        assertEquals("10.0 in", MeasurementMath.formatDistance(0.254f, MeasurementUnit.IMPERIAL))
        assertEquals("3' 3.4\"", MeasurementMath.formatDistance(1.0f, MeasurementUnit.IMPERIAL))
    }
}
