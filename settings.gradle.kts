pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "MyICSee"
include(":app", ":core")
// Instrumentation/benchmark project is opt-in; regular Android CI remains unchanged.
if (providers.gradleProperty("enableBenchmarks").orNull == "true") include(":macrobenchmark")
