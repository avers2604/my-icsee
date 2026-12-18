plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
}
android {
    namespace = "myicsee.benchmark"
    compileSdk = 35
    defaultConfig {
        minSdk = 30
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        create("benchmark") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("release")
        }
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}
androidComponents {
    beforeVariants(selector().all()) { variant ->
        variant.enable = variant.buildType == "benchmark"
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    constraints {
        implementation("com.squareup.wire:wire-runtime:6.4.5") {
            because("Use patched Wire for the benchmark-only Perfetto trace adapters")
        }
    }
    implementation(libs.benchmark.macro.junit4)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.junit)
    implementation(libs.junit)
}

// The instrumentation package is inventoried separately, never merged into app SBOMs.
tasks.register("writeBenchmarkInventory") {
    group = "verification"
    val destination = layout.buildDirectory.file("reports/dependencies/benchmark-test-maven.txt")
    outputs.file(destination)
    outputs.upToDateWhen { false }
    doLast {
        val result = configurations.getByName("benchmarkRuntimeClasspath").incoming.resolutionResult
        check(result.allDependencies.none { it is org.gradle.api.artifacts.result.UnresolvedDependencyResult }) {
            "Unresolved instrumentation dependency"
        }
        val rows = result.allComponents.mapNotNull {
            val id = it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier
            id?.let { module -> "${module.group}:${module.module}:${module.version}" }
        }.distinct().sorted()
        check(rows.isNotEmpty()) { "Empty instrumentation inventory" }
        destination.get().asFile.apply { parentFile.mkdirs(); writeText(rows.joinToString("\n", postfix="\n")) }
    }
}
