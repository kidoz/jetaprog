import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
val jdkVersion = catalog.findVersion("jdk").get().requiredVersion

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        allWarningsAsErrors.set(true)
        jvmTarget.set(JvmTarget.fromTarget(jdkVersion))
        freeCompilerArgs.addAll(
            "-Xjsr305=strict",
        )
    }
}

tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = jdkVersion
    targetCompatibility = jdkVersion
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

ktlint {
    version.set(catalog.findVersion("ktlintEngine").get().requiredVersion)
    outputToConsole.set(true)
    ignoreFailures.set(false)
    filter {
        exclude("**/generated/**")
    }
}

detekt {
    // Multiplatform sources live under commonMain, jvmMain and matching test sets.
    source.setFrom(
        fileTree("src") {
            include("**/*.kt", "**/*.kts")
            exclude("**/generated/**")
        },
    )
    buildUponDefaultConfig.set(true)
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    parallel.set(true)
}

tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    failOnSeverity.set(dev.detekt.gradle.extensions.FailOnSeverity.Warning)
    reports {
        html.required.set(true)
        checkstyle.required.set(false)
    }
}
