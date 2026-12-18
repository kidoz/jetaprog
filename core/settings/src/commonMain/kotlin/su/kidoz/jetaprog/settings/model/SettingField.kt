package su.kidoz.jetaprog.settings.model

/** Scalar settings edited independently in the Appearance and Editor panels. */
public enum class SettingField(
    public val path: String,
    public val read: (AllSettings) -> Any,
    private val transfer: AllSettings.(AllSettings) -> AllSettings,
) {
    THEME(
        "appearance.theme",
        { it.appearance.theme },
        { copy(appearance = appearance.copy(theme = it.appearance.theme)) },
    ),
    FONT_FAMILY("appearance.fontFamily", {
        it.appearance.fontFamily
    }, { copy(appearance = appearance.copy(fontFamily = it.appearance.fontFamily)) }),
    FONT_LIGATURES("appearance.fontLigatures", {
        it.appearance.fontLigatures
    }, { copy(appearance = appearance.copy(fontLigatures = it.appearance.fontLigatures)) }),
    FONT_SIZE("appearance.fontSize", {
        it.appearance.fontSize
    }, { copy(appearance = appearance.copy(fontSize = it.appearance.fontSize)) }),
    LINE_HEIGHT("appearance.lineHeight", {
        it.appearance.lineHeight
    }, { copy(appearance = appearance.copy(lineHeight = it.appearance.lineHeight)) }),
    UI_SCALE("appearance.uiScale", {
        it.appearance.uiScale
    }, { copy(appearance = appearance.copy(uiScale = it.appearance.uiScale)) }),
    SHOW_TOOLBAR_LABELS("appearance.showToolbarLabels", {
        it.appearance.showToolbarLabels
    }, { copy(appearance = appearance.copy(showToolbarLabels = it.appearance.showToolbarLabels)) }),
    COMPACT_MODE("appearance.compactMode", {
        it.appearance.compactMode
    }, { copy(appearance = appearance.copy(compactMode = it.appearance.compactMode)) }),
    TAB_SIZE("editor.tabSize", { it.editor.tabSize }, { copy(editor = editor.copy(tabSize = it.editor.tabSize)) }),
    USE_TABS("editor.useTabs", { it.editor.useTabs }, { copy(editor = editor.copy(useTabs = it.editor.useTabs)) }),
    SHOW_LINE_NUMBERS("editor.showLineNumbers", {
        it.editor.showLineNumbers
    }, { copy(editor = editor.copy(showLineNumbers = it.editor.showLineNumbers)) }),
    WORD_WRAP("editor.wordWrap", { it.editor.wordWrap }, { copy(editor = editor.copy(wordWrap = it.editor.wordWrap)) }),
    COLLAPSE_IMPORTS_BY_DEFAULT("editor.collapseImportsByDefault", {
        it.editor.collapseImportsByDefault
    }, { copy(editor = editor.copy(collapseImportsByDefault = it.editor.collapseImportsByDefault)) }),
    SHOW_WHITESPACE("editor.showWhitespace", {
        it.editor.showWhitespace
    }, { copy(editor = editor.copy(showWhitespace = it.editor.showWhitespace)) }),
    HIGHLIGHT_CURRENT_LINE("editor.highlightCurrentLine", {
        it.editor.highlightCurrentLine
    }, { copy(editor = editor.copy(highlightCurrentLine = it.editor.highlightCurrentLine)) }),
    BRACKET_MATCHING("editor.bracketMatching", {
        it.editor.bracketMatching
    }, { copy(editor = editor.copy(bracketMatching = it.editor.bracketMatching)) }),
    AUTO_CLOSE_BRACKETS("editor.autoCloseBrackets", {
        it.editor.autoCloseBrackets
    }, { copy(editor = editor.copy(autoCloseBrackets = it.editor.autoCloseBrackets)) }),
    AUTO_SAVE("editor.autoSave", { it.editor.autoSave }, { copy(editor = editor.copy(autoSave = it.editor.autoSave)) }),
    AUTO_SAVE_DELAY_MS("editor.autoSaveDelayMs", {
        it.editor.autoSaveDelayMs
    }, { copy(editor = editor.copy(autoSaveDelayMs = it.editor.autoSaveDelayMs)) }),
    TRIM_TRAILING_WHITESPACE("editor.trimTrailingWhitespace", {
        it.editor.trimTrailingWhitespace
    }, { copy(editor = editor.copy(trimTrailingWhitespace = it.editor.trimTrailingWhitespace)) }),
    INSERT_FINAL_NEWLINE("editor.insertFinalNewline", {
        it.editor.insertFinalNewline
    }, { copy(editor = editor.copy(insertFinalNewline = it.editor.insertFinalNewline)) }),
    MAX_LINE_LENGTH("editor.maxLineLength", {
        it.editor.maxLineLength
    }, { copy(editor = editor.copy(maxLineLength = it.editor.maxLineLength)) }),
    ;

    public fun overrides(settings: AllSettings): Boolean =
        path in settings.explicitDefaults || read(settings) != read(AllSettings.DEFAULT)

    public fun inherit(settings: AllSettings): AllSettings =
        settings.transfer(AllSettings.DEFAULT).copy(explicitDefaults = settings.explicitDefaults - path)

    public fun pin(settings: AllSettings): AllSettings =
        settings.copy(
            explicitDefaults =
                if (read(settings) == read(AllSettings.DEFAULT)) {
                    settings.explicitDefaults + path
                } else {
                    settings.explicitDefaults - path
                },
        )

    /** Only fill missing form values. Never persist this projection into the edited layer. */
    public companion object {
        public fun resolve(
            layer: AllSettings,
            parent: AllSettings,
        ): AllSettings =
            entries.fold(layer) { result, field ->
                if (field.overrides(layer)) result else field.transfer(result, parent)
            }
    }
}
