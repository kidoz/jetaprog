package su.kidoz.jetaprog.app.python

import su.kidoz.jetaprog.configuration.ConfigurationSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LaunchJsonImportTest {
    private val sample =
        """
        {
            // JetaProg debug configs
            "version": "0.2.0",
            "configurations": [
                {
                    "name": "FastAPI module",
                    "type": "debugpy",
                    "request": "launch",
                    "module": "uvicorn",
                    "args": ["main:app", "--reload"],
                    "cwd": "${'$'}{workspaceFolder}",
                    "env": { "APP_URL": "http://localhost:8000" },
                },
                {
                    "name": "Run script",
                    "type": "python",
                    "request": "launch",
                    "program": "${'$'}{workspaceFolder}/src/run.py",
                    "args": ["--port", "9000",],
                    "python": "${'$'}{env:HOME}/python-venv/bin/python",
                },
                {
                    "name": "Attach 5678",
                    "type": "debugpy",
                    "request": "attach",
                    "connect": { "host": "127.0.0.1", "port": 5678, },
                },
                {
                    "name": "Java ignored",
                    "type": "java",
                    "request": "launch",
                    "mainClass": "Main"
                },
            ]
        }
        """.trimIndent()

    @Test
    fun parsesJsoncLaunchConfigsAndAttachConfigs() {
        val configs = LaunchJsonImport.parse(sample, "/workspace/app", mapOf("HOME" to "/Users/test"))
        assertEquals(3, configs.size, configs.map { it.name }.toString())
        assertEquals(listOf("FastAPI module", "Run script", "Attach 5678"), configs.map { it.name })

        val first = configs[0].settings as ConfigurationSettings.Python
        assertEquals("uvicorn", first.module)
        assertEquals(listOf("main:app", "--reload"), first.scriptArguments)
        assertEquals("/workspace/app", first.workingDirectory)
        assertEquals("http://localhost:8000", first.environment["APP_URL"])

        val second = configs[1].settings as ConfigurationSettings.Python
        assertEquals("/workspace/app/src/run.py", second.scriptPath)
        assertEquals(listOf("--port", "9000"), second.scriptArguments)
        assertEquals("/Users/test/python-venv/bin/python", second.pythonInterpreter)

        val third = configs[2].settings as ConfigurationSettings.Python
        assertEquals("127.0.0.1", third.attachHost)
        assertEquals(5678, third.attachPort)
        assertTrue(configs[2].settings !is ConfigurationSettings.Gradle)
    }

    @Test
    fun jsoncStripperPreservesUrlsAndCommentsInsideStrings() {
        val text = """{"url": "http://x/*keep*/", /* block */ "list": [1, 2,], // end""" + "\n}"
        val configs = LaunchJsonImport.stripJsonc(text)
        assertTrue("\"http://x/*keep*/\"" in configs)
        assertTrue(!configs.contains("block"))
        assertTrue(configs.contains("[1, 2]"))
    }
}
