plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.plugin.android)
    implementation(libs.plugin.compose)
    implementation(libs.plugin.kotlin)
    implementation(libs.plugin.serialization)
}

// The build tools are locked too, because they run while the release app is being built.
configurations.matching { it.name.endsWith("Classpath") }.configureEach {
    resolutionStrategy.activateDependencyLocking()
}
