-dontobfuscate
-dontoptimize
-keepattributes *
-keep class app.morphe.** {
  *;
}
-keep class com.google.** {
  *;
}
# QuackJS. It uses no reflection, so this is likely not needed and R8 could shrink it.
# Kept for now until the library is tested with shrinking.
-keep class meow.nyx.** {
  *;
}
-dontwarn java.lang.reflect.AnnotatedType
-dontwarn javax.lang.model.element.Modifier
# The iOS theme (tools/ios-glass): the window extensions are given by the device, and Compose refers to
# classes of the framework that older versions of Android have.
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**
-dontwarn android.view.RenderNode
-dontwarn android.view.DisplayListCanvas
-dontwarn android.view.HardwareCanvas
-dontwarn app.morphe.iosglass.lib.**
