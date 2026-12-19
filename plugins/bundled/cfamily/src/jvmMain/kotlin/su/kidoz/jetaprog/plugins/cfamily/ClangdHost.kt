package su.kidoz.jetaprog.plugins.cfamily

import su.kidoz.jetaprog.editor.document.LanguageId

/** Session owner of clangd processes shared by independently enabled C and C++ plugins. */
public interface ClangdHost {
    /** Start tracking open files for this language. */
    public suspend fun attach(language: LanguageId)

    /** Stop tracking this language and release its unused processes. */
    public suspend fun detach(language: LanguageId)

    /** Recheck compilation databases after a build or a file change. */
    public fun refresh()

    /** Whether a clangd process is registered for this language in the session. */
    public fun isRunning(language: LanguageId): Boolean
}
