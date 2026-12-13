plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
// Heavy scene models are quarantined while handset regressions are resolved.
require(!providers.gradleProperty("besideVisualAssets").isPresent) {
    "Visual transformer assets are disabled. Use the offline voice kit and pinned detector assets."
}
val audioKit = providers.gradleProperty("besideAudioKit").orNull?.let { rootProject.file(it) }
val perceptionAssets = providers.gradleProperty("besidePerceptionAssets").orNull?.let { rootProject.file(it) }
val legalAssets = layout.buildDirectory.dir("generated/legalAssets")
val stageLegalAssets by tasks.registering(Sync::class) {
    from(rootProject.file("LICENSE"), rootProject.file("NOTICE.md"))
    into(legalAssets)
}
tasks.named("preBuild") { dependsOn(stageLegalAssets) }
val handsFreeBuild = providers.gradleProperty("besideHandsFree").orNull == "true"
val yoloe = perceptionAssets?.resolve("perception-models/yoloe-26n-320.onnx")?.isFile == true
val expandedYoloe = perceptionAssets?.resolve("perception-models/yoloe-26n-320-expanded.onnx")?.isFile == true
require(!handsFreeBuild || (audioKit != null && perceptionAssets != null)) {
    "Hands-free builds require besideAudioKit and besidePerceptionAssets; platform voice is not a hands-free substitute."
}
if (perceptionAssets != null) {
    require(expandedYoloe || yoloe || perceptionAssets.resolve("perception-models/yolox-nano.onnx").isFile) {
        "Stage a pinned YOLOE or YOLOX model under perception-models before enabling besidePerceptionAssets."
    }
}
if (audioKit != null) {
    val requiredVoiceFiles = listOf(
        "sherpa-onnx-beside-2.0.3.aar",
        "assets/voice/asr/encoder-epoch-99-avg-1.int8.onnx",
        "assets/voice/asr/decoder-epoch-99-avg-1.int8.onnx",
        "assets/voice/asr/joiner-epoch-99-avg-1.int8.onnx",
        "assets/voice/asr/tokens.txt",
        "assets/voice/asr/hotwords.txt",
        "assets/voice/wake/encoder.int8.onnx",
        "assets/voice/wake/decoder.int8.onnx",
        "assets/voice/wake/joiner.int8.onnx",
        "assets/voice/wake/tokens.txt",
        "assets/voice/wake/keywords.txt",
        "assets/voice/vad/silero_vad.onnx",
    )
    require(requiredVoiceFiles.all { audioKit.resolve(it).isFile } && !audioKit.resolve("assets/voice/tts").exists()) {
        "Stage the offline voice kit with scripts/stage_aud_models.py in a new directory."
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
    defaultConfig {
        buildConfigField("boolean", "STRICT_OFFLINE_VOICE", (audioKit != null).toString())
        buildConfigField("boolean", "USE_YOLOE", yoloe.toString())
        buildConfigField("boolean", "USE_EXPANDED_YOLOE", expandedYoloe.toString())
    }
    lint { abortOnError = true }
    sourceSets.named("main") {
        assets.srcDir(legalAssets)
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
