package su.kidoz.jetaprog.plugins.java.spring

import io.github.oshai.kotlinlogging.KotlinLogging
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.JvmModule
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import java.util.concurrent.ConcurrentHashMap

internal data class ConfigScope(
    val path: String,
    val test: Boolean,
    val boot: Boolean,
    val micronaut: Boolean,
)

internal fun JvmModule.configScope(): ConfigScope? {
    val boot =
        dependencies.any {
            it.group == "org.springframework.boot" && (
                it.name == "spring-boot" ||
                    it.name == "spring-boot-autoconfigure" || it.name.startsWith("spring-boot-starter")
            )
        }
    val micronaut =
        dependencies.any {
            it.group == "io.micronaut" &&
                it.name in
                setOf(
                    "micronaut-context",
                    "micronaut-runtime",
                    "micronaut-http-server",
                    "micronaut-http-server-netty",
                )
        }
    return if (boot || micronaut) ConfigScope(directory, test, boot, micronaut) else null
}

private val logger = KotlinLogging.logger {}

/** Spring configuration completion and hover use build metadata independently of Java editing. */
public class SpringPlugin :
    BasePlugin(
        manifest = descriptor(),
    ) {
    override suspend fun onActivate() {
        if (!context.build.hasDependency(SPRING_BOOT_GROUP) && !context.build.hasDependency("io.micronaut")) return
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = PROPERTIES_LANGUAGE,
                    extensions = listOf(".properties"),
                    aliases = listOf("Properties"),
                ),
            ).also { context.subscriptions.add(it) }

        val indexes = ConcurrentHashMap<ConfigScope, SpringConfigMetadataIndex>()

        suspend fun providers(
            document: TextDocument,
        ): Pair<SpringConfigCompletionProvider, SpringConfigHoverProvider>? {
            val module = context.build.jvmModule(document.uri.value.filePath()) ?: return null
            val scope = module.configScope() ?: return null
            val index = indexes.computeIfAbsent(scope) { SpringConfigMetadataIndex(it.boot, it.micronaut) }
            val paths = module.outputs + module.classpath
            return SpringConfigCompletionProvider(index) { paths } to SpringConfigHoverProvider(index) { paths }
        }
        val completionProvider =
            CompletionProvider { document, position, request ->
                providers(document)?.first?.provideCompletionItems(document, position, request)
            }
        val hoverProvider =
            HoverProvider { document, position ->
                providers(document)?.second?.provideHover(document, position)
            }

        val selectors =
            listOf(
                DocumentSelector(
                    languages = listOf(LanguageId.YAML),
                    pattern = "**/application*.{yml,yaml}",
                ),
                DocumentSelector(
                    languages = listOf(PROPERTIES_LANGUAGE),
                    pattern = "**/application*.properties",
                ),
            )
        for (selector in selectors) {
            context.languages
                .registerCompletionProvider(selector, completionProvider)
                .also { context.subscriptions.add(it) }
            context.languages
                .registerHoverProvider(selector, hoverProvider)
                .also { context.subscriptions.add(it) }
        }
    }

    override suspend fun onDeactivate() {
        logger.info { "Deactivating framework configuration support" }
    }

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Spring Boot and Micronaut Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Module-specific Spring Boot and Micronaut configuration completion and hover",
                activationEvents =
                    listOf(
                        "workspaceContains:build.gradle",
                        "workspaceContains:build.gradle.kts",
                        "workspaceContains:pom.xml",
                    ),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.spring"

        private const val SPRING_BOOT_GROUP = "org.springframework.boot"
        private val PROPERTIES_LANGUAGE = LanguageId("properties")
    }
}
