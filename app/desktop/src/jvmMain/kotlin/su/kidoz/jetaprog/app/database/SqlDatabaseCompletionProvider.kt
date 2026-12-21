package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.SqlSchemaCompletion
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/**
 * In-process SQL completion provider backed by [DatabaseViewModel]'s cached schema metadata
 * and dialect keywords/types/functions for PostgreSQL and StarRocks.
 */
public class SqlDatabaseCompletionProvider(
    private val stateProvider: suspend () -> DatabaseState,
) : CompletionProvider {
    override suspend fun provideCompletionItems(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
    ): CompletionList {
        val state = stateProvider()
        val profile = state.profileForDocument(document.uri.value)
        val dialect =
            profile?.dialect
                ?: state.selectedProfile?.dialect?.takeIf {
                    document.languageId == LanguageId.SQL && document.uri.value !in state.documentProfileBindings
                }
                ?: when (document.languageId) {
                    LanguageId.STARROCKS -> DatabaseDialect.STARROCKS
                    else -> DatabaseDialect.POSTGRESQL
                }
        val schemas = profile?.let { state.schemasByProfileId[it.id] }.orEmpty()
        val offset = document.offsetAt(position)
        val items =
            SqlSchemaCompletion.complete(
                sql = document.getText(),
                caretOffset = offset,
                dialect = dialect,
                schemas = schemas,
            )
        return CompletionList(items = items, isIncomplete = false)
    }

    public companion object {
        /** Language IDs serviced by [SqlDatabaseCompletionProvider]. */
        public val SUPPORTED_LANGUAGES: List<String> =
            listOf(
                LanguageId.SQL.value,
                LanguageId.POSTGRESQL.value,
                LanguageId.STARROCKS.value,
            )

        /** Characters that automatically invoke schema-qualified SQL completion. */
        public val TRIGGER_CHARACTERS: Set<Char> = setOf('.')
    }
}
