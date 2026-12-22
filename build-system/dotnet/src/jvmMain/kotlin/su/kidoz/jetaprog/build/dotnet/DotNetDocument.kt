package su.kidoz.jetaprog.build.dotnet

import java.io.File
import java.io.IOException
import java.nio.file.InvalidPathException

/** Offsets are UTF-16 indices in the original editor buffer. End is exclusive. */
public data class DotNetIssue(
    val start: Int,
    val end: Int,
    val message: String,
    val warning: Boolean = false,
    val replacement: String? = null,
    val closingStart: Int? = null,
)

public data class DotNetLink(
    val start: Int,
    val end: Int,
    val file: String,
)

/** Static analysis never evaluates a condition, follows an SDK import or launches a tool. */
public class DotNetDocument private constructor(
    internal val file: File,
    internal val text: String,
    internal val workspace: DotNetWorkspace,
    private val root: File?,
) {
    private val canonicalRoot by lazy { root?.canonicalFile?.toPath() }
    private val findings = mutableListOf<DotNetIssue>()
    private val references = mutableListOf<DotNetLink>()
    public val issues: List<DotNetIssue> get() = findings
    public val links: List<DotNetLink> get() = references

    internal fun report(
        start: Int,
        length: Int,
        message: String,
        warning: Boolean = false,
        replacement: String? = null,
    ) {
        if (findings.size >= 200) return
        val from = start.coerceIn(0, text.length)
        findings.add(DotNetIssue(from, (from + length).coerceIn(from, text.length), message, warning, replacement))
    }

    /** A rename must update both ends of a paired XML element. */
    internal fun closeElement(
        opening: Int,
        closing: Int,
    ) {
        val index = findings.indexOfLast { it.start == opening && it.replacement != null }
        if (index >= 0) findings[index] = findings[index].copy(closingStart = closing)
    }

    /** Restrict background filesystem access to regular files inside the workspace. */
    internal fun reference(
        value: String,
        start: Int,
        length: Int = value.length,
        base: File? = file.parentFile,
        check: Boolean = true,
    ): File? {
        if (root == null || base == null || value.isBlank() || value.startsWith("\\\\") ||
            value.startsWith("//") || value.contains("://") || value.contains('\u0000')
        ) {
            return null
        }
        return try {
            val path = base.resolve(value.replace('\\', '/')).normalize()
            if (!path.toPath().startsWith(root.toPath()) ||
                !path.canonicalFile.toPath().startsWith(canonicalRoot ?: return null)
            ) {
                return null
            }
            if (path.isFile) {
                references.add(DotNetLink(start, start + length, path.path))
                path
            } else {
                if (check && !path.isDirectory) report(start, length, "File not found: $value", warning = true)
                null
            }
        } catch (_: IOException) {
            null
        } catch (_: InvalidPathException) {
            null
        }
    }

    public companion object {
        public fun analyze(
            path: String,
            text: String,
            root: String? = null,
            workspace: DotNetWorkspace = DotNetWorkspace(),
        ): DotNetDocument {
            val document = DotNetDocument(File(path).absoluteFile, text, workspace, root?.let { File(it).absoluteFile })
            when (document.file.extension.lowercase()) {
                "sln" -> document.checkSolution()
                "slnf" -> document.checkFilter()
                "slnx" -> document.checkXml(solution = true)
                "csproj", "props", "targets", "fsproj", "vbproj", "dplproj" -> document.checkXml(solution = false)
            }
            return document
        }
    }
}

internal fun String.literalPath(): Boolean = isNotBlank() && none { it in "*?;%" } && !contains("$(") && !contains("@(")

internal fun String.solutionKey(): String = File(replace('\\', '/')).normalize().invariantSeparatorsPath.lowercase()
