plugins {
    id("lab.library")
}

android.namespace = "com.thelab.claude"

// The made-up data that the relay is tested on too.
android.sourceSets.named("test") { resources.srcDir("../relay/fixtures") }

// scripts/test_sync.sh sets this to run the sync against the real relay code on this computer.
tasks.withType<Test>().configureEach {
    val relay = providers.environmentVariable("LAB_TEST_RELAY")
    inputs.property("lab.relay", relay).optional(true)
    relay.orNull?.let {
        systemProperty("lab.relay", it)
        // Gradle can't see changes in the relay's code, so an earlier result says nothing.
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.lifecycle.viewmodel.compose)

    testImplementation(project(":core-testing"))
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
