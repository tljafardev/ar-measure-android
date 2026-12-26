package com.example.armeasure.math

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Lightweight 3D vector in ARCore world space (meters, right-handed Y-up).
 * Kept independent of Filament/SceneView JNI so all geometry is unit-testable on the JVM.
 */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)

    fun length(): Float = sqrt(x * x + y * y + z * z)

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 1f, 0f)
    }

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    companion object {
        val UP = Vec3(0f, 1f, 0f)
        val RIGHT = Vec3(1f, 0f, 0f)
    }
}

data class Quat(
    val x: Float,
    val y: Float,
    val z: Float,
    val w: Float,
)

data class SnapMatch(
    val pointId: String,
    val position: Vec3,
    val distanceMeters: Float,
)

enum class MeasurementUnit {
    METRIC,
    IMPERIAL,
}

object MeasurementMath {

    /** Default 2.5 cm snap radius for closing polygons cleanly without tiny gaps. */
    const val DEFAULT_SNAP_RADIUS_METERS = 0.025f

    /**
     * Straight-line 3D Euclidean distance in meters:
     * sqrt((x2 - x1)^2 + (y2 - y1)^2 + (z2 - z1)^2)
     */
    fun euclideanDistance(a: Vec3, b: Vec3): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    fun midpoint(a: Vec3, b: Vec3): Vec3 = Vec3(
        (a.x + b.x) * 0.5f,
        (a.y + b.y) * 0.5f,
        (a.z + b.z) * 0.5f,
    )

    /**
     * Computes a unit quaternion that rotates the local +Y axis (default cylinder axis)
     * to align with the segment from [from] to [to].
     */
    fun cylinderOrientation(from: Vec3, to: Vec3): Quat {
        val dir = (to - from).normalized()
        val up = Vec3.UP
        val dot = up.dot(dir).coerceIn(-1f, 1f)

        return when {
            // Nearly aligned with +Y
            dot > 0.9999f -> Quat(0f, 0f, 0f, 1f)
            // Nearly opposite (-Y): rotate 180 deg around +X
            dot < -0.9999f -> Quat(1f, 0f, 0f, 0f)
            else -> {
                val axis = up.cross(dir)
                val w = 1f + dot
                val len = sqrt(axis.x * axis.x + axis.y * axis.y + axis.z * axis.z + w * w)
                Quat(axis.x / len, axis.y / len, axis.z / len, w / len)
            }
        }
    }

    /**
     * Converts a unit quaternion to XYZ Euler angles in degrees (matching SceneView Rotation).
     */
    fun quaternionToEulerDegrees(q: Quat): Vec3 {
        val sinrCosp = 2f * (q.w * q.x + q.y * q.z)
        val cosrCosp = 1f - 2f * (q.x * q.x + q.y * q.y)
        val roll = atan2(sinrCosp, cosrCosp)

        val sinp = (2f * (q.w * q.y - q.z * q.x)).coerceIn(-1f, 1f)
        val pitch = asin(sinp)

        val sinyCosp = 2f * (q.w * q.z + q.x * q.y)
        val cosyCosp = 1f - 2f * (q.y * q.y + q.z * q.z)
        val yaw = atan2(sinyCosp, cosyCosp)

        val radToDeg = (180.0 / PI).toFloat()
        return Vec3(roll * radToDeg, pitch * radToDeg, yaw * radToDeg)
    }

    /**
     * Finds the closest existing anchor within [snapRadiusMeters], if any.
     */
    fun findSnapTarget(
        candidate: Vec3,
        existingPoints: List<Pair<String, Vec3>>,
        snapRadiusMeters: Float = DEFAULT_SNAP_RADIUS_METERS,
    ): SnapMatch? {
        var best: SnapMatch? = null
        for ((id, pos) in existingPoints) {
            val d = euclideanDistance(candidate, pos)
            if (d <= snapRadiusMeters && (best == null || d < best.distanceMeters)) {
                best = SnapMatch(pointId = id, position = pos, distanceMeters = d)
            }
        }
        return best
    }

    /**
     * Computes the area (in m^2) of a closed 3D planar polygon using Newell's method.
     * Works on horizontal floors, vertical walls, and angled surfaces.
     */
    fun computePolygonAreaSquareMeters(vertices: List<Vec3>): Float {
        if (vertices.size < 3) return 0f

        // Translate relative to the first vertex for numerical stability
        val origin = vertices.first()
        var nx = 0f
        var ny = 0f
        var nz = 0f

        for (i in 1 until vertices.size - 1) {
            val v1 = vertices[i] - origin
            val v2 = vertices[i + 1] - origin
            val c = v1.cross(v2)
            nx += c.x
            ny += c.y
            nz += c.z
        }

        return 0.5f * sqrt(nx * nx + ny * ny + nz * nz)
    }

    fun formatDistance(meters: Float, unit: MeasurementUnit): String {
        val safeMeters = abs(meters)
        return when (unit) {
            MeasurementUnit.METRIC -> when {
                safeMeters < 0.01f -> String.format(Locale.US, "%.1f mm", safeMeters * 1000f)
                safeMeters < 1.0f -> String.format(Locale.US, "%.1f cm", safeMeters * 100f)
                else -> String.format(Locale.US, "%.2f m", safeMeters)
            }

            MeasurementUnit.IMPERIAL -> {
                val totalInches = safeMeters * 39.37008f
                if (totalInches < 12f) {
                    String.format(Locale.US, "%.1f in", totalInches)
                } else {
                    val feet = floor(totalInches / 12f).toInt()
                    val remInches = totalInches - feet * 12f
                    String.format(Locale.US, "%d' %.1f\"", feet, remInches)
                }
            }
        }
    }

    fun formatArea(squareMeters: Float, unit: MeasurementUnit): String {
        val safeArea = abs(squareMeters)
        return when (unit) {
            MeasurementUnit.METRIC -> String.format(Locale.US, "%.2f m²", safeArea)
            MeasurementUnit.IMPERIAL -> String.format(Locale.US, "%.2f ft²", safeArea * 10.76391f)
        }
    }
}
