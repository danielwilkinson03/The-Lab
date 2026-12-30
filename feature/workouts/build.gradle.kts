plugins {
    id("lab.feature")
}

android.namespace = "com.thelab.workouts"

dependencies {
    implementation(libs.activity.compose)
    implementation(project(":exercise-player"))
}
