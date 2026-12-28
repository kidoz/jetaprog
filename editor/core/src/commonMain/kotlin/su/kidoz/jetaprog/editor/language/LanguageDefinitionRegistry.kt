package su.kidoz.jetaprog.editor.language

import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.editor.document.LanguageId

/**
 * Registry holding the [LanguageDefinition] for every known language.
 *
 * This is the single source of truth for language identity: file-type detection, lexer
 * selection, and alias lookup all resolve here. Built-in definitions are registered at
 * class-load time; plugins extend or add definitions through the language service.
 *
 * Registering a definition for an already-known language merges it with the existing one
 * (union of extensions, filenames, and aliases). Detection is first-registration-wins per
 * extension or filename, so built-in associations stay stable when plugins add overlapping
 * definitions.
 */
public object LanguageDefinitionRegistry {
    private val definitions = LinkedHashMap<String, LanguageDefinition>()
    private var filenameIndex: Map<String, LanguageId> = emptyMap()
    private var extensionIndex: Map<String, LanguageId> = emptyMap()
    private var extensionSuffixes: List<String> = emptyList()

    private class Registration(
        val definition: LanguageDefinition,
    )

    private val registrations = mutableListOf<Registration>()

    init {
        rebuild()
    }

    /** Merge a contribution until its owner is disposed, independent of window close order. */
    @Synchronized
    public fun register(definition: LanguageDefinition): Disposable {
        val registration = Registration(definition)
        registrations.add(registration)
        merge(definition)
        rebuildIndexes()
        return Disposable { unregister(registration) }
    }

    @Synchronized
    private fun unregister(registration: Registration) {
        if (registrations.remove(registration)) rebuild()
    }

    private fun rebuild() {
        definitions.clear()
        BuiltinLanguageDefinitions.all.forEach { merge(it) }
        registrations.forEach { merge(it.definition) }
        rebuildIndexes()
    }

    /**
     * Returns the definition for a language, or null if the language is unknown.
     */
    @Synchronized
    public fun find(id: LanguageId): LanguageDefinition? = definitions[id.value]

    /**
     * Returns all registered definitions in registration order.
     */
    @Synchronized
    public fun all(): List<LanguageDefinition> = definitions.values.toList()

    /**
     * Detects the language of a file from its name.
     *
     * Exact filename matches (e.g. `meson.build`) take precedence over extension matches.
     * Returns null when no definition claims the file.
     */
    @Synchronized
    public fun detect(fileName: String): LanguageId? {
        val lower = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase()
        filenameIndex[lower]?.let { return it }
        val extension = extensionSuffixes.firstOrNull { lower.endsWith(".$it") } ?: return null
        return extensionIndex[extension]
    }

    /** Resolve ambiguous .pl files from the source while preserving explicit filename associations. */
    public fun detect(
        fileName: String,
        content: String,
    ): LanguageId? {
        val language = detect(fileName)
        return if (language == LanguageId.DOTPROLOG && fileName.endsWith(".pl", ignoreCase = true)) {
            detectPlLanguage(content)
        } else {
            language
        }
    }

    /**
     * Detects a language from a bare file extension (with or without a leading dot).
     */
    @Synchronized
    public fun detectByExtension(extension: String): LanguageId? = extensionIndex[normalizeExtension(extension)]

    /**
     * Returns the lexer identifier for a language, or null when it has no lexer.
     */
    @Synchronized
    public fun lexerIdFor(id: LanguageId): String? = definitions[id.value]?.lexerId

    private fun merge(definition: LanguageDefinition) {
        val key = definition.id.value
        val normalized = definition.normalized()
        val existing = definitions[key]
        definitions[key] =
            if (existing == null) {
                normalized
            } else {
                existing.copy(
                    extensions = (existing.extensions + normalized.extensions).distinct(),
                    filenames = (existing.filenames + normalized.filenames).distinct(),
                    aliases = (existing.aliases + normalized.aliases).distinct(),
                    firstLine = existing.firstLine ?: normalized.firstLine,
                    lexerId = existing.lexerId ?: normalized.lexerId,
                )
            }
    }

    private fun rebuildIndexes() {
        val filenames = mutableMapOf<String, LanguageId>()
        val extensions = mutableMapOf<String, LanguageId>()
        for (definition in definitions.values) {
            for (filename in definition.filenames) {
                if (filename !in filenames) filenames[filename] = definition.id
            }
            for (extension in definition.extensions) {
                if (extension !in extensions) extensions[extension] = definition.id
            }
        }
        filenameIndex = filenames
        extensionIndex = extensions
        extensionSuffixes = extensions.keys.sortedByDescending { it.length }
    }

    private fun LanguageDefinition.normalized(): LanguageDefinition =
        copy(
            extensions = extensions.map(::normalizeExtension).filter { it.isNotEmpty() },
            filenames = filenames.map { it.lowercase() }.filter { it.isNotEmpty() },
        )

    private fun normalizeExtension(extension: String): String = extension.removePrefix(".").lowercase()
}
