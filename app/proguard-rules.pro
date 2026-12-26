# Keep ARCore native/JNI entry points
-keep class com.google.ar.core.** { *; }
-dontwarn com.google.ar.core.**

# Keep Filament native/JNI bindings used by SceneView
-keep class com.google.android.filament.** { *; }
-dontwarn com.google.android.filament.**

# Keep SceneView public API & JNI hooks
-keep class io.github.sceneview.** { *; }
-dontwarn io.github.sceneview.**
