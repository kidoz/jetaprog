package su.kidoz.jetaprog.lsp.protocol

import kotlinx.serialization.Serializable

@Serializable
public data class InactiveRegionsClientCapabilities(
    val inactiveRegions: Boolean,
)

@Serializable
public data class InactiveRegionsParams(
    val textDocument: TextDocumentIdentifier,
    val regions: List<LspRange> = emptyList(),
)

@Serializable
public data class ClangdFileStatusParams(
    val uri: String,
    val state: String = "",
)
