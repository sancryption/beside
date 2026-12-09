plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
val audioKit = providers.gradleProperty("besideAudioKit").orNull?.let { rootProject.file(it) }
val perceptionAssets = providers.gradleProperty("besidePerceptionAssets").orNull?.let { rootProject.file(it) }
if (perceptionAssets != null) {
    require(perceptionAssets.resolve("perception-models/yolox-nano.onnx").isFile) {
        "Stage the pinned YOLOX model under perception-models before enabling besidePerceptionAssets."
    }
}
if (audioKit != null) {
    require(audioKit.resolve("sherpa-onnx-beside-2.0.3.aar").isFile &&
        audioKit.resolve("assets/voice").isDirectory) {
        "Stage the verified AUD-001 runtime and voice assets before enabling besideAudioKit."
    }
}

android {
    namespace = "com.beside.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.beside.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-capture-dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    defaultConfig { buildConfigField("boolean", "STRICT_OFFLINE_VOICE", (audioKit != null).toString()) }
    lint { abortOnError = true }
    sourceSets.named("main") {
        java.srcDir(if (audioKit == null) "src/platform/kotlin" else "src/sherpa/kotlin")
        if (audioKit != null) assets.srcDir(audioKit.resolve("assets"))
        if (perceptionAssets != null) assets.srcDir(perceptionAssets)
    }
    if (audioKit == null) sourceSets.named("androidTest") { java.srcDir("src/platformTest/kotlin") }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.mlkit.text.recognition)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    if (audioKit != null) implementation(files(audioKit.resolve("sherpa-onnx-beside-2.0.3.aar")))
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(libs.junit)
}
