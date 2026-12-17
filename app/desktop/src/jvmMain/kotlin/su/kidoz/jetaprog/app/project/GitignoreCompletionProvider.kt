package su.kidoz.jetaprog.app.project

import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.completion.CompletionSource
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import java.nio.file.Path

internal fun LanguageRegistry.registerGitignoreCompletion(
    projectPath: String,
    fileSystem: FileSystem,
) {
    registerCompletionProvider(
        languageId = LanguageId.GITIGNORE.value,
        provider = GitignoreCompletionProvider(projectPath, fileSystem),
        triggerCharacters = setOf('/'),
    )
}

internal data class GitignorePath(
    val directory: String,
    val prefix: String,
)

/** Only complete literal paths. Keep negation, anchoring and parent directories outside the edit. */
internal fun gitignorePathAt(
    content: String,
    offset: Int,
): GitignorePath? {
    val line = content.substring(content.lastIndexOf('\n', offset - 1) + 1, offset)
    if (line.startsWith('#')) return null
    val path = line.removePrefix("!").removePrefix("/")
    if (path.startsWith('/') || path.contains("//")) return null
    // A folder inserted by completion may itself contain escaped pattern characters.
    val literal = StringBuilder()
    var escaped = false
    for (char in path) {
        if (escaped) {
            if (char == '/') return null
            literal.append(char)
            escaped = false
        } else if (char == '\\') {
            escaped = true
        } else {
            if (char in "*?[") return null
            literal.append(char)
        }
    }
    if (escaped) return null
    val directory = literal.toString().substringBeforeLast('/', "")
    if (directory.split('/').any { it == "." || it == ".." || it.equals(".git", ignoreCase = true) }) return null
    return GitignorePath(directory, path.substringAfterLast('/'))
}

/** List one directory on disk so untracked and hidden files are available without indexing the project. */
private class GitignoreCompletionProvider(
    private val projectPath: String,
    private val fileSystem: FileSystem,
) : CompletionProvider {
    override suspend fun provideCompletionItems(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
    ): CompletionList? {
        if (!document.uri.value.startsWith("file:")) return null
        val path = gitignorePathAt(document.getText(), document.offsetAt(position)) ?: return null
        val base = Path.of(document.uri.value.filePath()).parent ?: return null
        val root = fileSystem.canonicalize(projectPath).getOrNull() ?: return null
        val parent = Path.of(fileSystem.canonicalize(base.toString()).getOrNull() ?: return null)
        if (!parent.startsWith(Path.of(root))) return null
        val directory = parent.resolve(path.directory).normalize()
        if (!directory.startsWith(parent)) return null
        // Do not follow a typed symlink into another directory or outside the project.
        val real = fileSystem.canonicalize(directory.toString()).getOrNull() ?: return null
        if (Path.of(real) != directory) return null
        val entries = fileSystem.listDirectory(real).getOrNull() ?: return null
        val items =
            entries.mapNotNull { entry ->
                val name = entry.name
                if (name.equals(".git", ignoreCase = true) || '\n' in name || '\r' in name) return@mapNotNull null
                val folder = entry.isDirectory && !entry.isSymbolicLink
                val suffix = if (folder) "/" else ""
                val insertion = escapeName(name) + suffix
                CompletionItem(
                    label = name + suffix,
                    kind = if (folder) CompletionItemKind.Folder else CompletionItemKind.File,
                    insertText = insertion,
                    filterText = insertion,
                    source = CompletionSource.FilePaths,
                )
            }
        return CompletionList(items)
    }

    private fun escapeName(name: String): String =
        buildString {
            name.forEachIndexed { index, char ->
                if (char in "*?[\\" || (index == 0 && char in "#!") || (index == name.lastIndex && char == ' ')) {
                    append('\\')
                }
                append(char)
            }
        }
}
