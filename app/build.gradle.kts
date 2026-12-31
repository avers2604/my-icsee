import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
val enablePreview = providers.gradleProperty("enablePreview").orNull == "true"
val enableBenchmarks = providers.gradleProperty("enableBenchmarks").orNull == "true"
val enableXm = providers.gradleProperty("enableXm").orNull == "true"
val withSdk = enableXm || providers.gradleProperty("enableLanSdk").orNull == "true"
// Keep one update package for both existing ARM phone families.
val compactHome = enablePreview && withSdk && !enableXm &&
    providers.gradleProperty("homePreview").orNull == "true"
android {
    namespace = "myicsee.app"
    compileSdk = 35
    sourceSets.getByName("main") {
        java.srcDir(if (withSdk) "src/sdk/kotlin" else "src/standalone/kotlin")
        java.srcDir(if (enableXm) "src/xm/kotlin" else "src/local/kotlin")
    }
    if (withSdk) sourceSets.getByName("test").apply {
        java.srcDir("src/sdkTest/kotlin")
    }
    if (withSdk) {
        sourceSets.configureEach {
            if (name in setOf("debug", "release", "preview", "benchmark")) {
                manifest.srcFile(if (enableXm) "src/xm/AndroidManifest.xml" else "src/sdk/AndroidManifest.xml")
            }
        }
    }
    defaultConfig {
        applicationId = "myicsee.app"
        minSdk = 30
        if (enableXm) {
            for (field in listOf("XM_UUID", "XM_APP_KEY", "XM_APP_SECRET", "XM_MOVE_CARD")) {
                val value = providers.environmentVariable(field).orNull
                require(!value.isNullOrBlank()) { "Missing approved XM application setting $field" }
                require(field != "XM_MOVE_CARD" || value.toIntOrNull() != null) { "Invalid XM_MOVE_CARD" }
                manifestPlaceholders[field] = value
            }
        }
        if (withSdk) ndk.abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        targetSdk = 35
        versionCode = 28
        versionName = "0.2.0-beta.27"
    }
    androidResources.noCompress += "tflite"
    if (compactHome) {
        // Android extracts native libraries for the device ABI at installation time.
        packaging.jniLibs.useLegacyPackaging = true
        packaging.dex.useLegacyPackaging = true
    }
    // Explicit, side-by-side hardware test build. Never sign a release with a test key.
    if (enablePreview) {
        buildTypes.create("preview") {
            initWith(buildTypes.getByName("release"))
            // Use a separate sandbox when testing Wi-Fi with a different development key.
            applicationIdSuffix = when {
                providers.gradleProperty("homePreview").orNull == "true" -> ".preview.home"
                providers.gradleProperty("livePreview").orNull == "true" -> ".preview.live"
                providers.gradleProperty("streamPreview").orNull == "true" -> ".preview.stream"
                providers.gradleProperty("nextPreview").orNull == "true" -> ".preview.next"
                providers.gradleProperty("cameraPreview").orNull == "true" -> ".preview.camera"
                providers.gradleProperty("designPreview").orNull == "true" -> ".preview.design"
                providers.gradleProperty("wifiPreview").orNull == "true" -> ".preview.wifi"
                else -> ".preview"
            }
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = compactHome
            isShrinkResources = compactHome
            if (compactHome) {
                proguardFiles(getDefaultProguardFile("proguard-android.txt"), "camera-preview.pro")
            }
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
    implementation(libs.zxing)
    implementation(libs.litert)
    if (withSdk) {
        implementation(libs.xmfunsdk)
        // FunSDK via AppCompat 1.1.0 selects Fragment 1.1.0, incompatible with Activity Result APIs.
        implementation(libs.xmfragment)
    }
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

// Keep the vendor repository and binary out of SDK-free builds.
if (withSdk) {
    val xmArchive = configurations.detachedConfiguration(
        dependencies.create("com.jftechsoft.funsdk:funsdk:${libs.versions.xmfunsdk.get()}@aar")
    ).apply { isTransitive = false }
    val verifyXm = tasks.register("verifyFunSdkArtifact") {
        group = "verification"
        inputs.files(xmArchive)
        doLast {
            val digest = MessageDigest.getInstance("SHA-256")
            xmArchive.singleFile.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual == "d5588297f70afd973bc90c200e6f6eb5b05126fb6882893cdc9b6b561dc376f6") {
                "Unexpected FunSDK AAR. Verify the selected release before building."
            }
        }
    }
    tasks.named("preBuild").configure { dependsOn(verifyXm) }
}
