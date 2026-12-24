plugins {
    id("lab.library")
}

android.namespace = "com.thelab.core"

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.compose.ui)
    api(libs.kotlinx.serialization.core)
    api(libs.navigation3.runtime)

    testImplementation(project(":core-testing"))
    debugImplementation(libs.compose.ui.test.manifest)
}
