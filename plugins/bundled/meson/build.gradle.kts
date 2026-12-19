plugins {
    id("jetaprog.multiplatform")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(projects.plugins.api)
                api(projects.buildSystem.meson)
                implementation(libs.coroutines.core)
            }
        }
    }
}
