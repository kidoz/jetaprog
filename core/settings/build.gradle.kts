plugins {
    id("jetaprog.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                implementation(projects.core.common)
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
            }
        }
        jvmMain {
            dependencies {
                implementation(libs.kotlin.logging)
                implementation(libs.logback)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.bundles.testing)
            }
        }
    }
}

// Isolate the user scope even when a test uses the default storage directly.
tasks.withType<Test>().configureEach {
    systemProperty("user.home", temporaryDir.resolve("home").absolutePath)
    systemProperty("jetaprog.home", temporaryDir.resolve("ide-home").absolutePath)
}
