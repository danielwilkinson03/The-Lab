plugins {
    id("lab.feature")
}

android.namespace = "com.thelab.food"

dependencies {
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
}
