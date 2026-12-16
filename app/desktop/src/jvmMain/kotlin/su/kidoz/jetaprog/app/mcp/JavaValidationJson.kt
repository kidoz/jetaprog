package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.build.java.JavaAgentDiagnostic
import su.kidoz.jetaprog.app.build.java.JavaAgentFinding
import su.kidoz.jetaprog.app.build.java.JavaAgentValidation
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_FINDINGS
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_REVIEW_CHARS
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import java.security.MessageDigest

internal const val JAVA_PAGE_ERROR = "Provide an existing positive integer page. Start at page 1."

internal fun JsonObjectBuilder.javaPageSchema() {
    putJsonObject("page") {
        put("type", "integer")
        put("minimum", 1)
        put("default", 1)
        put("description", "One-based page of $MAX_JAVA_FINDINGS findings. Use nextPage with the same draft.")
    }
}

/** Validation and batch previews must agree on which locations belong to the requested page. */
internal suspend fun JsonObject.javaValidationPage(
    path: String,
    content: String,
    level: LanguageLevel?,
): JavaAgentValidation? {
    val page = if ("page" !in this) 1 else positiveInt("page") ?: return null
    val report = validateAgentJava(path, content, level, page = page)
    return report.takeIf { page == 1 || it.diagnostics.isNotEmpty() || it.uncheckedReason != null }
}

internal fun sourceSha256(content: String): String =
    MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).toHexString()

/** Serialize the same bounded findings used by review, without including the submitted source. */
internal fun JavaAgentValidation.validationJson(
    content: String,
    level: LanguageLevel?,
): JsonObject =
    buildJsonObject {
        val status =
            when {
                uncheckedReason != null -> "unchecked"
                incompatible -> "incompatible"
                else -> "no_findings"
            }
        put("status", status)
        put("summary", summary)
        if (content.length <= MAX_JAVA_REVIEW_CHARS) put("sourceSha256", sourceSha256(content))
        uncheckedReason?.let { put("uncheckedReason", it.name.lowercase()) }
        put("platformApisChecked", uncheckedReason == null && platformApiUncheckedReason == null)
        platformApiUncheckedReason?.let { put("platformApiUncheckedReason", it) }
        if (level != null) {
            putJsonObject("level") {
                put("version", level.version.toIntOrNull())
                put("preview", level.preview)
                put("module", level.module)
                put("sourceSet", level.sourceSet)
                put("estimated", level.estimated)
                put("stale", level.stale)
                level.platformApi?.let {
                    put("apiRelease", it.release)
                    put("apiInferredFromSource", it.inferredFromSource)
                }
            }
        }
        put("totalFindings", totalFindings)
        put("page", page)
        put("pageSize", MAX_JAVA_FINDINGS)
        if (page.toLong() * MAX_JAVA_FINDINGS < totalFindings) put("nextPage", page + 1)
        putJsonArray("diagnostics") {
            for (diagnostic in diagnostics) add(diagnostic.toJson())
        }
        putJsonArray("fixLocations") {
            for (candidate in fixCandidates) {
                add(
                    buildJsonObject {
                        put("line", candidate.line)
                        put("column", candidate.column)
                    },
                )
            }
        }
    }

private fun JavaAgentDiagnostic.toJson(): JsonObject =
    buildJsonObject {
        put("line", line)
        put("column", column)
        put("startOffset", finding.range.startOffset)
        put("endOffset", finding.range.endOffset)
        put("message", finding.message)
        put("canRequestFix", finding.canRequestFix)
        when (val issue = finding) {
            is JavaAgentFinding.Syntax -> {
                put("kind", "syntax")
                put("feature", issue.feature.name)
                put("since", issue.feature.since)
                put("previewAvailable", issue.previewAvailable)
            }

            is JavaAgentFinding.PlatformApi -> {
                put("kind", "platform_api")
                put("symbol", issue.symbol)
            }
        }
    }
