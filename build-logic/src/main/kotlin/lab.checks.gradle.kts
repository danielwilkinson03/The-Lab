// Settings every module shares: how tests run, and which exact package versions are allowed.

val screenshots = layout.buildDirectory.dir("screenshots")

tasks.withType<Test>().configureEach {
    outputs.dir(screenshots).withPropertyName("screenshots")
    systemProperty("lab.screenshots", screenshots.get().asFile.path)
    systemProperty("roborazzi.test.record", "true")
    systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
    systemProperty("robolectric.graphicsMode", "NATIVE")
    systemProperty("robolectric.pixelCopyRenderMode", "hardware")
    maxHeapSize = "2g"
    maxParallelForks = 2 // Faster on GitHub's four-core machines. Three or more could run out of memory.
}

// Each module's gradle.lockfile lists the exact version of every package that ends up in the app or its tests.
// After adding or updating a package, run: ./gradlew lockDependencies --write-locks
configurations.configureEach {
    if (name.endsWith("Classpath")) resolutionStrategy.activateDependencyLocking()
}

tasks.register("lockDependencies") {
    description = "Resolves every package so that --write-locks can record its version."
    notCompatibleWithConfigurationCache("Resolves configurations while running")
    doLast {
        configurations
            .filter { it.isCanBeResolved && it.name.endsWith("Classpath") }
            .forEach { it.incoming.resolutionResult.root }
    }
}
