package su.kidoz.jetaprog.app.python

import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration

internal object FastApiRunConfigs {
    fun buildUvicornConfiguration(
        app: FastApiAppCandidate,
        pythonExecutable: String?,
        rootDirectory: String,
        host: String = "127.0.0.1",
        port: Int = 8000,
        reload: Boolean = true,
        workers: Int = 1,
        environment: Map<String, String> = emptyMap(),
        envFile: String? = null,
        extraArguments: List<String> = emptyList(),
    ): RunConfiguration {
        val safePort = port.coerceIn(1, 65535)
        val args =
            mutableListOf<String>(
                app.uvicornTarget,
                "--host",
                host.ifBlank { "127.0.0.1" },
                "--port",
                safePort.toString(),
            )
        if (reload) args.add("--reload")
        if (app.factory) args.add("--factory")
        if (!reload && workers > 1) {
            args.add("--workers")
            args.add(workers.toString())
        }
        args.addAll(extraArguments)
        val settings =
            ConfigurationSettings.Python(
                scriptPath = "",
                pythonInterpreter =
                    pythonExecutable ?: su.kidoz.jetaprog.configuration
                        .defaultPythonInterpreter(),
                scriptArguments = args,
                workingDirectory = rootDirectory,
                module = "uvicorn",
                environment = environment,
                envFile = envFile,
            )
        return RunConfiguration(
            id = ConfigurationId.generate(),
            name = "FastAPI: ${app.module}:${app.objectName}",
            type = ConfigurationType.PYTHON,
            settings = settings,
        )
    }
}
