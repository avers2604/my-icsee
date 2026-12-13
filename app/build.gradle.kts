plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "myicsee.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "myicsee.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-dev"
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation(libs.bundles.media)
    constraints {
        implementation(libs.guava) {
            because("CVE-2026-102554 / GHSA-xxph-c9ww-hj94: patched Android variant")
        }
    }
    testImplementation(libs.junit)
    testImplementation(libs.json)
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.coroutines.android)
}

// Resolved external modules, not merely the declared version catalog.
tasks.register("writeRuntimeInventory") {
    group = "verification"
    val destination = layout.buildDirectory.file("reports/dependencies/runtime-maven.txt")
    outputs.file(destination)
    outputs.upToDateWhen { false }
    doLast {
        // The hardware test APK is debug-signed; check both actual runtime graphs.
        val rows = listOf("releaseRuntimeClasspath", "debugRuntimeClasspath").flatMap { variant ->
            val result = configurations.getByName(variant).incoming.resolutionResult
            check(result.allDependencies.none { it is org.gradle.api.artifacts.result.UnresolvedDependencyResult }) {
                "Unresolved runtime dependency in "+variant
            }
            result.allComponents.mapNotNull {
                val id = it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier
                id?.let { module -> "${module.group}:${module.module}:${module.version}" }
            }
        }.distinct().sorted()
        check(rows.isNotEmpty()) { "Empty runtime inventory" }
        destination.get().asFile.apply { parentFile.mkdirs(); writeText(rows.joinToString("\n", postfix="\n")) }
        println("Resolved Maven coordinates: "+rows.size)
    }
}
