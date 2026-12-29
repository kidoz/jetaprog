group = "su.kidoz.jetaprog"
// YY.m.build uses an unpadded month and restarts at build 1 each month (26.12.1, 27.1.1).
version = "26.12.1"

val projectTaskPaths: (String) -> List<String> = { taskName ->
    subprojects
        .filter { project -> project.buildFile.isFile }
        .map { project -> "${project.path}:$taskName" }
}

tasks.register("test") {
    group = "verification"
    description = "Runs tests for every JetaProg module."
    dependsOn(projectTaskPaths("allTests"))
}

tasks.register("verify") {
    group = "verification"
    description = "Runs the complete JetaProg build and quality gate."
    dependsOn(projectTaskPaths("build"))
}
