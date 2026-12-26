plugins {
    id("jetaprog.multiplatform")
    id("jetaprog.analysis-runtime")
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(projects.core.common)
                api(projects.core.lint)
                api(projects.core.settings)
                api(projects.plugins.api)
                api(projects.plugins.support)
                api(projects.buildSystem.gradle)
                api(projects.editor.syntax)
                implementation(libs.coroutines.core)
            }
        }
        jvmMain {
            dependencies {
                implementation(projects.core.platform)
                // K2 standalone analysis and PSI parsing
                implementation(libs.kotlin.analysis.api)
                // Expose the compiler's AnalysisFlags at compile time. The API already supplies this jar at runtime.
                compileOnly(libs.kotlin.analysis.implementation)
                // Embedded LSP server
                implementation(projects.lsp.server)
                implementation(libs.kotlin.logging)
            }
        }
    }
}
