import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.language.jvm.tasks.ProcessResources
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget

plugins {
    id("jetaprog.multiplatform")
    id("jetaprog.analysis-runtime")
    id("jetaprog.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val appVersion = rootProject.version.toString()
val desktopMainClass = "su.kidoz.jetaprog.app.MainKt"

val generateAppVersion =
    tasks.register("generateAppVersion") {
        description = "Writes the project version to a resource used by the app UI."
        val version = appVersion
        val outputDir = layout.buildDirectory.dir("generated/appVersion")
        inputs.property("version", version)
        outputs.dir(outputDir)
        doLast {
            val file = outputDir.get().file("jetaprog-version.txt").asFile
            file.parentFile.mkdirs()
            file.writeText("$version\n")
        }
    }

tasks.named<ProcessResources>("jvmProcessResources") {
    from(generateAppVersion)
}

kotlin {
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    targets.getByName<KotlinJvmTarget>("jvm").mainRun { mainClass.set(desktopMainClass) }

    sourceSets {
        jvmMain {
            dependencies {
                implementation(projects.core.common)
                implementation(projects.core.platform)
                implementation(projects.core.project)
                implementation(projects.core.configuration)
                implementation(project(":build-system:server"))
                implementation(projects.core.database)
                implementation(projects.core.settings)
                implementation(projects.core.lint)
                implementation(projects.editor.core)
                implementation(projects.editor.syntax)
                implementation(projects.plugins.api)
                implementation(projects.plugins.runtime)
                implementation(projects.plugins.support)
                implementation(projects.plugins.bundled.kotlin)
                implementation(projects.plugins.bundled.cfamily)
                implementation(projects.plugins.bundled.cmake)
                implementation(project(":plugins:bundled:dotnet"))
                implementation(project(":plugins:bundled:go"))
                implementation(project(":plugins:bundled:java"))
                implementation(project(":plugins:bundled:javascript"))
                implementation(projects.plugins.bundled.infrastructure)
                implementation(projects.plugins.bundled.just)
                implementation(projects.plugins.bundled.python)
                implementation(projects.plugins.bundled.rust)
                implementation(projects.plugins.bundled.vala)
                implementation(projects.plugins.bundled.meson)
                implementation(projects.core.vcs)
                implementation(projects.mcp.server)
                implementation(project(":acp:client"))
                implementation(project(":acp:adapters:codex"))
                implementation(project(":acp:adapters:claude"))
                implementation(projects.buildSystem.cargo)
                implementation(project(":build-system:dotnet"))
                implementation(projects.buildSystem.gradle)
                implementation(projects.buildSystem.maven)
                implementation(projects.lsp.client)
                implementation(projects.lsp.protocol)
                implementation(project(":lsp:server"))
                implementation(project(":dap:service"))
                runtimeOnly(project(":dap:jvm"))

                implementation(libs.compose.desktop)
                implementation(libs.compose.material3)
                implementation(libs.compose.material.icons.extended)
                implementation(libs.markdown.renderer)
                implementation(libs.markdown.renderer.m3)
                implementation(libs.jsvg)
                implementation(libs.tomlj)
                implementation(libs.collections.immutable)
                implementation(libs.treesitter.core)
                implementation(libs.treesitter.python)
                implementation(libs.treesitter.javascript)
                implementation(libs.treesitter.typescript)
                implementation(libs.treesitter.tsx)

                implementation(libs.coroutines.core)
                implementation(libs.coroutines.swing)
                implementation(libs.serialization.json)
                implementation(libs.commons.csv)
                implementation(libs.kotlin.logging)
                implementation(libs.logback)
                implementation(libs.pty4j)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.bundles.testing)
                implementation(libs.h2)
                implementation(libs.compose.ui.test)
            }
        }
    }
}

// Isolate project grants, histories and generated client configs from the developer's IDE profile.
tasks.withType<Test>().configureEach {
    if (name == "jvmTest" || name == "uiTest") {
        systemProperty("user.home", temporaryDir.resolve("home").absolutePath)
    }
    systemProperty(
        "jetaprog.home",
        layout.buildDirectory
            .dir("tmp/$name/ide-home")
            .get()
            .asFile.absolutePath,
    )
}

// UI tests also remain in jvmTest/allTests so the normal verification gate covers them.
tasks.register<Test>("uiTest") {
    group = "verification"
    description = "Runs Compose interaction tests and captures UI review artifacts."
    val desktopTests = tasks.named<Test>("jvmTest").get()
    testClassesDirs = desktopTests.testClassesDirs
    classpath = desktopTests.classpath
    javaLauncher.set(desktopTests.javaLauncher)
    useJUnitPlatform()
    filter { includeTestsMatching("*UiTest") }
    maxParallelForks = 1
    val artifacts = layout.buildDirectory.dir("reports/uiTest/artifacts")
    systemProperty("jetaprog.ui.artifacts", artifacts.get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
    systemProperty("skiko.renderApi", "SOFTWARE")
    outputs.dir(artifacts)
}

// Include the installation path in the cache key so enabling live Tomcat checks reruns the tests.
tasks.register<Test>("tomcatTest") {
    group = "verification"
    description = "Checks configuration management, Tomcat services, deployment UI and JVM attachment."
    val desktopTests = tasks.named<Test>("jvmTest").get()
    testClassesDirs = desktopTests.testClassesDirs
    classpath = desktopTests.classpath
    javaLauncher.set(desktopTests.javaLauncher)
    useJUnitPlatform()
    filter {
        includeTestsMatching("*Tomcat*")
        includeTestsMatching("*ConfigurationAvailabilityTest")
        includeTestsMatching("*IdeMcpRunConfigurationsToolTest")
    }
    inputs.property("tomcatHome", providers.environmentVariable("JETAPROG_TEST_TOMCAT").orElse(""))
    systemProperty("java.awt.headless", "true")
    systemProperty("skiko.renderApi", "SOFTWARE")
}

// The Maven fixture exercises sync and editor activation with a private local repository.
tasks.register<Test>("mavenWorkspaceTest") {
    group = "verification"
    description = "Checks Maven imports, framework completion and the Maven dialog."
    val desktopTests = tasks.named<Test>("jvmTest").get()
    testClassesDirs = desktopTests.testClassesDirs
    classpath = desktopTests.classpath
    javaLauncher.set(desktopTests.javaLauncher)
    useJUnitPlatform()
    filter { includeTestsMatching("su.kidoz.jetaprog.app.maven.*") }
    systemProperty("java.awt.headless", "true")
    systemProperty("skiko.renderApi", "SOFTWARE")
}

// Real provider calls are explicitly opt-in and use disposable Git checkouts.
tasks.named<Test>("jvmTest") {
    exclude(
        "**/AgentRecoveryLiveTest*",
        "**/AgentActivityLiveTest*",
        "**/AgentProviderLiveTest*",
        "**/AgentWorkspaceBenchmark*",
        "**/AgentDesktopFixture*",
        "**/McpClientsLiveTest*",
        "**/McpSemanticLiveTest*",
        "**/McpCrossLanguageLiveTest*",
        "**/PluginStartupBenchmark*",
        "**/MixedProjectBenchmark*",
        "**/ProjectIdleBenchmark*",
        "**/ScriptIndexBenchmark*",
        "**/PluginServerLiveTest*",
        "**/FrontendServerLiveTest*",
        "**/RustServerLiveTest*",
        "**/GoServerLiveTest*",
        "**/TerraformServerLiveTest*",
        "**/ClangdLiveTest*",
        "**/NativeToolchainLiveTest*",
        "**/ValaServerLiveTest*",
        "**/JvmServerLiveTest*",
        "**/JustLiveTest*",
        "**/EntityFrameworkLiveTest*",
        "**/DotPrologLiveTest*",
        "**/DotNetServerLiveTest*",
    )
    doFirst { systemProperty("jetaprog.recovery.classpath", classpath.asPath) }
}

// Keep wall-clock measurements and real external binaries out of the default test suite.
val externalChecks =
    mapOf(
        "agentActivityLiveTest" to "AgentActivityLiveTest",
        "agentProviderLiveTest" to "AgentProviderLiveTest",
        "agentWorkspaceBenchmark" to "AgentWorkspaceBenchmark",
        "agentDesktopFixture" to "AgentDesktopFixture",
        "mcpClientsTest" to "McpClientsLiveTest",
        "mcpSemanticTest" to "McpSemanticLiveTest",
        "mcpCrossLanguageTest" to "McpCrossLanguageLiveTest",
        "pluginBenchmark" to "PluginStartupBenchmark",
        "mixedPluginBenchmark" to "MixedProjectBenchmark",
        "projectIdleBenchmark" to "ProjectIdleBenchmark",
        "scriptIndexBenchmark" to "ScriptIndexBenchmark",
        "pluginServerTest" to "PluginServerLiveTest",
        "frontendServerTest" to "FrontendServerLiveTest",
        "rustServerTest" to "RustServerLiveTest",
        "goServerTest" to "GoServerLiveTest",
        "terraformServerTest" to "TerraformServerLiveTest",
        "clangdTest" to "ClangdLiveTest",
        "nativeToolchainTest" to "NativeToolchainLiveTest",
        "valaServerTest" to "ValaServerLiveTest",
        "jvmServerTest" to "JvmServerLiveTest",
        "justTest" to "JustLiveTest",
        "entityFrameworkTest" to "EntityFrameworkLiveTest",
        "dotPrologTest" to "DotPrologLiveTest",
        "dotNetServerTest" to "DotNetServerLiveTest",
    )
externalChecks.forEach { (task, suite) ->
    tasks.register<Test>(task) {
        group = "verification"
        description =
            when (task) {
                "agentProviderLiveTest" -> "Sends one synthetic echo request per provider selected with -PagentProbe."
                "agentWorkspaceBenchmark" -> "Measures Agent search and timeline performance."
                "agentDesktopFixture" -> "Opens a disposable native window for Project to Agent drag and drop checks."
                "agentActivityLiveTest" -> "Checks worktree creation, a local Codex connection and Git review."
                "mcpSemanticTest" -> "Exercises MCP language queries, restart and reviewed edits with clangd."
                "mcpCrossLanguageTest" -> "Checks MCP with Kotlin, Java, C#, Go and TypeScript servers."
                "mcpClientsTest" -> "Checks MCP discovery with isolated Codex, Claude Code and optional Grok clients."
                "pluginBenchmark" -> "Measures C# project opening and idle resource use."
                "mixedPluginBenchmark" -> "Measures mixed project startup and checks plugin isolation."
                "scriptIndexBenchmark" -> "Measures Python and JavaScript indexing under JVM resource limits."
                "projectIdleBenchmark" -> "Measures idle heap, CPU and session release across project types."
                "dotNetServerTest" -> "Exercises passive solution discovery, .NET CLI commands and Roslyn on demand."
                "dotPrologTest" -> "Builds and runs a temporary DotProlog project on demand."
                "entityFrameworkTest" -> "Lists EF Core contexts on demand in a temporary solution."
                "justTest" -> "Exercises Just recipe commands and formatting on demand."
                "jvmServerTest" -> "Exercises Java and Kotlin language servers across separate projects."
                "valaServerTest" -> "Exercises Meson commands and separate Vala language servers."
                "clangdTest" -> "Exercises C and C++ projects with CMake, Meson, clangd and clang-format."
                "goServerTest" -> "Exercises Go commands and gopls in modules and workspaces."
                "terraformServerTest" -> "Checks Kubernetes editing, terraform-ls and Terraform CLI validation."
                "rustServerTest" -> "Exercises Cargo commands and rust-analyzer in separate workspaces."
                "frontendServerTest" -> "Exercises TypeScript language servers and Prettier in separate packages."
                else -> "Exercises real Pyright and clangd processes."
            }
        val desktopTests = tasks.named<Test>("jvmTest").get()
        testClassesDirs = desktopTests.testClassesDirs
        classpath = desktopTests.classpath
        javaLauncher.set(desktopTests.javaLauncher)
        useJUnitPlatform()
        filter { includeTestsMatching("*$suite") }
        if (task == "scriptIndexBenchmark") {
            maxHeapSize = "256m"
            jvmArgs("-XX:ActiveProcessorCount=2")
        }
        maxParallelForks = 1
        outputs.upToDateWhen { false }
        testLogging.showStandardStreams = true
        if (task == "agentProviderLiveTest") {
            systemProperty("jetaprog.agent.probe", providers.gradleProperty("agentProbe").orNull.orEmpty())
        }
        if (task == "agentDesktopFixture") {
            val smoke = providers.gradleProperty("agentWindowSmoke").orElse("false")
            systemProperty("jetaprog.agent.window.smoke", smoke.get())
        }
        systemProperty("java.awt.headless", (task != "agentDesktopFixture").toString())
        systemProperty("user.home", temporaryDir.resolve("home").absolutePath)
    }
}

tasks.register<Test>("liveAgentRecoveryTest") {
    group = "verification"
    description = "Exercises Stop, restore and continuation using the installed Claude ACP agent."
    val desktopTests = tasks.named<Test>("jvmTest").get()
    testClassesDirs = desktopTests.testClassesDirs
    classpath = desktopTests.classpath
    javaLauncher.set(desktopTests.javaLauncher)
    useJUnitPlatform()
    filter { includeTestsMatching("*AgentRecoveryLiveTest") }
    maxParallelForks = 1
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
    doFirst { systemProperty("jetaprog.recovery.classpath", classpath.asPath) }
}

// Development runs keep debug logging; packaged builds default to INFO (see logback.xml).
tasks.matching { it.name == "run" || it.name == "hotRunJvm" }.configureEach {
    if (this is JavaExec) systemProperty("JETAPROG_LOG_LEVEL", "DEBUG")
}

// IDE launches bypass Compose's jvmArgs. macOS needs the name at JVM startup, before main().
tasks.withType<JavaExec>().matching { it.name == "jvmRun" || it.name == "hotRunJvm" }.configureEach {
    systemProperty("apple.awt.application.name", "JetaProg")
}

// Compose's run, jlink and jpackage tasks default to the JVM running Gradle, not
// the Kotlin toolchain. Pin them to the application toolchain so the bundled
// runtime matches the compiled bytecode.
val appJdkHome =
    javaToolchains
        .launcherFor { languageVersion.set(JavaLanguageVersion.of(libs.versions.jdk.get())) }
        .map { it.metadata.installationPath.asFile.absolutePath }

compose.desktop {
    application {
        javaHome = appJdkHome.get()
        mainClass = desktopMainClass

        jvmArgs +=
            listOf(
                "-Dskiko.vsync.enabled=false",
                "-Dide.can.use.coroutines.fork=false",
                "-Dapple.awt.application.name=JetaProg",
            )

        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        nativeDistributions {
            // Include modules used by the tooling APIs and dynamically loaded plugins.
            // Keep this list aligned with :app:desktop:suggestRuntimeModules.
            modules(
                // The Java API inspection resolves references against the full Java SE platform.
                "java.se",
                "java.instrument",
                "java.management",
                "java.naming",
                "java.scripting",
                "java.sql",
                "jdk.compiler",
                "jdk.unsupported",
            )
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "JetaProg"
            packageVersion = appVersion
            description = "JetaProg IDE - Modern Cross-Platform IDE"
            vendor = "Aleksandr Pavlov"
            licenseFile.set(rootProject.file("LICENSE"))

            macOS {
                bundleID = "su.kidoz.jetaprog"
                iconFile.set(project.file("src/jvmMain/resources/icon.icns"))
            }
            windows {
                iconFile.set(project.file("src/jvmMain/resources/icon.ico"))
                menuGroup = "JetaProg"
            }
            linux {
                iconFile.set(project.file("src/jvmMain/resources/icon.png"))
            }
        }
    }
}

tasks.register<Exec>("packageSignedReleaseMsi") {
    group = "distribution"
    description = "Signs a copy of the release launcher, packages it, and signs and verifies the MSI."
    dependsOn("createReleaseDistributable")
    val release =
        layout.buildDirectory
            .dir("compose/binaries/main-release")
            .get()
            .asFile
    commandLine(
        "powershell.exe",
        "-NoProfile",
        "-NonInteractive",
        "-File",
        rootProject.file("packaging/windows/Package-SignedRelease.ps1"),
        "-Image",
        release.resolve("app/JetaProg"),
        "-JPackage",
        file(appJdkHome.get()).resolve("bin/jpackage.exe"),
        "-Version",
        appVersion,
        "-OutputDirectory",
        release.resolve("signed"),
    )
}

// Use jpackage's actual order. Gradle's test classpath can hide duplicate classes in bundled JARs.
tasks.register<JavaExec>("verifyPackagedKotlin") {
    group = "verification"
    description = "Checks the packaged coroutine runtime and standalone Kotlin analysis."
    val image = tasks.named("createDistributable")
    val tests = tasks.named<Test>("jvmTest").get()
    dependsOn(image, "jvmTestClasses")
    javaLauncher.set(tests.javaLauncher)
    mainClass.set("su.kidoz.jetaprog.app.plugin.PackagedKotlinKt")
    val launcher =
        image.map { task ->
            task.outputs.files.asFileTree
                .matching { include("**/JetaProg.cfg") }
                .singleFile
        }
    classpath(
        launcher.map { cfg ->
            val lines = cfg.readLines()
            val flags = lines.filter { it.startsWith("java-options=-Dide.can.use.coroutines.fork=") }
            check(flags == listOf("java-options=-Dide.can.use.coroutines.fork=false")) {
                "Unexpected IntelliJ coroutine options in $cfg: $flags"
            }
            lines.filter { it.startsWith("app.classpath=") }.map { line ->
                val path = line.substringAfter("app.classpath=").replace('\\', '/')
                check(path.startsWith("\$APPDIR/")) { "Unknown classpath entry in $cfg: $line" }
                cfg.parentFile.resolve(path.removePrefix("\$APPDIR/")).also { check(it.isFile) { "Missing $it" } }
            }
        },
        tests.testClassesDirs,
    )
}
