package su.kidoz.jetaprog.editor.document

import kotlinx.serialization.Serializable

/** A read-only document owned by a language server or a decompiler. */
@Serializable
public data class LibraryDocument(
    /** Unique across builds and restarts, even if the configured server name is reused. */
    val owner: String,
    /** Original server identifier, including the query required for follow-up lookups. */
    val uri: String,
    val languageId: String = "java",
) {
    /** Editor identity, separate from both the server URI and all filesystem paths. */
    public val tabUri: DocumentUri get() = DocumentUri("library:$owner:$uri")

    /** Human-readable path inside the library. Never used for filesystem operations. */
    public val displayPath: String
        get() =
            if (languageId == "csharp") {
                uri.substringAfterLast('/')
            } else {
                uri.substringBefore('?').removePrefix("jdt://contents/")
            }
}
