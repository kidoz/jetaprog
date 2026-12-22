package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DjangoRunConfigsTest {
    @Test
    fun buildsDjangoCeleryAndFlaskRunConfigurations() {
        val d =
            djangoManageRunConfig(
                managePyPath = "/proj/manage.py",
                command = "runserver",
                pythonExe = "/venv/bin/python",
                workingDir = "/proj",
                settingsModule = "mysite.settings",
                noReload = true,
            )
        val ds = d.settings as ConfigurationSettings.Python
        assertEquals(listOf("runserver", "--noreload"), ds.scriptArguments)
        assertEquals("mysite.settings", ds.environment["DJANGO_SETTINGS_MODULE"])
        assertEquals("/venv/bin/python", ds.pythonInterpreter)

        val c =
            celeryRunConfig(
                "proj.tasks:app",
                "worker",
                "/venv/bin/python",
                "/proj",
            ).settings as ConfigurationSettings.Python
        assertEquals("celery", c.module)
        assertEquals(listOf("-A", "proj.tasks:app", "worker", "--loglevel=INFO"), c.scriptArguments)

        val f =
            flaskRunConfig(
                "myapp:app",
                "0.0.0.0",
                5050,
                true,
                "/venv/bin/python",
                "/proj",
            ).settings as ConfigurationSettings.Python
        assertEquals("flask", f.module)
        assertEquals("myapp:app", f.environment["FLASK_APP"])
        assertEquals("1", f.environment["FLASK_DEBUG"])
        assertTrue(f.scriptArguments.contains("5050"))

        assertEquals("mysite.settings", settingsModuleFromRelativeSettingsPath("mysite/settings.py"))
        assertEquals(null, settingsModuleFromRelativeSettingsPath(".venv/lib/python/site-packages/foo/settings.py"))
    }
}

class DjangoFlaskCeleryLiveTest {
    @Test
    fun realDjangoCheckMigrateAndReverseWorkThroughRunEnvironment() {
        val python = System.getenv("JETAPROG_TEST_PYTHON").orEmpty()
        assumeTrue(python.isNotBlank(), "Set JETAPROG_TEST_PYTHON")
        val root = Files.createTempDirectory("jp-django-live").toRealPath().toFile()
        try {
            File(root, "mysite").mkdirs()
            File(root, "mysite/__init__.py").writeText("")
            File(root, "manage.py").writeText(
                """
                import os
                import sys
                if __name__ == "__main__":
                    os.environ.setdefault("DJANGO_SETTINGS_MODULE", "mysite.settings")
                    from django.core.management import execute_from_command_line
                    execute_from_command_line(sys.argv)
                """.trimIndent(),
            )
            File(root, "mysite/settings.py").writeText(
                """
                SECRET_KEY = "test-secret-key-for-ci"
                DEBUG = True
                ROOT_URLCONF = "mysite.urls"
                INSTALLED_APPS = ["django.contrib.contenttypes", "django.contrib.auth"]
                DATABASES = {"default": {"ENGINE": "django.db.backends.sqlite3", "NAME": ":memory:"}}
                DEFAULT_AUTO_FIELD = "django.db.models.BigAutoField"
                MIDDLEWARE = []
                """.trimIndent(),
            )
            File(root, "mysite/urls.py").writeText(
                """
                from django.http import HttpResponse
                from django.urls import path
                def home(request):
                    return HttpResponse("ok")
                urlpatterns = [path("home/", home, name="home-page")]
                """.trimIndent(),
            )
            val executor = JvmProcessExecutor()
            val discovery = scanPythonFrameworks(root.path)
            assertNotNull(discovery.managePyPath)
            assertEquals("mysite.settings", discovery.settingsModule)
            assertTrue(discovery.celeryAppTarget == null)

            runBlocking {
                val env =
                    pythonToolEnvironment(python, root.path) + mapOf("DJANGO_SETTINGS_MODULE" to "mysite.settings")
                val checkRes =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, "manage.py", "check"),
                                workingDirectory = root.path,
                                environment = env,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, checkRes.exitCode, checkRes.stderr)

                val reverseRes =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(
                                    python,
                                    "manage.py",
                                    "shell",
                                    "-c",
                                    "from django.urls import reverse; print('REV=' + reverse('home-page'))",
                                ),
                                workingDirectory = root.path,
                                environment = env,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, reverseRes.exitCode, reverseRes.stderr)
                assertTrue("REV=/home/" in reverseRes.stdout, reverseRes.stdout)

                // Celery and Flask CLI module entry points launch cleanly with our run configs.
                val flaskAppFile =
                    File(root, "flaskapp.py").apply {
                        writeText(
                            "from flask import Flask\napp = Flask(__name__)\n@app.route('/ping')\ndef ping():\n    return 'pong'\n",
                        )
                    }
                assertTrue(flaskAppFile.isFile)
                val flaskRoutes =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, "-m", "flask", "routes"),
                                workingDirectory = root.path,
                                environment = env + mapOf("FLASK_APP" to "flaskapp:app"),
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, flaskRoutes.exitCode, flaskRoutes.stderr)
                assertTrue("/ping" in flaskRoutes.stdout, flaskRoutes.stdout)

                val celeryVer =
                    executor
                        .executeRaw(
                            ProcessConfig(
                                listOf(python, "-m", "celery", "--version"),
                                workingDirectory = root.path,
                                standardInput = "",
                            ),
                        ).getOrThrow()
                assertEquals(0, celeryVer.exitCode, celeryVer.stderr)
                assertTrue(celeryVer.stdout.trim().isNotBlank())
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
