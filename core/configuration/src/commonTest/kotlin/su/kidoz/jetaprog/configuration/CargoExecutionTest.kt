package su.kidoz.jetaprog.configuration

import su.kidoz.jetaprog.build.cargo.CargoMember
import su.kidoz.jetaprog.build.cargo.CargoMemberTarget
import su.kidoz.jetaprog.build.cargo.CargoMetadata
import su.kidoz.jetaprog.build.cargo.RustDiagnostics
import su.kidoz.jetaprog.configuration.discovery.configurations
import su.kidoz.jetaprog.configuration.execution.cargoExecutable
import su.kidoz.jetaprog.configuration.execution.cargoProcess
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CargoExecutionTest {
    @Test
    fun discoverOnlyWorkspaceMembersWithExplicitTargetSelection() {
        val root = File("workspace").canonicalFile
        val pkg =
            CargoMember(
                "tool",
                "tools",
                "2024",
                root.resolve("engine/tool/Cargo.toml").path,
                listOf(
                    CargoMemberTarget("first", listOf("bin")),
                    CargoMemberTarget("second", listOf("bin")),
                    CargoMemberTarget("sample", listOf("example"), listOf("bin"), listOf("special")),
                    CargoMemberTarget("smoke", listOf("test")),
                    CargoMemberTarget("build-script-build", listOf("custom-build")),
                ),
            )
        val metadata =
            CargoMetadata(
                root.resolve("engine").path,
                listOf(pkg.id),
                listOf(pkg, pkg.copy(id = "other", name = "other")),
            )
        val targets = metadata.configurations(root.path)
        val runs = targets.map { it.settings }.filterIsInstance<ConfigurationSettings.CargoRun>()
        assertEquals(listOf("first", "second"), runs.mapNotNull { it.bin })
        val sample = runs.single { it.example == "sample" }.copy(programArguments = listOf("a b", "--release"))
        val process = sample.cargoProcess(root.path)
        assertEquals(root.resolve("engine").path, process.workingDirectory)
        assertEquals(
            listOf(
                "cargo",
                "run",
                "--package=tools",
                "--features=special",
                "--example=sample",
                "--",
                "a b",
                "--release",
            ),
            process.command,
        )
        assertFailsWith<IllegalArgumentException> { sample.copy(bin = "first").cargoProcess(root.path) }
        assertTrue(targets.none { "other" in it.name })
        val smoke =
            targets.map { it.settings }.filterIsInstance<ConfigurationSettings.CargoTest>().single {
                it.integrationTest == "smoke"
            }
        assertEquals(listOf("cargo", "test", "--package=tools", "--test=smoke"), smoke.cargoProcess(root.path).command)
        assertFailsWith<IllegalArgumentException> { smoke.copy(lib = true).cargoProcess(root.path) }
        assertEquals(
            targets,
            ConfigurationStorageData(configurations = targets).toJson().toConfigurationStorageData().configurations,
        )
    }

    @Test
    fun debugSelectsAnActualExecutableAndRejectsAmbiguousBuilds() {
        val binary = """{"reason":"compiler-artifact","target":{"kind":["bin"]},"executable":"path with spaces"}"""
        val test = """{"reason":"compiler-artifact","profile":{"test":true},"executable":"tests"}"""
        val script = """{"reason":"compiler-artifact","target":{"kind":["custom-build"]},"executable":"build"}"""
        val output = listOf(binary, script, test).joinToString("\n")
        assertEquals("path with spaces", cargoExecutable(output, false))
        assertEquals("tests", cargoExecutable(output, true))
        assertFailsWith<IllegalArgumentException> {
            cargoExecutable(
                output + "\n" + binary.replace("path", "other"),
                false,
            )
        }
        assertFailsWith<IllegalStateException> { cargoExecutable(script, false) }
    }

    @Test
    fun diagnosticsKeepDriveLettersAndIgnoreStrayArrows() {
        val parser = RustDiagnostics()
        val arrow = """  --> C:\my crate\src\lib.rs:12:8"""
        assertNull(parser.accept(arrow))
        assertNull(parser.accept("\u001b[31merror[E0308]\u001b[0m: mismatched types"))
        val problem = requireNotNull(parser.accept(arrow))
        assertEquals("""C:\my crate\src\lib.rs""", problem.path)
        assertEquals(12, problem.line)
        assertEquals(8, problem.column)
        assertEquals("E0308", problem.code)
        assertNull(parser.accept(arrow))
    }
}
