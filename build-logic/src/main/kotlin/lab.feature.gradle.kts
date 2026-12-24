// A feature is one tab of the app. It may use :core, but never another feature.
plugins {
    id("lab.library")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":core"))
    testImplementation(project(":core-testing"))
    debugImplementation(platform(libs.findLibrary("compose-bom").get()))
    debugImplementation(libs.findLibrary("compose-ui-test-manifest").get())
}
