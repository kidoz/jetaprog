plugins {
    id("jetaprog.multiplatform")
}

kotlin {
    sourceSets {
        jvmMain {
            dependencies {
                api(projects.core.platform)
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.bundles.testing)
            }
        }
    }
}
