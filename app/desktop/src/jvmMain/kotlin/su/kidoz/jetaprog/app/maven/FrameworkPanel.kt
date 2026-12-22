package su.kidoz.jetaprog.app.maven

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.build.maven.MavenModule
import su.kidoz.jetaprog.plugins.java.spring.FrameworkIndex
import su.kidoz.jetaprog.plugins.java.spring.FrameworkSite
import java.io.File

@Composable
internal fun FrameworkPanel(
    module: MavenModule,
    navigate: (File, Int) -> Unit,
) {
    val directory = module.directory
    val sites by key(module) {
        produceState<List<FrameworkSite>?>(null) {
            value = FrameworkIndex.scan(directory, module.sources + directory.resolve("src/main/resources"))
        }
    }
    val all = sites.orEmpty()
    val colors = LocalIntelliJColors.current
    var query by remember(module) { mutableStateOf("") }
    IntelliJTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth(),
        placeholder = "Filter beans, injections and routes",
    )
    Text(
        if (sites == null) {
            "Reading sources…"
        } else {
            "${all.size} source candidates · Runtime conditions may change wiring"
        },
        color = colors.textSecondary,
    )
    val rows =
        remember(all, query) {
            all
                .filter { (it.kind + " " + it.name + " " + it.types.joinToString()).contains(query, true) }
                .flatMap { item -> listOf(item to item.kind) + item.candidates(all).map { it to "    → Candidate" } }
        }
    LazyColumn(Modifier.height(260.dp).fillMaxWidth()) {
        items(rows) { (item, kind) ->
            Text(
                "$kind  ${item.name}    ${item.file.relativeTo(directory)}:${item.line + 1}",
                Modifier.fillMaxWidth().clickable { navigate(item.file, item.line) }.padding(vertical = 5.dp),
                color = colors.textPrimary,
            )
        }
    }
}
