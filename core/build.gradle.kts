plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }
dependencies { testImplementation(libs.junit) }
// Logical modules share one JVM build boundary until contracts justify separation.
val areas = listOf(
    "contracts", "quality", "detection", "tracking", "ocr", "spatial", "temporal",
    "evidence", "world_model", "goals", "scheduler", "tasks", "verification",
    "recovery", "intervention", "safety", "privacy"
)
kotlin.sourceSets.named("main") {
    kotlin.srcDirs(areas.map { "$it/src/main/kotlin" })
}
