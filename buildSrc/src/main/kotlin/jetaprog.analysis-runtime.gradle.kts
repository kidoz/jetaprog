// The IntelliJ components JAR embeds its own coroutines, invisible to Gradle version resolution.
val filtered = Attribute.of("su.kidoz.jetaprog.analysis.filtered", Boolean::class.javaObjectType)
dependencies {
    artifactTypes.maybeCreate("jar").attributes.attribute(filtered, false)
    registerTransform(FilterAnalysisCoroutines::class) {
        from.attribute(filtered, false)
        to.attribute(filtered, true)
    }
}

// Include Compose hot reload's separate development runtime classpaths.
configurations.configureEach {
    if (name.endsWith("RuntimeClasspath")) attributes.attribute(filtered, true)
}

// IntelliJCoroutinesFacade caches this switch on first use.
tasks.withType<Test>().configureEach {
    systemProperty("ide.can.use.coroutines.fork", "false")
}
tasks.withType<JavaExec>().configureEach {
    systemProperty("ide.can.use.coroutines.fork", "false")
}
