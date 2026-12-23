package su.kidoz.jetaprog.app.project

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectState
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectTemplateAndCreatorTest {
    @Test
    fun cAndCppTemplatesOfferCMakeAndMeson() {
        assertEquals(listOf(BuildTool.CMAKE, BuildTool.MESON), ProjectLanguage.C.availableBuildTools())
        assertEquals(listOf(BuildTool.CMAKE, BuildTool.MESON), ProjectLanguage.CPP.availableBuildTools())
        assertEquals(CCMakeTemplate, getTemplate(ProjectLanguage.C, BuildTool.CMAKE))
        assertEquals(CMesonTemplate, getTemplate(ProjectLanguage.C, BuildTool.MESON))
        assertEquals(CppCMakeTemplate, getTemplate(ProjectLanguage.CPP, BuildTool.CMAKE))
        assertEquals(CppMesonTemplate, getTemplate(ProjectLanguage.CPP, BuildTool.MESON))

        val cState = NewProjectState(language = ProjectLanguage.C)
        assertFalse(cState.needsPackage)
        assertEquals("C23", cState.availableSdkVersions.first())
        val cppState = NewProjectState(language = ProjectLanguage.CPP)
        assertEquals("C++23", cppState.availableSdkVersions.first())
    }

    @Test
    fun creatorGeneratesValidCMakeAndMesonNativeTemplates() =
        runTest {
            val base = Files.createTempDirectory("native-templates").toFile()
            try {
                val creator = ProjectCreator(JvmFileSystem(), JvmProcessExecutor())
                val cases =
                    listOf(
                        Triple("c_cmake", CCMakeTemplate, "C23"),
                        Triple("cpp_cmake", CppCMakeTemplate, "C++20"),
                        Triple("c_meson", CMesonTemplate, "C17"),
                    )
                for ((name, template, standard) in cases) {
                    val result =
                        creator.createProject(
                            ProjectConfig(
                                name = name,
                                location = base.absolutePath,
                                template = template,
                                packageName = "",
                                initGit = false,
                                createReadme = true,
                                sdkVersion = standard,
                            ),
                        )
                    assertTrue(result.isSuccess, result.exceptionOrNull()?.message)
                    val dir = File(base, name)
                    val buildFile = if (template.buildTool == BuildTool.CMAKE) "CMakeLists.txt" else "meson.build"
                    val source = if (template.language == ProjectLanguage.C) "src/main.c" else "src/main.cpp"
                    assertTrue(File(dir, buildFile).isFile)
                    assertTrue(File(dir, source).isFile)
                    assertTrue(File(dir, ".gitignore").isFile)
                    assertTrue(File(dir, "README.md").isFile)
                }
                assertTrue("C_STANDARD 23" in File(base, "c_cmake/CMakeLists.txt").readText())
                assertTrue("cxx_std_20" in File(base, "cpp_cmake/CMakeLists.txt").readText())
                assertTrue("c_std=c17" in File(base, "c_meson/meson.build").readText())
            } finally {
                base.deleteRecursively()
            }
        }
}
