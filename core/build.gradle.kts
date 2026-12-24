plugins {
    id("lab.library")
}

android.namespace = "com.thelab.core"

// The made-up data and right answers that the relay is tested against too.
android.sourceSets.named("test") { resources.srcDir("../relay/fixtures") }

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.compose.ui)
    api(libs.kotlinx.coroutines.android)
    api(libs.kotlinx.serialization.core)
    api(libs.kotlinx.serialization.json)
    api(libs.navigation3.runtime)
    implementation(libs.activity.compose)

    testImplementation(project(":core-testing"))
    debugImplementation(libs.compose.ui.test.manifest)
}
