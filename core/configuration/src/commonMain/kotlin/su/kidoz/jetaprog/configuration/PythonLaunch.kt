package su.kidoz.jetaprog.configuration

/** Validates the target before any before-launch tasks or manager side effects. */
public val ConfigurationSettings.pythonProblem: String?
    get() =
        when (this) {
            is ConfigurationSettings.Python -> {
                when {
                    pythonInterpreter.isBlank() -> {
                        "Choose a Python interpreter."
                    }

                    module.isNullOrBlank() && scriptPath.isBlank() && consoleScript.isNullOrBlank() -> {
                        "Enter a Python script or module."
                    }

                    else -> {
                        null
                    }
                }
            }

            is ConfigurationSettings.Poetry -> {
                managerProblem(command.value, arguments)
            }

            is ConfigurationSettings.Uv -> {
                managerProblem(command.value, arguments)
            }

            else -> {
                null
            }
        }

internal fun managerProblem(
    command: String,
    arguments: List<String>,
): String? {
    if (command !in listOf("run", "add", "remove")) return null
    var skip = false
    for (argument in arguments) {
        if (skip) {
            skip = false
        } else if (argument in optionsWithValues) {
            skip = true
        } else if (argument.isNotBlank() && !argument.startsWith("-")) {
            return null
        }
    }
    return if (command == "run") "Enter a command or script to run." else "Enter a package name."
}

private val optionsWithValues =
    setOf(
        "--package",
        "--group",
        "-G",
        "--extra",
        "--with",
        "--without",
        "--python",
        "--project",
        "--directory",
        "--env-file",
        "--index",
        "--source",
        "--optional",
        "--only-group",
        "--no-group",
    )

/** Runs installed Python entry points with the name passed as data, never interpolated into code. */
public const val PYTHON_ENTRY_POINT: String =
    "from importlib.metadata import entry_points; import sys; sys.argv.pop(0); " +
        "matches=[ep for group in ('console_scripts','gui_scripts') " +
        "for ep in entry_points(group=group, name=sys.argv[0])]; " +
        "sys.exit(matches[0].load()() if matches else 'Entry point missing. Install the project first.')"

/** Preserve additional source roots in both the debugger and the normal process. */
public fun ConfigurationSettings.Python.launchEnvironment(): Map<String, String> {
    if (pythonPath.isEmpty()) return environment
    val paths = pythonPath + listOfNotNull(environment["PYTHONPATH"])
    return environment + ("PYTHONPATH" to paths.joinToString(System.getProperty("path.separator")))
}
