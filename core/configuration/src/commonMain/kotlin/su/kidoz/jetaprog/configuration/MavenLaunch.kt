package su.kidoz.jetaprog.configuration

import su.kidoz.jetaprog.platform.process.ProcessConfig

/** A single command mapping for the Run window and the JVM debug adapter. */
public fun ConfigurationSettings.Java.mavenLaunch(
    workspace: String,
    debugPort: Int? = null,
): ProcessConfig {
    val cwd = workingDirectory ?: workspace
    val goals = task.split(' ').filter(String::isNotBlank)
    val boot = "spring-boot:run" in goals
    val micro = "mn:run" in goals
    val env = environment.toMutableMap()
    val jdwp = debugPort?.let { "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$it" }
    val vm = (jvmArguments + listOfNotNull(jdwp)).joinToString(" ")
    val args = programArguments.joinToString(" ")
    val main = mainClass?.takeIf { it.isNotBlank() }
    val invocation =
        buildList {
            add(mavenCommand(cwd, executable))
            addAll(goals)
            addAll(buildArguments)
            when {
                boot -> {
                    if (vm.isNotBlank()) add("-Dspring-boot.run.jvmArguments=$vm")
                    if (args.isNotBlank()) add("-Dspring-boot.run.arguments=$args")
                    main?.let { add("-Dspring-boot.run.main-class=$it") }
                }

                micro -> {
                    if (jvmArguments.isNotEmpty()) add("-Dmn.jvmArgs=${jvmArguments.joinToString(" ")}")
                    if (args.isNotBlank()) add("-Dmn.appArgs=$args")
                    main?.let { add("-Dexec.mainClass=$it") }
                    if (debugPort != null) {
                        add("-Dmn.debug=true")
                        add("-Dmn.debug.host=127.0.0.1")
                        add("-Dmn.debug.port=$debugPort")
                        add("-Dmn.debug.suspend=true")
                        add("-Dmn.watch=false")
                    }
                }

                else -> {
                    if (vm.isNotBlank()) {
                        env["MAVEN_OPTS"] =
                            listOfNotNull(
                                env["MAVEN_OPTS"]?.takeIf { it.isNotBlank() },
                                vm,
                            ).joinToString(" ")
                    }
                    main?.let { add("-Dexec.mainClass=$it") }
                    if (args.isNotBlank()) add("-Dexec.args=$args")
                    testFilter?.takeIf { it.isNotBlank() }?.let { add("-Dtest=$it") }
                    if (debugPort != null && command == JavaCommand.TEST) add("-DforkCount=0")
                }
            }
        }
    return ProcessConfig(invocation, cwd, env, killDescendants = true)
}
