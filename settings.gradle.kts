pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
val withXm = providers.gradleProperty("enableXm").orNull == "true" ||
    providers.gradleProperty("enableLanSdk").orNull == "true"
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        if (withXm) {
            exclusiveContent {
                forRepository {
                    maven {
                        name = "JFTechFunSDK"
                        url = uri("https://repo.jftechsoft.com/repository/maven-releases/")
                    }
                }
                filter { includeModule("com.jftechsoft.funsdk", "funsdk") }
            }
        }
    }
}
rootProject.name = "MyICSee"
include(":app", ":core")
// Instrumentation/benchmark project is opt-in; regular Android CI remains unchanged.
if (providers.gradleProperty("enableBenchmarks").orNull == "true") include(":macrobenchmark")
