plugins {
    id("jetaprog.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(project(":core:common"))
                api(project(":core:platform"))
                api(projects.buildSystem.python)
                api(projects.buildSystem.maven)
                api(projects.buildSystem.dotnet)
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.coroutines.test)
            }
        }
    }
}
