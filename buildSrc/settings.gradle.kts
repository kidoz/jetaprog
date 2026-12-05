pluginManagement {
    repositories {
        mavenCentral()
        google()
        // The kotlin-dsl plugin is published only to the Plugin Portal.
        gradlePluginPortal {
            content {
                includeGroup("org.gradle.kotlin")
                includeGroup("org.gradle.kotlin.kotlin-dsl")
            }
        }
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "buildSrc"
