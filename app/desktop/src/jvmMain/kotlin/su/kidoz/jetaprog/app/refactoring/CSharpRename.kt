package su.kidoz.jetaprog.app.refactoring

import kotlinx.coroutines.CancellationException
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import java.io.File

/** The reviewed file snapshots and the server request bound to that preview. */
public class ServerRename internal constructor(
    internal val sources: Map<String, String>,
    internal val request: suspend (String) -> LspWorkspaceEdit,
)

private const val ROSLYN = "roslyn-language-server"
private val identifier = Regex("""@?[_\p{L}\p{Nl}][\p{L}\p{Nl}\p{Nd}\p{Pc}\p{Mn}\p{Mc}\p{Cf}]*""")

/** Use a single Roslyn session for the preview and the final binding-aware edits. */
internal suspend fun prepareCSharpRename(
    registry: LanguageRegistry,
    files: FileSystem,
    root: String,
    path: String,
    position: TextPosition,
    content: String,
): RenamePreparation {
    val uri = fileUri(path)
    val server =
        registry.synchronizedServer(ROSLYN, uri, content)
            ?: return RenamePreparation.Unavailable("Sync .NET and wait for Roslyn before renaming a C# symbol.")
    return try {
        val range =
            server.prepareRename(uri, position)
                ?: return RenamePreparation.Unavailable("Place the caret on a C# symbol that can be renamed.")
        val name = SourceLines(content).text(range)
        require(identifier.matches(name)) { "This C# symbol cannot be renamed here." }
        val rootPath = File(root).canonicalFile.toPath()
        val origin = File(path).canonicalPath
        val locations =
            server.renameLocations(uri, position).groupBy {
                require(it.uri.startsWith("file:")) { "Rename includes a non-file location." }
                val file = File(it.uri.filePath()).canonicalFile
                require(file.toPath().startsWith(rootPath)) { "Rename includes files outside the workspace." }
                file.path
            }
        require(origin in locations) { "Roslyn could not resolve the selected symbol." }
        val snapshots = mutableMapOf<String, String>()
        val occurrences =
            locations.mapValues { (file, refs) ->
                val source = if (file == origin) content else files.readText(file).getOrThrow()
                snapshots[file] = source
                val lines = SourceLines(source)
                refs
                    .map { ref ->
                        require(lines.text(ref.range).removePrefix("@") == name.removePrefix("@")) {
                            "References changed. Save affected files and try Rename again."
                        }
                        lines.occurrence(ref.range)
                    }.distinct()
                    .sortedBy { it.startOffset }
            }
        val rename =
            ServerRename(snapshots) { newName ->
                require(identifier.matches(newName) && newName != name) { "Enter a different, valid C# identifier." }
                check(registry.synchronizedServer(ROSLYN, uri, content) === server) {
                    "Roslyn or the source changed. Start Rename again."
                }
                checkNotNull(server.rename(uri, position, newName)) { "Roslyn could not compute this rename." }
            }
        RenamePreparation.Ready(RenamePlan(name, path, content, occurrences, rename))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        RenamePreparation.Unavailable(failure.message ?: "Roslyn could not prepare the rename.")
    }
}

internal class SourceLines(
    private val source: String,
) {
    private val starts =
        buildList {
            add(0)
            source.forEachIndexed { index, char -> if (char == '\n') add(index + 1) }
        }

    fun occurrence(range: LspRange): RenameOccurrence {
        val line = range.start.line
        require(line == range.end.line && line in starts.indices)
        val start = starts[line]
        val end = starts.getOrNull(line + 1)?.minus(1) ?: source.length
        require(range.start.character in 0 until range.end.character && range.end.character <= end - start)
        return RenameOccurrence(start + range.start.character, start + range.end.character)
    }

    fun text(range: LspRange): String = occurrence(range).let { source.substring(it.startOffset, it.endOffset) }
}
