# AR Measure (Native Android — Kotlin + ARCore + SceneView 4.x)

A production-structured Native Android AR measurement app built with **Kotlin**, **Jetpack Compose**, **ARCore**, and **SceneView 4.18.0** (Filament-backed).

## Features
- **Depth-First Center Raycasting** (`HitTestHelper.kt`): Casts a ray from the viewport center every frame, prioritizing ARCore `DepthPoint` (hits edges, corners, and narrow geometry) before falling back to tracked `Plane` polygons and oriented feature points.
- **Fixed Center Reticle + Dedicated `+` Button** (`ArMeasureScreen.kt`): Eliminates finger occlusion from direct glass tapping.
- **Real-World Anchoring & Pose Sync**: Pins an ARCore `Anchor` at each placed point and syncs refined anchor poses on every frame so distances remain accurate as ARCore maps the environment.
- **3D Measurement Rendering**:
  - `AnchorNode` + `SphereNode` markers at each pinned vertex
  - `CylinderNode` connecting rods oriented via quaternion alignment (`MeasurementMath.cylinderOrientation`)
  - Live preview rod from the last anchor to the center reticle
  - Floating midpoint distance badges via `ViewNode`
- **2.5 cm Vertex Snapping & Polygon Area**: Automatically snaps to existing anchors within 2.5 cm to close polygons cleanly and computes 3D planar area (Newell's method — works on floors, walls, and angled surfaces).
- **Graceful Tracking-Loss Handling**: Freezes the `+` button and surfaces actionable ARCore coaching banners (`INSUFFICIENT_LIGHT`, `EXCESSIVE_MOTION`, `INSUFFICIENT_FEATURES`, etc.) instead of placing drifting anchors.
- **Metric / Imperial Toggle, Undo & Clear**: Full undo/clear lifecycle that detaches ARCore anchors cleanly.

## Build & Run
1. Open `ar-measure-android/` in **Android Studio** (AGP 8.9.1+, JDK 21, Android SDK 36).
2. Connect an ARCore-supported Android device (API 24+) with **Google Play Services for AR** installed.
3. Run the `app` configuration or build from the terminal:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
