package com.example.armeasure.state

import com.example.armeasure.math.MeasurementMath
import com.example.armeasure.math.MeasurementUnit
import com.example.armeasure.math.Vec3

enum class HitSource {
    DEPTH,
    PLANE,
    POINT_CLOUD,
    NONE,
}

enum class TrackingStatus(val prompt: String?) {
    TRACKING(null),
    INITIALIZING("Move your phone slowly to scan the area"),
    INSUFFICIENT_LIGHT("Move to a brighter area for accurate tracking"),
    EXCESSIVE_MOTION("Moving too fast — slow down to stabilize"),
    INSUFFICIENT_FEATURES("Point at a surface with more texture or edges"),
    CAMERA_UNAVAILABLE("Camera is currently unavailable"),
    PAUSED("Tracking paused — pan gently to recover"),
}

data class PinnedPoint(
    val id: String,
    val position: Vec3,
)

data class MeasurementSegment(
    val id: String,
    val startPointId: String,
    val endPointId: String,
    val start: Vec3,
    val end: Vec3,
    val distanceMeters: Float,
    val midpoint: Vec3,
)

data class ReticleTarget(
    val rawPosition: Vec3,
    val effectivePosition: Vec3,
    val hitSource: HitSource,
    val snappedToPointId: String? = null,
) {
    val isSnapped: Boolean get() = snappedToPointId != null
}

data class MeasurementUiState(
    val points: List<PinnedPoint> = emptyList(),
    val segments: List<MeasurementSegment> = emptyList(),
    val isPolygonClosed: Boolean = false,
    val trackingStatus: TrackingStatus = TrackingStatus.INITIALIZING,
    val reticleTarget: ReticleTarget? = null,
    val isDepthApiSupported: Boolean = false,
    val unit: MeasurementUnit = MeasurementUnit.METRIC,
) {
    /**
     * Freeze point placement whenever tracking is lost, no surface/depth hit exists,
     * or the current polygon is already closed.
     */
    val canAddPoint: Boolean
        get() = trackingStatus == TrackingStatus.TRACKING &&
            reticleTarget != null &&
            !isPolygonClosed

    val totalDistanceMeters: Float
        get() = segments.sumOf { it.distanceMeters.toDouble() }.toFloat()

    val livePreviewDistanceMeters: Float?
        get() {
            if (isPolygonClosed || trackingStatus != TrackingStatus.TRACKING) return null
            val lastPoint = points.lastOrNull() ?: return null
            val target = reticleTarget ?: return null
            return MeasurementMath.euclideanDistance(lastPoint.position, target.effectivePosition)
        }

    val polygonAreaSquareMeters: Float?
        get() = if (isPolygonClosed && points.size >= 3) {
            MeasurementMath.computePolygonAreaSquareMeters(points.map { it.position })
        } else {
            null
        }
}

sealed interface AddPointOutcome {
    data class AddedNewPoint(
        val point: PinnedPoint,
        val newSegment: MeasurementSegment?,
    ) : AddPointOutcome

    data class SnappedToExisting(
        val existingPoint: PinnedPoint,
        val newSegment: MeasurementSegment,
        val closedPolygon: Boolean,
    ) : AddPointOutcome

    data object Ignored : AddPointOutcome
}

/**
 * Pure Kotlin state machine for AR measurements.
 * Manages snapping, polygon closure, live preview, undo/clear, and tracking-loss gating.
 */
class MeasurementEngine(
    private val snapRadiusMeters: Float = MeasurementMath.DEFAULT_SNAP_RADIUS_METERS,
) {
    private var nextPointSeq = 1
    private var nextSegmentSeq = 1

    var state: MeasurementUiState = MeasurementUiState()
        private set

    fun setDepthApiSupported(supported: Boolean): MeasurementUiState {
        state = state.copy(isDepthApiSupported = supported)
        return state
    }

    fun onFrameUpdate(
        trackingStatus: TrackingStatus,
        rawHitPosition: Vec3?,
        hitSource: HitSource,
        updatedAnchorPositions: Map<String, Vec3> = emptyMap(),
    ): MeasurementUiState {
        val syncedPoints = if (updatedAnchorPositions.isEmpty()) {
            state.points
        } else {
            state.points.map { point ->
                val latest = updatedAnchorPositions[point.id]
                if (latest != null) point.copy(position = latest) else point
            }
        }

        val syncedSegments = if (updatedAnchorPositions.isEmpty()) {
            state.segments
        } else {
            val byId = syncedPoints.associateBy { it.id }
            state.segments.map { seg ->
                val startPos = byId[seg.startPointId]?.position ?: seg.start
                val endPos = byId[seg.endPointId]?.position ?: seg.end
                seg.copy(
                    start = startPos,
                    end = endPos,
                    distanceMeters = MeasurementMath.euclideanDistance(startPos, endPos),
                    midpoint = MeasurementMath.midpoint(startPos, endPos),
                )
            }
        }

        val reticle = if (trackingStatus == TrackingStatus.TRACKING && rawHitPosition != null) {
            // Allow snapping to existing points (excluding the immediately preceding point)
            val lastPointId = syncedPoints.lastOrNull()?.id
            val snapCandidates = syncedPoints
                .filter { it.id != lastPointId }
                .map { it.id to it.position }

            val snapMatch = if (!state.isPolygonClosed) {
                MeasurementMath.findSnapTarget(rawHitPosition, snapCandidates, snapRadiusMeters)
            } else {
                null
            }

            ReticleTarget(
                rawPosition = rawHitPosition,
                effectivePosition = snapMatch?.position ?: rawHitPosition,
                hitSource = hitSource,
                snappedToPointId = snapMatch?.pointId,
            )
        } else {
            null
        }

        state = state.copy(
            points = syncedPoints,
            segments = syncedSegments,
            trackingStatus = trackingStatus,
            reticleTarget = reticle,
        )
        return state
    }

    fun addPointFromReticle(): Pair<MeasurementUiState, AddPointOutcome> {
        if (!state.canAddPoint) return state to AddPointOutcome.Ignored
        val target = state.reticleTarget ?: return state to AddPointOutcome.Ignored

        val lastPoint = state.points.lastOrNull()

        // Case 1: Snapped to an existing point (e.g., closing a polygon onto point 0)
        if (target.snappedToPointId != null && lastPoint != null) {
            val snappedPoint = state.points.firstOrNull { it.id == target.snappedToPointId }
            if (snappedPoint != null && snappedPoint.id != lastPoint.id) {
                val segment = buildSegment(lastPoint, snappedPoint)
                val closesPolygon = state.points.size >= 3 && snappedPoint.id == state.points.first().id
                state = state.copy(
                    segments = state.segments + segment,
                    isPolygonClosed = closesPolygon,
                )
                return state to AddPointOutcome.SnappedToExisting(
                    existingPoint = snappedPoint,
                    newSegment = segment,
                    closedPolygon = closesPolygon,
                )
            }
        }

        // Case 2: Place a brand new anchor point
        val newPoint = PinnedPoint(
            id = "pt_${nextPointSeq++}",
            position = target.effectivePosition,
        )
        val newSegment = lastPoint?.let { buildSegment(it, newPoint) }
        state = state.copy(
            points = state.points + newPoint,
            segments = if (newSegment != null) state.segments + newSegment else state.segments,
        )
        return state to AddPointOutcome.AddedNewPoint(
            point = newPoint,
            newSegment = newSegment,
        )
    }

    fun undoLast(): MeasurementUiState {
        if (state.isPolygonClosed && state.segments.isNotEmpty()) {
            // Re-open polygon by removing only the closing segment
            state = state.copy(
                segments = state.segments.dropLast(1),
                isPolygonClosed = false,
            )
            return state
        }

        if (state.points.isEmpty()) return state

        val removedPoint = state.points.last()
        state = state.copy(
            points = state.points.dropLast(1),
            segments = state.segments.filterNot {
                it.startPointId == removedPoint.id || it.endPointId == removedPoint.id
            },
        )
        return state
    }

    fun clearAll(): MeasurementUiState {
        state = state.copy(
            points = emptyList(),
            segments = emptyList(),
            isPolygonClosed = false,
        )
        return state
    }

    fun toggleUnit(): MeasurementUiState {
        val next = if (state.unit == MeasurementUnit.METRIC) {
            MeasurementUnit.IMPERIAL
        } else {
            MeasurementUnit.METRIC
        }
        state = state.copy(unit = next)
        return state
    }

    private fun buildSegment(start: PinnedPoint, end: PinnedPoint): MeasurementSegment {
        return MeasurementSegment(
            id = "seg_${nextSegmentSeq++}",
            startPointId = start.id,
            endPointId = end.id,
            start = start.position,
            end = end.position,
            distanceMeters = MeasurementMath.euclideanDistance(start.position, end.position),
            midpoint = MeasurementMath.midpoint(start.position, end.position),
        )
    }
}
