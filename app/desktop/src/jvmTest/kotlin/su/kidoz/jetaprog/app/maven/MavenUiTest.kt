package su.kidoz.jetaprog.app.maven

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MavenUiTest {
    @Test
    fun openDependenciesAndDebugSelectedBootApplication() =
        runComposeUiTest {
            val root = Files.createTempDirectory("maven panel").toFile()
            val scope = CoroutineScope(Dispatchers.Default)
            try {
                root.resolve("pom.xml").writeText(
                    "<project><groupId>app</groupId><artifactId>demo</artifactId><build><plugins>" +
                        "<plugin><artifactId>spring-boot-maven-plugin</artifactId></plugin></plugins></build>" +
                        "<dependencies><dependency><groupId>example</groupId><artifactId>demo</artifactId>" +
                        "<version>1</version></dependency></dependencies></project>",
                )
                val model =
                    ProjectMaven(scope, root.path, JvmProcessExecutor(), { error("Passive") }, {}, {}, { false })
                model.open()
                runBlocking { withTimeout(5000) { model.state.first { !it.busy } } }
                var launched: ConfigurationIntent.EditorTarget? = null
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        MavenDialog(model, { launched = it }, { _, _ -> })
                    }
                }
                onNodeWithText("Sync Maven").assertIsDisplayed()
                onNodeWithText("example:demo:1", substring = true).assertIsDisplayed()
                onNodeWithText("Offline").performClick()
                onNodeWithText("Run").performClick()
                onNodeWithText("Spring profiles").assertIsDisplayed()
                onNodeWithText("Debug").performClick()
                val action = requireNotNull(launched)
                assertTrue(action.debug)
                val config = action.target.settings as ConfigurationSettings.Java
                assertEquals("spring-boot:run", config.task)
                assertTrue("-o" in config.buildArguments)
            } finally {
                scope.cancel()
                root.deleteRecursively()
            }
        }
}
