plugins {
    id("jetaprog.multiplatform")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            api(project(":acp:agent"))
            api(project(":acp:client"))
            implementation(libs.serialization.json)
            implementation(libs.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.bundles.testing)
        }
    }
}

// Keep both this library and :core:common in flat desktop/adapter distributions.
tasks.named<Jar>("jvmJar") {
    archiveBaseName.set("acp-adapter-common")
}
