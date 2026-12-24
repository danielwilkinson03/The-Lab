plugins {
    id("lab.feature")
}

android.namespace = "com.thelab.food"

dependencies {
    implementation(libs.activity.compose)
    implementation(libs.camera.camera2)
    implementation(libs.camera.compose)
    implementation(libs.camera.lifecycle)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.zxing.cpp)
}
