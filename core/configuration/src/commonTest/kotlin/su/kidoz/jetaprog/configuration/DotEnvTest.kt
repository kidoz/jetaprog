package su.kidoz.jetaprog.configuration

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DotEnvTest {
    @Test
    fun parsesCommentsExportsQuotesAndInlineComments() {
        val env =
            DotEnv.parse(
                """
                # comment
                export SERVICE=checkout
                PORT = 8000
                SINGLE='a # b'
                DOUBLE="line1\nline2 \"ok\""
                UNQUOTED=value # trailing comment
                HASH=value#keep
                EMPTY=
                """.trimIndent(),
            )
        assertEquals("checkout", env["SERVICE"])
        assertEquals("8000", env["PORT"])
        assertEquals("a # b", env["SINGLE"])
        assertEquals("line1\nline2 \"ok\"", env["DOUBLE"])
        assertEquals("value", env["UNQUOTED"])
        assertEquals("value#keep", env["HASH"])
        assertEquals("", env["EMPTY"])
    }

    @Test
    fun explicitEnvironmentOverridesDotEnvAndWorkingDirFileIsUsed() {
        val dir =
            java.nio.file.Files
                .createTempDirectory("dotenv-test")
                .toFile()
        try {
            File(dir, ".env").writeText("TOKEN=from-file\nSERVICE=svc\n")
            val settings =
                ConfigurationSettings.Python(
                    scriptPath = "main.py",
                    workingDirectory = dir.absolutePath,
                    environment = mapOf("TOKEN" to "explicit"),
                )
            val merged = DotEnv.mergedEnvironment(settings, projectRoot = null)
            assertEquals(mapOf("TOKEN" to "explicit", "SERVICE" to "svc"), merged)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun explicitEnvFilePathIsResolvedRelativeToWorkingDirectory() {
        val dir =
            java.nio.file.Files
                .createTempDirectory("dotenv-rel")
                .toFile()
        try {
            File(dir, "env/prod.env").apply { parentFile.mkdirs() }.writeText("MODE=prod\n")
            val settings =
                ConfigurationSettings.Python(
                    scriptPath = "main.py",
                    workingDirectory = dir.absolutePath,
                    envFile = "env/prod.env",
                )
            assertTrue(DotEnv.mergedEnvironment(settings, null)["MODE"] == "prod")
        } finally {
            dir.deleteRecursively()
        }
    }
}
