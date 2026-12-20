package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.resources.Resource
import su.kidoz.jetaprog.mcp.server.resources.ResourceContent
import su.kidoz.jetaprog.mcp.server.resources.ResourcesManager

private const val NAME = "jetaprog-java-validation"
internal const val JAVA_SKILL_URI = "skill://jetaprog/$NAME/SKILL.md"
private const val DESCRIPTION = "Validate Java changes at the file's build level and preview compatible fixes."

internal fun ResourcesManager.registerJavaSkill() {
    val markdown =
        """
        ---
        name: $NAME
        description: $DESCRIPTION
        ---

        1. Check project_info with the target path. Verify uncertain language levels against the build.
        2. Read the disk source and preserve its sourceSha256. Stop for unresolved unsaved edits.
        3. Use validate_java with path, the full draft and format=json. Follow nextPage on the same draft.
        4. For available quick fixes, pass page and fixLocations as locations to java_quick_fix_batch.
           Match sourceSha256 before applying edits in order to the draft. Skip no_fix entries.
        5. Revalidate the edited draft. Only write when requested and permitted, using the original disk
           hash as expectedSha256. On conflict, read again and reconcile before retrying.

        Use inspect to discover grouped queries when available. Respect disabled tools and IDE review.
        """.trimIndent()
    val resource = Resource(JAVA_SKILL_URI, NAME, DESCRIPTION, "text/markdown") { ResourceContent.Text(markdown) }
    registerSkill(
        resource,
        buildJsonObject {
            put("uri", resource.uri)
            putJsonObject("frontmatter") {
                put("name", NAME)
                put("description", DESCRIPTION)
            }
            putJsonArray("resources") {
                add(
                    buildJsonObject {
                        put("uri", resource.uri)
                        put("digest", "sha256:" + sourceSha256(markdown))
                        put("size", markdown.encodeToByteArray().size)
                    },
                )
            }
        },
    )
}
