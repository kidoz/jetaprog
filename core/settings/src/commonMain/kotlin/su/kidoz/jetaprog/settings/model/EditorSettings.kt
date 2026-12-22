package su.kidoz.jetaprog.settings.model

import kotlinx.serialization.Serializable

/**
 * Settings for editor behavior and display.
 */
@Serializable
public data class EditorSettings(
    /**
     * Number of spaces per tab.
     */
    val tabSize: Int = DEFAULT_TAB_SIZE,
    /**
     * Use tabs instead of spaces for indentation.
     */
    val useTabs: Boolean = false,
    /**
     * Show line numbers in the gutter.
     */
    val showLineNumbers: Boolean = true,
    /**
     * Wrap long lines at the viewport edge.
     */
    val wordWrap: Boolean = false,
    /** Collapse static import and include blocks when opening a document. */
    val collapseImportsByDefault: Boolean = true,
    /**
     * Show whitespace characters (spaces, tabs).
     */
    val showWhitespace: Boolean = false,
    /**
     * Highlight the current line.
     */
    val highlightCurrentLine: Boolean = true,
    /**
     * Enable automatic bracket matching.
     */
    val bracketMatching: Boolean = true,
    /**
     * Automatically close brackets and quotes.
     */
    val autoCloseBrackets: Boolean = true,
    /**
     * Allow automatic saves, including before running, debugging and building.
     */
    val autoSave: Boolean = true,
    /**
     * Delay in milliseconds before auto-save triggers.
     */
    val autoSaveDelayMs: Long = DEFAULT_AUTO_SAVE_DELAY_MS,
    /**
     * Remove trailing whitespace on save.
     */
    val trimTrailingWhitespace: Boolean = true,
    /**
     * Ensure file ends with a newline on save.
     */
    val insertFinalNewline: Boolean = true,
    /**
     * Maximum line length indicator column (0 = disabled).
     */
    val maxLineLength: Int = DEFAULT_MAX_LINE_LENGTH,
    /** Save each file after its own delay. */
    val autoSaveAfterEdit: Boolean = true,
    /** Save all modified files when switching apps or entering the terminal. */
    val saveOnFocusLoss: Boolean = true,
    /** Save all modified files after inactivity across IDE windows. */
    val autoSaveOnIdle: Boolean = false,
    /** Seconds of inactivity before saving (1–300). */
    val autoSaveIdleSeconds: Int = 15,
) {
    /** Whether edits schedule an independent timer for each document. */
    public val delayedSaveEnabled: Boolean get() = autoSave && autoSaveAfterEdit

    public companion object {
        public const val DEFAULT_TAB_SIZE: Int = 4
        public const val DEFAULT_AUTO_SAVE_DELAY_MS: Long = 1000L
        public const val DEFAULT_MAX_LINE_LENGTH: Int = 120

        public val DEFAULT: EditorSettings = EditorSettings()
    }
}
