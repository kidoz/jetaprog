package su.kidoz.jetaprog.plugins.java

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.PlatformApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JavaApiInspectionTest {
    private val java8 = LanguageLevel("8", false, "Gradle", ".", "main", platformApi = PlatformApi(8))

    @Test
    fun resolvesImportedQualifiedStaticAndInstanceCallsAgainstTheRequestedRelease() =
        runTest {
            val content =
                """
                import java.util.List;
                import static java.util.Set.of;
                class Demo {
                    Object a = List.of(1);
                    Object b = java.util.Map.of("key", 2);
                    Object c = of(1);
                    boolean d = "text".isBlank();
                    java.util.function.Supplier<List<?>> supplier = List::of;
                }
                """.trimIndent()
            val result = inspectJavaApis(content, java8)
            assertNull(result.uncheckedReason)
            assertEquals(
                listOf(
                    "java.util.List.of",
                    "java.util.Map.of",
                    "java.util.Set.of",
                    "java.lang.String.isBlank",
                    "java.util.List.of",
                ),
                result.issues.map { it.symbol },
            )
            assertEquals(
                listOf("of", "of", "of", "isBlank", "of"),
                result.issues.map {
                    content.substring(it.range.startOffset, it.range.endOffset)
                },
            )
            val java9 = java8.copy(version = "9", platformApi = PlatformApi(9))
            assertEquals("java.lang.String.isBlank", inspectJavaApis(content, java9).issues.single().symbol)
            val java11 = java8.copy(version = "11", platformApi = PlatformApi(11))
            assertTrue(inspectJavaApis(content, java11).issues.isEmpty())
        }

    @Test
    fun detectsTypesAndNewOverloadsButIgnoresMissingDependencies() =
        runTest {
            val content =
                """
                import missing.Library;
                class Demo {
                    Library dependency;
                    Object x = dependency.isBlank();
                    java.net.http.HttpClient client;
                    int a = "abc".indexOf("b", 1);
                    int b = "abc".indexOf("b", 1, 2);
                    Object c = java.util.List.notARealMethod();
                }
                """.trimIndent()
            val result = inspectJavaApis(content, java8)
            assertEquals(
                listOf("java.net.http.HttpClient", "java.lang.String.indexOf"),
                result.issues.map { it.symbol },
            )
        }

    @Test
    fun ignoresShadowedNamesCommentsAndStrings() =
        runTest {
            val content =
                """
                class List {
                    static String of() { return "java.util.List.of()"; }
                    String text = List.of(); // "text".isBlank()
                    Object unknown = missing.of();
                }
                """.trimIndent()
            val result = inspectJavaApis(content, java8)
            assertNull(result.uncheckedReason)
            assertTrue(result.issues.isEmpty())
        }

    @Test
    fun missingStaleAndUnavailableReleasesAreExplicitlyUnchecked() =
        runTest {
            val source = "class C { Object a = java.util.List.of(); }"
            val unchecked =
                listOf(
                    java8.copy(stale = true),
                    java8.copy(platformApi = null),
                    java8.copy(platformApi = PlatformApi(5)),
                )
            for (level in unchecked) {
                val result = inspectJavaApis(source, level)
                assertNotNull(result.uncheckedReason)
                assertTrue(result.issues.isEmpty())
            }
        }

    @Test
    fun lintUsesBuildApisDespiteEditorOverrideAndDistinguishesEstimatedLevels() =
        runTest {
            val build = mockk<BuildModelService>()
            val source = "class C { Object a = java.util.List.of(); }"
            val context = DefaultLintContext("file:///C.java", "java", source, LintConfiguration.DEFAULT)
            val rule =
                JavaLevelLintProvider(build).getRules().single {
                    it.descriptor.id ==
                        LintRuleId.of("java", "platform-api")
                }
            val override = java8.copy(version = "21", preview = true, origin = "Project override")
            every { build.languageLevel(any(), "java") } returns override
            val issue = rule.check(context).single()
            assertEquals("of", context.getText(issue.range))
            assertContains(issue.message, "java.util.List.of")
            assertContains(issue.message, "Java 8")
            assertEquals(LintSeverity.ERROR, issue.severity)
            for (api in listOf(PlatformApi(8, estimated = true), PlatformApi(8, inferredFromSource = true))) {
                every { build.languageLevel(any(), "java") } returns override.copy(platformApi = api)
                assertEquals(LintSeverity.WARNING, rule.check(context).single().severity)
            }
        }
}
