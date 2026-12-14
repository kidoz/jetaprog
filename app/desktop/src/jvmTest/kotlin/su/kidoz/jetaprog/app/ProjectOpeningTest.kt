package su.kidoz.jetaprog.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningStage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectOpeningTest {
    @Test
    fun restoresTheWorkspaceBeforePublishingTheProject() =
        runBlocking {
            val root = Files.createTempDirectory("jetaprog-opening").toRealPath().toFile()
            root.resolve("notes.txt").writeText("Saved text")
            root.resolve(".jetaprog").mkdir()
            root.resolve(".jetaprog/workspace.json").writeText(
                """{"openTabs":[{"filePath":"notes.txt"}],"activeTabIndex":0}""",
            )
            val app = JetaProgApplication()
            val stages = mutableListOf<ProjectOpeningStage>()
            val observer =
                launch(Dispatchers.Unconfined) {
                    app.welcomeViewModel.state.collect { state ->
                        state.opening?.let { stages.add(it.stage) }
                    }
                }
            val firstEditor =
                async(Dispatchers.Unconfined) {
                    val session = app.session.filterNotNull().first()
                    session.editorViewModel.state.value
                }
            try {
                app.openProject(root.path)
                assertNotNull(app.session.value)
                assertEquals("notes.txt", firstEditor.await().activeTab?.name)
                assertTrue(ProjectOpeningStage.LOADING_PLUGINS in stages)
                assertTrue(ProjectOpeningStage.RESTORING_WORKSPACE in stages)
                assertNull(app.welcomeViewModel.state.value.opening)
                app.closeProject()
                assertNull(app.session.value)
                assertEquals(emptyList(), app.mcpServer.tools.list())
            } finally {
                firstEditor.cancel()
                observer.cancelAndJoin()
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
