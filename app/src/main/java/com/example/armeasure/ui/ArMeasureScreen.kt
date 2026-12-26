package com.example.armeasure.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.armeasure.ar.HitTestHelper
import com.example.armeasure.ar.HitTestHelper.toVec3
import com.example.armeasure.math.MeasurementMath
import com.example.armeasure.math.MeasurementUnit
import com.example.armeasure.math.Vec3
import com.example.armeasure.state.AddPointOutcome
import com.example.armeasure.state.HitSource
import com.example.armeasure.state.MeasurementEngine
import com.example.armeasure.state.MeasurementUiState
import com.example.armeasure.state.TrackingStatus
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.HitResult
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberViewNodeManager

@Composable
fun ArMeasureScreen() {
    val engine = rememberEngine()
    val materialLoader = rememberMaterialLoader(engine)
    val viewNodeManager = rememberViewNodeManager()

    val measurementEngine = remember { MeasurementEngine() }
    var uiState by remember { mutableStateOf(measurementEngine.state) }

    // Map from PinnedPoint.id -> live ARCore Anchor
    val activeAnchors = remember { mutableStateMapOf<String, Anchor>() }
    var latestCenterHit by remember { mutableStateOf<HitResult?>(null) }

    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }

    // Unlit materials stay crisp and legible under any room lighting
    val anchorMaterial = remember(materialLoader) {
        materialLoader.createUnlitColorInstance(Color(0xFFFFFFFF))
    }
    val snapAnchorMaterial = remember(materialLoader) {
        materialLoader.createUnlitColorInstance(Color(0xFF00E676))
    }
    val segmentMaterial = remember(materialLoader) {
        materialLoader.createUnlitColorInstance(Color(0xFF38BDF8))
    }
    val previewMaterial = remember(materialLoader) {
        materialLoader.createUnlitColorInstance(Color(0xFFFBBF24))
    }

    // Detach any remaining ARCore anchors when leaving the screen
    DisposableEffect(Unit) {
        onDispose {
            activeAnchors.values.forEach { runCatching { it.detach() } }
            activeAnchors.clear()
        }
    }

    fun placePointAtReticle() {
        val hit = latestCenterHit ?: return
        val (nextState, outcome) = measurementEngine.addPointFromReticle()
        when (outcome) {
            is AddPointOutcome.AddedNewPoint -> {
                val anchor = runCatching { hit.createAnchor() }.getOrNull()
                if (anchor != null) {
                    activeAnchors[outcome.point.id] = anchor
                    uiState = nextState
                } else {
                    // Roll back if ARCore failed to create an anchor on this frame
                    uiState = measurementEngine.undoLast()
                }
            }

            is AddPointOutcome.SnappedToExisting -> {
                // Reuses the existing ARCore anchor — no duplicate anchor needed
                uiState = nextState
            }

            AddPointOutcome.Ignored -> Unit
        }
    }

    fun undoLastPoint() {
        val beforeIds = uiState.points.map { it.id }.toSet()
        val afterState = measurementEngine.undoLast()
        val afterIds = afterState.points.map { it.id }.toSet()
        (beforeIds - afterIds).forEach { removedId ->
            activeAnchors.remove(removedId)?.let { runCatching { it.detach() } }
        }
        uiState = afterState
    }

    fun clearAllPoints() {
        activeAnchors.values.forEach { runCatching { it.detach() } }
        activeAnchors.clear()
        uiState = measurementEngine.clearAll()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                viewportWidthPx = size.width
                viewportHeightPx = size.height
            },
    ) {
        ARSceneView(
            modifier = Modifier.fillMaxSize(),
            engine = engine,
            materialLoader = materialLoader,
            viewNodeWindowManager = viewNodeManager,
            planeRenderer = true,
            sessionConfiguration = { session, config ->
                config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                config.focusMode = Config.FocusMode.AUTO
                config.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR

                val depthSupported = session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
                config.depthMode = if (depthSupported) {
                    Config.DepthMode.AUTOMATIC
                } else {
                    Config.DepthMode.DISABLED
                }
                uiState = measurementEngine.setDepthApiSupported(depthSupported)
            },
            onSessionUpdated = { _, frame ->
                val trackingStatus = HitTestHelper.mapTrackingStatus(frame.camera)

                // Sync live anchor poses so distances stay accurate if ARCore refines estimates
                val liveAnchorPositions = buildMap {
                    for ((id, anchor) in activeAnchors) {
                        if (anchor.trackingState == TrackingState.TRACKING) {
                            put(id, anchor.pose.toVec3())
                        }
                    }
                }

                val centerHit = if (trackingStatus == TrackingStatus.TRACKING) {
                    HitTestHelper.performCenterHitTest(frame, viewportWidthPx, viewportHeightPx)
                } else {
                    null
                }

                latestCenterHit = centerHit?.hitResult
                uiState = measurementEngine.onFrameUpdate(
                    trackingStatus = trackingStatus,
                    rawHitPosition = centerHit?.position,
                    hitSource = centerHit?.source ?: HitSource.NONE,
                    updatedAnchorPositions = liveAnchorPositions,
                )
            },
        ) {
            // 1. Pinned Anchor Markers (SphereNode inside AnchorNode)
            for (point in uiState.points) {
                val anchor = activeAnchors[point.id] ?: continue
                val isSnapTarget = uiState.reticleTarget?.snappedToPointId == point.id
                key(point.id) {
                    AnchorNode(anchor = anchor) {
                        SphereNode(
                            radius = if (isSnapTarget) 0.016f else 0.011f,
                            materialInstance = if (isSnapTarget) snapAnchorMaterial else anchorMaterial,
                        )
                    }
                }
            }

            // 2. Completed Segments (3D Cylinder + Floating Midpoint Label)
            for (segment in uiState.segments) {
                if (segment.distanceMeters < 0.002f) continue
                val euler = MeasurementMath.quaternionToEulerDegrees(
                    MeasurementMath.cylinderOrientation(segment.start, segment.end),
                )
                key(segment.id) {
                    CylinderNode(
                        radius = 0.0025f,
                        height = segment.distanceMeters,
                        materialInstance = segmentMaterial,
                        position = segment.midpoint.toScenePosition(),
                        rotation = Rotation(euler.x, euler.y, euler.z),
                    )
                    ViewNode(
                        windowManager = viewNodeManager,
                        unlit = true,
                        position = Position(
                            segment.midpoint.x,
                            segment.midpoint.y + 0.03f,
                            segment.midpoint.z,
                        ),
                    ) {
                        DistancePillBadge(
                            text = MeasurementMath.formatDistance(segment.distanceMeters, uiState.unit),
                        )
                    }
                }
            }

            // 3. Live Preview Line from Last Anchor to Current Center Reticle
            val lastPoint = uiState.points.lastOrNull()
            val reticle = uiState.reticleTarget
            if (lastPoint != null && reticle != null && !uiState.isPolygonClosed) {
                val previewDistance = MeasurementMath.euclideanDistance(
                    lastPoint.position,
                    reticle.effectivePosition,
                )
                if (previewDistance >= 0.005f) {
                    val mid = MeasurementMath.midpoint(lastPoint.position, reticle.effectivePosition)
                    val euler = MeasurementMath.quaternionToEulerDegrees(
                        MeasurementMath.cylinderOrientation(lastPoint.position, reticle.effectivePosition),
                    )
                    CylinderNode(
                        radius = 0.0018f,
                        height = previewDistance,
                        materialInstance = previewMaterial,
                        position = mid.toScenePosition(),
                        rotation = Rotation(euler.x, euler.y, euler.z),
                    )
                }
            }
        }

        // Fixed Center Reticle Overlay (more accurate than direct finger tapping)
        CenterReticle(
            modifier = Modifier.align(Alignment.Center),
            hasSurfaceHit = uiState.reticleTarget != null,
            isSnapped = uiState.reticleTarget?.isSnapped == true,
            isTracking = uiState.trackingStatus == TrackingStatus.TRACKING,
        )

        // Top HUD: Live Readout, Depth Badge, Unit Toggle
        TopMeasurementHud(
            state = uiState,
            onToggleUnit = { uiState = measurementEngine.toggleUnit() },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )

        // Tracking-Loss or Snap Coaching Banner
        val bannerMessage = when {
            uiState.trackingStatus.prompt != null -> uiState.trackingStatus.prompt
            uiState.reticleTarget?.isSnapped == true -> "Snapped to point — tap + to connect"
            uiState.isPolygonClosed -> "Polygon closed — tap Clear or Undo"
            uiState.reticleTarget == null -> "Aim at a surface or object edge"
            else -> null
        }

        AnimatedVisibility(
            visible = bannerMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 112.dp, start = 24.dp, end = 24.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (uiState.trackingStatus != TrackingStatus.TRACKING) {
                    Color(0xD9B91C1C)
                } else {
                    Color(0xCC0F172A)
                },
            ) {
                Text(
                    text = bannerMessage.orEmpty(),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Bottom Controls: Undo | Dedicated "+" Add Point FAB | Clear
        BottomControlBar(
            canAddPoint = uiState.canAddPoint,
            canUndo = uiState.points.isNotEmpty(),
            canClear = uiState.points.isNotEmpty(),
            isSnapped = uiState.reticleTarget?.isSnapped == true,
            onAddPoint = ::placePointAtReticle,
            onUndo = ::undoLastPoint,
            onClear = ::clearAllPoints,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        )
    }
}

@Composable
private fun TopMeasurementHud(
    state: MeasurementUiState,
    onToggleUnit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC0F172A),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                val primaryText = when {
                    state.polygonAreaSquareMeters != null -> {
                        "Area: ${MeasurementMath.formatArea(state.polygonAreaSquareMeters!!, state.unit)}"
                    }
                    state.livePreviewDistanceMeters != null -> {
                        MeasurementMath.formatDistance(state.livePreviewDistanceMeters!!, state.unit)
                    }
                    state.segments.isNotEmpty() -> {
                        MeasurementMath.formatDistance(state.totalDistanceMeters, state.unit)
                    }
                    else -> "0.0 cm"
                }

                Text(
                    text = primaryText,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                val subtitle = buildString {
                    if (state.segments.isNotEmpty()) {
                        append("Total: ")
                        append(MeasurementMath.formatDistance(state.totalDistanceMeters, state.unit))
                        append("  •  ")
                    }
                    append(
                        when (state.reticleTarget?.hitSource) {
                            HitSource.DEPTH -> "Depth Lock"
                            HitSource.PLANE -> "Plane Lock"
                            HitSource.POINT_CLOUD -> "Feature Lock"
                            else -> if (state.isDepthApiSupported) "Depth Ready" else "Scanning"
                        },
                    )
                }

                Text(
                    text = subtitle,
                    color = Color(0xFF94A3B8),
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            TextButton(onClick = onToggleUnit) {
                Icon(
                    imageVector = Icons.Default.Straighten,
                    contentDescription = "Toggle units",
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (state.unit == MeasurementUnit.METRIC) "METRIC" else "FT / IN",
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun CenterReticle(
    hasSurfaceHit: Boolean,
    isSnapped: Boolean,
    isTracking: Boolean,
    modifier: Modifier = Modifier,
) {
    val ringColor = when {
        !isTracking -> Color(0x88EF4444)
        isSnapped -> Color(0xFF00E676)
        hasSurfaceHit -> Color.White
        else -> Color(0x88FFFFFF)
    }

    Canvas(modifier = modifier.size(44.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val outerRadius = if (isSnapped) size.minDimension * 0.46f else size.minDimension * 0.36f

        drawCircle(
            color = ringColor,
            radius = outerRadius,
            center = center,
            style = Stroke(width = if (isSnapped) 5f else 3.5f),
        )
        drawCircle(
            color = ringColor,
            radius = 4.5f,
            center = center,
        )
    }
}

@Composable
private fun BottomControlBar(
    canAddPoint: Boolean,
    canUndo: Boolean,
    canClear: Boolean,
    isSnapped: Boolean,
    onAddPoint: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        FilledTonalIconButton(
            onClick = onUndo,
            enabled = canUndo,
            modifier = Modifier.size(52.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Undo,
                contentDescription = "Undo last point",
            )
        }

        FloatingActionButton(
            onClick = { if (canAddPoint) onAddPoint() },
            shape = CircleShape,
            containerColor = when {
                !canAddPoint -> Color(0x66475569)
                isSnapped -> Color(0xFF00E676)
                else -> Color(0xFF38BDF8)
            },
            contentColor = if (canAddPoint) Color(0xFF0F172A) else Color(0xFF94A3B8),
            modifier = Modifier.size(68.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "Add measurement point",
                modifier = Modifier.size(32.dp),
            )
        }

        FilledTonalIconButton(
            onClick = onClear,
            enabled = canClear,
            modifier = Modifier.size(52.dp),
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = "Clear measurements",
            )
        }
    }
}

@Composable
private fun DistancePillBadge(text: String) {
    Box(
        modifier = Modifier
            .background(Color(0xE60F172A), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun Vec3.toScenePosition(): Position = Position(x, y, z)
