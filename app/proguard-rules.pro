# Android can reopen the app on the screen it was on, using the saved name of that screen.
# Keep those names the same in every version, so that an update can't make reopening fail.
-keepnames class * implements androidx.navigation3.runtime.NavKey

# The label reader's own machine code looks these up by name.
-keep class ai.onnxruntime.** { *; }
