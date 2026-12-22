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
                api(project(":core:configuration"))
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

tasks.named<Test>("jvmTest") {
    inputs.property("tomcatHome", providers.environmentVariable("JETAPROG_TEST_TOMCAT").orElse(""))
}
