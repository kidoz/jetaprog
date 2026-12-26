plugins {
    id("jetaprog.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(projects.core.common)
                api(projects.core.platform)
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
            }
        }
        jvmMain {
            dependencies {
                implementation(libs.gradle.tooling.api)
                // This small model API ships with Gradle separately from the Tooling API client.
                val distribution = requireNotNull(gradle.gradleHomeDir)
                implementation(
                    files(distribution.resolve("lib/gradle-kotlin-dsl-tooling-models-${gradle.gradleVersion}.jar")),
                )
                implementation(libs.kotlin.logging)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.bundles.testing)
            }
        }
    }
}
