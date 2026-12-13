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
