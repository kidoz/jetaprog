plugins {
    id("jetaprog.multiplatform")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(projects.core.common)
                api(projects.editor.core)
                api(projects.plugins.api)
                api(projects.plugins.support)
                implementation(libs.coroutines.core)
            }
        }
        jvmMain {
            dependencies {
                implementation(projects.core.platform)
                implementation(libs.kotlin.logging)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.mockk)
                implementation(libs.coroutines.test)
            }
        }
    }
}
