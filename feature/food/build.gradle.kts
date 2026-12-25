plugins {
    id("lab.feature")
}

android.namespace = "com.thelab.food"

dependencies {
    implementation(libs.camera.camera2)
    implementation(libs.camera.compose)
    implementation(libs.camera.lifecycle)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.onnxruntime.android)
    implementation(libs.zxing.cpp)
    // The same reader for computers, so that tests can really read labels.
    testImplementation(libs.onnxruntime)
}
