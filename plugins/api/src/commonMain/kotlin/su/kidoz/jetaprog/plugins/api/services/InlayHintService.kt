package su.kidoz.jetaprog.plugins.api.services

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange

/** Inlay hint kind values matching the Language Server Protocol. */
public object InlayHintKind {
    /** Type annotation hint. */
    public const val TYPE: Int = 1

    /** Parameter name hint. */
    public const val PARAMETER: Int = 2
}

/** A single inline annotation anchored at a source position. */
public data class InlayHint(
    val position: TextPosition,
    val label: String,
    val kind: Int? = null,
    val paddingLeft: Boolean? = null,
    val paddingRight: Boolean? = null,
)

/** Computes inline annotations from in-process language logic. */
public fun interface InlayHintProvider {
    /** Return inline hints inside [range] for [document]. */
    public suspend fun provideInlayHints(
        document: TextDocument,
        range: TextRange,
    ): List<InlayHint>
}
