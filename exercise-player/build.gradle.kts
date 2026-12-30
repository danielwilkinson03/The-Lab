plugins {
    id("lab.library")
}

// Someone else's player and models, made smaller. docs/DEMOS.md says where they come from and what was changed.
android.namespace = "com.thelab.player"

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    testImplementation(project(":core-testing"))
}
