package com.example.armeasure.ar

import com.example.armeasure.math.Vec3
import com.example.armeasure.state.HitSource
import com.example.armeasure.state.TrackingStatus
import com.google.ar.core.Camera
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState

data class CenterHitResult(
    val hitResult: HitResult,
    val position: Vec3,
    val source: HitSource,
)

object HitTestHelper {

    fun Pose.toVec3(): Vec3 = Vec3(tx(), ty(), tz())

    fun mapTrackingStatus(camera: Camera): TrackingStatus {
        return when (camera.trackingState) {
            TrackingState.TRACKING -> TrackingStatus.TRACKING
            TrackingState.PAUSED -> when (camera.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> TrackingStatus.INSUFFICIENT_LIGHT
                TrackingFailureReason.EXCESSIVE_MOTION -> TrackingStatus.EXCESSIVE_MOTION
                TrackingFailureReason.INSUFFICIENT_FEATURES -> TrackingStatus.INSUFFICIENT_FEATURES
                TrackingFailureReason.CAMERA_UNAVAILABLE -> TrackingStatus.CAMERA_UNAVAILABLE
                TrackingFailureReason.BAD_STATE -> TrackingStatus.PAUSED
                TrackingFailureReason.NONE -> TrackingStatus.INITIALIZING
                else -> TrackingStatus.PAUSED
            }
            TrackingState.STOPPED -> TrackingStatus.PAUSED
        }
    }

    /**
     * Casts a ray from the viewport center and selects the highest-accuracy hit:
     * 1. DepthPoint (ARCore Depth API — hits edges, corners, narrow 3D geometry)
     * 2. Tracked, unsubsumed Plane inside its detected polygon
     * 3. Oriented feature Point (fallback before planes stabilize)
     */
    fun performCenterHitTest(
        frame: Frame,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
    ): CenterHitResult? {
        if (viewportWidthPx <= 0 || viewportHeightPx <= 0) return null
        if (frame.camera.trackingState != TrackingState.TRACKING) return null

        val centerX = viewportWidthPx * 0.5f
        val centerY = viewportHeightPx * 0.5f
        val hits = frame.hitTest(centerX, centerY)
        if (hits.isEmpty()) return null

        var planeFallback: HitResult? = null
        var pointFallback: HitResult? = null

        for (hit in hits) {
            val trackable = hit.trackable
            when {
                trackable is DepthPoint && trackable.trackingState == TrackingState.TRACKING -> {
                    return CenterHitResult(
                        hitResult = hit,
                        position = hit.hitPose.toVec3(),
                        source = HitSource.DEPTH,
                    )
                }

                trackable is Plane &&
                    trackable.trackingState == TrackingState.TRACKING &&
                    trackable.subsumedBy == null &&
                    trackable.isPoseInPolygon(hit.hitPose) -> {
                    if (planeFallback == null) planeFallback = hit
                }

                trackable is Point &&
                    trackable.trackingState == TrackingState.TRACKING &&
                    trackable.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL -> {
                    if (pointFallback == null) pointFallback = hit
                }
            }
        }

        planeFallback?.let {
            return CenterHitResult(
                hitResult = it,
                position = it.hitPose.toVec3(),
                source = HitSource.PLANE,
            )
        }

        pointFallback?.let {
            return CenterHitResult(
                hitResult = it,
                position = it.hitPose.toVec3(),
                source = HitSource.POINT_CLOUD,
            )
        }

        return null
    }
}
