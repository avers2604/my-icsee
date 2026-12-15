import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.coroutines.test)
}
tasks.test { useJUnit() }

// The existing JVM tests are executable main functions, not JUnit classes.
val coreChecks = fileTree("src/test/kotlin/myicsee/core") {
    include("*Test.kt")
}.files.sortedBy { it.name }.map { file ->
    val entry = file.nameWithoutExtension
    tasks.register<JavaExec>("run"+entry) {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core."+entry+"Kt")
    }
}
tasks.register("verifyCore") {
    group = "verification"
    description = "Compile and execute all standalone core regression tests"
    dependsOn(coreChecks)
}
tasks.named("check") { dependsOn("verifyCore") }

// Optional JVM coverage includes the executable main-function tests, not only JUnit.
if (providers.gradleProperty("enableCoverage").orNull == "true") {
    apply(plugin = "jacoco")
    val coverage = extensions.getByType<JacocoPluginExtension>()
    coverage.toolVersion = "0.8.12"
    coreChecks.forEach { provider ->
        provider.configure { coverage.applyTo(this) }
    }
    val junitTask = tasks.named<Test>("test")
    val allExecFiles = files(
        coreChecks.map { provider ->
            provider.map { task -> requireNotNull(task.extensions.getByType<JacocoTaskExtension>().destinationFile) }
        },
        junitTask.map { task -> requireNotNull(task.extensions.getByType<JacocoTaskExtension>().destinationFile) }
    )
    val mainSources = sourceSets["main"]
    tasks.register<JacocoReport>("coreCoverageReport") {
        group = "verification"
        description = "Coverage of core executable regression tests and JUnit tests"
        dependsOn(coreChecks, junitTask)
        executionData(allExecFiles)
        sourceSets(mainSources)
        reports {
            xml.required.set(true)
            xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/coreCoverageReport/coreCoverageReport.xml"))
            html.required.set(true)
            csv.required.set(false)
        }
        doFirst {
            check(allExecFiles.files.isNotEmpty() && allExecFiles.files.all { it.isFile && it.length() > 0L }) {
                "Missing coverage execution data; run a clean coverage build"
            }
        }
    }
}

// Host-only synthetic input generator, explicitly enabled for the Rust experiment.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    val corpus = layout.buildDirectory.file("reports/native-rtp/corpus.tsv")
    tasks.register<JavaExec>("writeRtpParityCorpus") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.RtpParityCorpusKt")
        args(corpus.get().asFile.absolutePath)
        outputs.file(corpus)
        outputs.upToDateWhen { false }
    }
}

// Host measurements are separate from regular regression and Android tasks.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    tasks.register<JavaExec>("runRtpHostBenchmark") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.RtpHostBenchmarkKt")
        minHeapSize = "128m"
        maxHeapSize = "512m"
    }
}

// Stateful synthetic HEVC corpus; no native dependency in regular Android builds.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    val corpus = layout.buildDirectory.file("reports/native-hevc/corpus.tsv")
    tasks.register<JavaExec>("writeHevcAssemblerCorpus") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.HevcAssemblerCorpusKt")
        args(corpus.get().asFile.absolutePath)
        outputs.file(corpus)
        outputs.upToDateWhen { false }
    }
}

// Measure synthetic stateful assembly on the JVM; never part of production startup.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    tasks.register<JavaExec>("runHevcHostBenchmark") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.HevcHostBenchmarkKt")
        minHeapSize = "128m"
        maxHeapSize = "512m"
    }
}

// Archive demux reference for a standalone host experiment, not shipped in the app.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    val corpus = layout.buildDirectory.file("reports/native-xm/corpus.tsv")
    tasks.register<JavaExec>("writeXmArchiveCorpus") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.XmArchiveCorpusKt")
        args(corpus.get().asFile.absolutePath)
        outputs.file(corpus)
        outputs.upToDateWhen { false }
    }
}

// Host-only archive timing and exhaustive scalar audio reference.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    tasks.register<JavaExec>("runXmHostBenchmark") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.XmHostBenchmarkKt")
        minHeapSize = "128m"
        maxHeapSize = "512m"
    }
    val audio = layout.buildDirectory.file("reports/native-audio/reference.bin")
    tasks.register<JavaExec>("writeG711Reference") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.G711ReferenceKt")
        args(audio.get().asFile.absolutePath)
        outputs.file(audio)
        outputs.upToDateWhen { false }
    }
}

// Independent complete-frame JNI probe; no native dependency in the application.
if (providers.gradleProperty("enableNativeProbe").orNull == "true") {
    tasks.register<JavaExec>("runHevcFrameProbe") {
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        classpath = sourceSets["test"].runtimeClasspath
        mainClass.set("myicsee.core.HevcFrameProbeKt")
        minHeapSize = "128m"
        maxHeapSize = "512m"
        val library = providers.gradleProperty("nativeFrameLibrary").orNull
        if (library != null) {
            args(library)
            if (providers.gradleProperty("nativeFrameVerifyOnly").orNull == "true") {
                args("--verify-only")
                jvmArgs("-Xcheck:jni")
            }
        }
    }
}
