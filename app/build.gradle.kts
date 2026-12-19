plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
val enablePreview = providers.gradleProperty("enablePreview").orNull == "true"
val enableBenchmarks = providers.gradleProperty("enableBenchmarks").orNull == "true"
android {
    namespace = "myicsee.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "myicsee.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 10
        versionName = "0.2.0-beta.9"
    }
    // Explicit, side-by-side hardware test build. Never sign a release with a test key.
    if (enablePreview) {
        buildTypes.create("preview") {
            initWith(buildTypes.getByName("release"))
            // Use a separate sandbox when testing Wi-Fi with a different development key.
            applicationIdSuffix = when {
                providers.gradleProperty("designPreview").orNull == "true" -> ".preview.design"
                providers.gradleProperty("wifiPreview").orNull == "true" -> ".preview.wifi"
                else -> ".preview"
            }
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = false
            matchingFallbacks += listOf("release")
        }
    }
    if (enableBenchmarks) {
        buildTypes.create("benchmark") {
            initWith(buildTypes.getByName("release"))
            // Different package and data sandbox: never overwrite the real camera app.
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = false
            matchingFallbacks += listOf("release")
        }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin {
    jvmToolchain(17)
    compilerOptions { freeCompilerArgs.add("-Xjvm-default=all-compatibility") }
}
dependencies {
    implementation(project(":core"))
    implementation(libs.bundles.media)
    constraints {
        implementation(libs.guava) {
            because("CVE-2026-102554 / GHSA-xxph-c9ww-hj94: patched Android variant")
        }
    }
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.json)
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.coroutines.android)
    implementation(libs.okio)
    implementation(libs.serialization.json)
    implementation(libs.datastore.preferences)
    if (enableBenchmarks) add("benchmarkImplementation", libs.profileinstaller)
}

// Resolved external modules, not merely the declared version catalog.
tasks.register("writeRuntimeInventory") {
    group = "verification"
    val destination = layout.buildDirectory.file("reports/dependencies/runtime-maven.txt")
    val variants = buildList {
        add("release")
        add("debug")
        if (enableBenchmarks) add("benchmark")
        if (enablePreview) add("preview")
    }
    outputs.file(destination)
    variants.forEach { variant -> outputs.file(layout.buildDirectory.file("reports/dependencies/$variant-maven.txt")) }
    outputs.upToDateWhen { false }
    doLast {
        val byVariant = variants.associateWith { variant ->
            val result = configurations.getByName(variant + "RuntimeClasspath").incoming.resolutionResult
            check(result.allDependencies.none { it is org.gradle.api.artifacts.result.UnresolvedDependencyResult }) {
                "Unresolved runtime dependency in "+variant
            }
            result.allComponents.mapNotNull {
                val id = it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier
                id?.let { module -> "${module.group}:${module.module}:${module.version}" }
            }.distinct().sorted()
        }
        check(byVariant.values.all { it.isNotEmpty() }) { "Empty variant inventory" }
        val rows = byVariant.values.flatten().distinct().sorted()
        check(rows.none {
            it.startsWith("org.jetbrains.kotlinx:kotlinx-coroutines-test:") ||
            it.startsWith("org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm:") ||
            it.startsWith("org.jetbrains.kotlin:kotlin-test:") ||
            it.startsWith("org.jetbrains.kotlin:kotlin-test-junit:") ||
            it.startsWith("junit:junit:")
        }) { "Test-only dependency in app runtime graph" }
        check(rows.isNotEmpty()) { "Empty runtime inventory" }
        byVariant.forEach { (variant, coordinates) ->
            layout.buildDirectory.file("reports/dependencies/$variant-maven.txt").get().asFile.apply {
                parentFile.mkdirs()
                writeText(coordinates.joinToString("\n", postfix="\n"))
            }
        }
        destination.get().asFile.apply { parentFile.mkdirs(); writeText(rows.joinToString("\n", postfix="\n")) }
        println("Resolved Maven coordinates: "+rows.size)
    }
}
