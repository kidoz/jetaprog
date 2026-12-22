import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("jetaprog.base")
}

val jdkVersion = extensions.getByType<VersionCatalogsExtension>().named("libs").findVersion("jdk").get().requiredVersion

kotlin {
    jvm {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions {
                    jvmTarget.set(JvmTarget.fromTarget(jdkVersion))
                    allWarningsAsErrors.set(true)
                    freeCompilerArgs.addAll(
                        "-Xjsr305=strict",
                    )
                }
            }
        }
        testRuns["test"].executionTask.configure {
            useJUnitPlatform()
        }
    }

    jvmToolchain(jdkVersion.toInt())

    sourceSets {
        commonMain {
            dependencies {
                implementation(kotlin("stdlib"))
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        jvmTest {
            dependencies {
                implementation(kotlin("test-junit5"))
            }
        }
    }

    // Explicit API mode - all public declarations require visibility modifiers
    explicitApi()
}
