plugins {
    id("lab.application")
}

android {
    namespace = "com.thelab.app"

    defaultConfig {
        // Never change this: Android would treat the result as a different app with none of the logged history.
        applicationId = "com.thelab.app"
        // The GitHub build passes the commit count, so every new version installs over the last one.
        val build = providers.gradleProperty("labBuild").orNull?.toInt()
        versionCode = build ?: 1
        // Such as 1.0 for an official release and 1.0.750 for a test version after it. The GitHub build decides which.
        versionName = providers.gradleProperty("labVersion").orNull ?: "dev"
        // Real phones, and the simulated one that checks every build. Others would only make the app bigger.
        ndk.abiFilters += listOf("arm64-v8a", "x86_64")
    }

    buildTypes {
        debug {
            // Installs next to the real app, so testing can't touch real data.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures.buildConfig = true
}

dependencies {
    implementation(project(":claude"))
    implementation(project(":core"))
    implementation(project(":feature:food"))
    implementation(project(":feature:weight"))
    implementation(project(":feature:workouts"))
    implementation(project(":feature:habits"))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.navigation3)
    implementation(libs.navigation3.ui)

    testImplementation(project(":core-testing"))
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
