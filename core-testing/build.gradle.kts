plugins {
    id("lab.library")
}

android.namespace = "com.thelab.testing"

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui.test.junit4)
    api(libs.junit)
    api(libs.robolectric)
    implementation(libs.roborazzi)
    implementation(libs.roborazzi.compose)
}
