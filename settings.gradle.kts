pluginManagement {
    repositories {
        mavenCentral()
        google()
        // The toolchain resolver is published only to the Plugin Portal.
        gradlePluginPortal {
            content {
                includeGroup("org.gradle.toolchains")
                includeGroup("org.gradle.toolchains.foojay-resolver-convention")
            }
        }
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "jetaprog"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
        // Gradle Tooling API is published here, not to Maven Central.
        maven("https://repo.gradle.org/gradle/libs-releases") {
            content { includeGroup("org.gradle") }
        }
    }
}

// Core
include(":core:common")
include(":core:configuration")
include(":core:database")
include(":core:lint")
include(":core:platform")
include(":core:project")
include(":core:settings")
include(":core:vcs")

// Editor
include(":editor:core")
include(":editor:syntax")
include(":editor:treesitter")

// App
include(":app:desktop")

// Plugins
include(":plugins:api")
include(":plugins:runtime")
include(":plugins:support")
include(":plugins:bundled:cfamily")
include(":plugins:bundled:cmake")
include(":plugins:bundled:dotnet")
include(":plugins:bundled:go")
include(":plugins:bundled:java")
include(":plugins:bundled:javascript")
include(":plugins:bundled:infrastructure")
include(":plugins:bundled:just")
include(":plugins:bundled:kotlin")
include(":plugins:bundled:python")
include(":plugins:bundled:rust")
include(":plugins:bundled:vala")
include(":plugins:bundled:meson")

// MCP
include(":mcp:server")

// ACP (Agent Client Protocol)
include(":acp:protocol")
include(":acp:client")
include(":acp:agent")
include(":acp:adapters:common")
include(":acp:adapters:codex")
include(":acp:adapters:claude")
include(":acp:adapters:zcode")

// LSP
include(":lsp:client")
include(":lsp:protocol")
include(":lsp:server")

// DAP
include(":dap:client")
include(":dap:jvm")
include(":dap:protocol")
include(":dap:service")

// Build System
include(":build-system:cargo")
include(":build-system:cmake")
include(":build-system:dotnet")
include(":build-system:go")
include(":build-system:gradle")
include(":build-system:maven")
include(":build-system:meson")
include(":build-system:python")
include(":build-system:server")
