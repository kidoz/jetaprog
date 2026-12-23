plugins {
    id("jetaprog.multiplatform")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            api(project(":acp:adapters:common"))
            implementation(libs.serialization.json)
            implementation(libs.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.bundles.testing)
        }
    }
}

// Standalone stdio entry point, with the same dependencies as the embedded adapter.
tasks.register<Sync>("installAdapter") {
    group = "distribution"
    into(layout.buildDirectory.dir("adapter/lib"))
    from(tasks.named("jvmJar"), configurations.named("jvmRuntimeClasspath"))
}

tasks.named<Test>("jvmTest") {
    doFirst { systemProperty("jetaprog.acp.test.classpath", classpath.asPath) }
}

// For other ACP clients. JetaProg uses the in-process adapter and needs no separate launcher.
tasks.register<Zip>("packageMacOSAdapter") {
    group = "distribution"
    description = "Package a standalone ACP launcher for ZCode Desktop on macOS."
    archiveFileName.set("ZCode-ACP-macOS.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    into("ZCode ACP") {
        from(rootProject.file("LICENSE"), "packaging/macos/README.md")
        from("packaging/macos/zcode-acp") {
            filePermissions { unix("755") }
        }
        into("lib") {
            from(tasks.named("installAdapter"))
        }
    }
}
