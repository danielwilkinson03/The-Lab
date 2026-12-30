plugins {
    id("lab.library")
}

android.namespace = "com.thelab.testing"

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui.test.junit4)
    api(libs.junit)
    api(libs.robolectric)
    // Robolectric leaves these few classes out, and a screen with the 3D body needs them to open.
    runtimeOnly(libs.opengl.api)
    implementation(libs.roborazzi)
    implementation(libs.roborazzi.compose)
}
