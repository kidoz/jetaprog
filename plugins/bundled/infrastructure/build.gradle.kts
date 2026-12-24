plugins {
    id("jetaprog.multiplatform")
}

kotlin {
    sourceSets {
        jvmMain {
            dependencies {
                api(projects.core.lint)
                api(projects.plugins.api)
                implementation(projects.core.common)
                implementation(projects.editor.core)
                implementation(projects.editor.syntax)
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
                implementation(libs.snakeyaml.engine)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.bundles.testing)
            }
        }
    }
}
