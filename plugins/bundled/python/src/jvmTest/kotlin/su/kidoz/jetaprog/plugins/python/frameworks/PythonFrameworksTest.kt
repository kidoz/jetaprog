package su.kidoz.jetaprog.plugins.python.frameworks

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.model.LintFix
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeDoc(
    private val content: String,
    override val fileName: String = "main.py",
    override val languageId: LanguageId = LanguageId.PYTHON,
) : TextDocument {
    private val lines = content.lines()
    override val uri: DocumentUri = DocumentUri.fromPath("/workspace/$fileName")
    override val version: Int = 1
    override val isDirty: Boolean = false
    override val isUntitled: Boolean = false
    override val lineCount: Int = lines.size

    override fun getText(): String = content

    override fun getText(range: TextRange): String {
        val s = offsetAt(range.start)
        val e = offsetAt(range.end)
        return content.substring(s.coerceIn(0, content.length), e.coerceIn(s, content.length))
    }

    override fun getLine(lineNumber: Int): String = lines.getOrElse(lineNumber) { "" }

    override fun offsetAt(position: TextPosition): Int {
        var off = 0
        for (i in 0 until position.line.coerceAtMost(lines.size)) off += lines[i].length + 1
        return (off + position.column).coerceIn(0, content.length)
    }

    override fun positionAt(offset: Int): TextPosition {
        val safe = offset.coerceIn(0, content.length)
        val before = content.take(safe)
        val line = before.count { it == '\n' }
        val lastNl = before.lastIndexOf('\n')
        return TextPosition(line, safe - (lastNl + 1))
    }

    override suspend fun save(): Boolean = true
}

private fun applyEdits(
    text: String,
    edits: List<su.kidoz.jetaprog.plugins.api.services.TextEdit>,
): String {
    val doc = FakeDoc(text)
    val sorted = edits.sortedByDescending { doc.offsetAt(it.range.start) }
    var current = text
    for (edit in sorted) {
        val s = doc.offsetAt(edit.range.start)
        val e = doc.offsetAt(edit.range.end)
        current = current.substring(0, s) + edit.newText + current.substring(e)
    }
    return current
}

class PythonFrameworksTest {
    private suspend fun lint(
        rule: su.kidoz.jetaprog.lint.model.LintRule,
        code: String,
    ) = rule.check(DefaultLintContext("file:///workspace/main.py", "python", code, LintConfiguration.DEFAULT))

    @Test
    fun sourceIndexHandlesCommentsStringsDecoratorsAndAsyncFunctions() {
        val code =
            """
            import logging
            # @app.get("/fake")
            s = "fake ) def nope( #"

            @router.get("/items/{item_id}", tags=["items"])
            @router.post("/other")
            async def get_item(item_id: int, q: str = "a,b") -> Response:
                return Response()

            """.trimIndent()
        val index = PythonSourceIndex(code)
        val fn = index.functions.single { it.name == "get_item" }
        assertTrue(fn.isAsync)
        assertEquals("Response", fn.returnType)
        assertEquals(setOf("item_id", "q"), fn.parameterNames)
        assertEquals(listOf("get", "post"), fn.decorators.map { it.shortName })
        assertEquals(
            "/items/{item_id}",
            fn.decorators
                .first()
                .arguments
                .first()
                .stringLiteral
                ?.value,
        )
        val q = fn.parameters.first { it.parameterName == "q" }
        assertEquals("\"a,b\"", q.valueText)
    }

    @Test
    fun structguruPlaceholderRuleAvoidsFalsePositivesAndCatchesMissingArgs() =
        runBlocking {
            val rule = StructguruFormatRule()
            val clean =
                """
                from structguru import logger

                logger.info("User {user_id} logged in", user_id=42, ip="10.0.0.1")
                logger.info("literal {json} braces")
                logger.info("only exc_info {x}", exc_info=True)
                logger.info("secret {token}", user=1)
                logger.info(f"already {name}", name="bob")
                logger.info("{user.name}", user=u)
                """.trimIndent()
            assertEquals(emptyList(), lint(rule, clean))

            val noStructguruImport =
                """
                import logging
                logger = logging.getLogger(__name__)
                logger.info("python %s {raw}", value)
                """.trimIndent()
            assertEquals(emptyList(), lint(rule, noStructguruImport))

            val missingNamed =
                lint(rule, "from structguru import logger\nlogger.info(\"User {user_id} ok\", other=1)\n")
            assertEquals(1, missingNamed.size)
            assertTrue("user_id" in missingNamed.single().message)

            val autoIndex = lint(rule, "from structguru import logger\nlogger.info(\"a {} b {}\", first)\n")
            assertEquals(1, autoIndex.size)
            assertTrue("positional argument 2" in autoIndex.single().message)

            val unclosedBrace = lint(rule, "from structguru import logger\nlogger.info(\"hello {world\", name=1)\n")
            assertEquals(1, unclosedBrace.size)
            assertTrue("unformatted" in unclosedBrace.single().message)

            val mixed = lint(rule, "from structguru import logger\nlogger.info(\"{} {0}\", x)\n")
            assertEquals(1, mixed.size)

            val privatePath = lint(rule, "from structguru import logger\nlogger.info(\"{u._secret}\", u=u)\n")
            assertEquals(1, privatePath.size)

            val oversized = lint(rule, "from structguru import logger\nlogger.info(\"{u:>5000}\", u=u)\n")
            assertEquals(1, oversized.size)

            val spread = lint(rule, "from structguru import logger\nlogger.info(\"{x} {y}\", *args, **kw)\n")
            assertEquals(emptyList(), spread)

            val boundCode =
                "from structguru import logger as lg\nlog = lg.bind(request_id=\"1\")\nlog.info(\"{msg}\")\n"
            assertEquals(emptyList(), lint(rule, boundCode))
            val boundWithArgs =
                lint(
                    rule,
                    "from structguru import logger as lg\nlog = lg.bind(request_id=\"1\")\nlog.info(\"{msg}\", extra=1)\n",
                )
            // bind() context is NOT used for brace interpolation.
            assertEquals(1, boundWithArgs.size)
        }

    @Test
    fun structguruCompletionAndHoverProvideValuesInsideQuotesAndBare() =
        runBlocking {
            val prefix = "from structguru import configure\nconfigure(level=\""
            val suffix = "\")\n"
            val text = prefix + suffix
            val caret = TextPosition(1, "configure(level=\"".length)
            val list = structguruCompletionAt(FakeDoc(text), caret)
            assertNotNull(list)
            val info = list.items.first { it.label == "INFO" }
            assertEquals("INFO", info.insertText)
            assertEquals("configure(level=\"".length, info.range!!.start.column)
            val applied = applyCompletionItem(text, info.range!!, info.insertText)
            assertTrue("level=\"INFO\"" in applied)

            val formatList =
                structguruCompletionAt(
                    FakeDoc("from structguru import configure\nconfigure(format=\"\")"),
                    TextPosition(1, "configure(format=\"".length),
                )
            assertNotNull(formatList)
            assertTrue(formatList.items.map { it.label }.containsAll(listOf("json", "console")))

            val bareText = "from structguru import configure\nconfigure(level=IN)"
            val bareList = structguruCompletionAt(FakeDoc(bareText), TextPosition(1, 17))
            assertNotNull(bareList)
            val bareInfo = bareList.items.first { it.label == "INFO" }
            assertEquals("\"INFO\"", bareInfo.insertText)

            val hover =
                structguruHoverAt(
                    FakeDoc("from structguru import configure\nconfigure(format=\"json\")"),
                    TextPosition(1, 10),
                )
            assertNotNull(hover)
            assertNull(structguruHoverAt(FakeDoc("x = 1\n"), TextPosition(0, 1)))
        }

    private fun applyCompletionItem(
        text: String,
        range: TextRange,
        insert: String,
    ): String {
        val doc = FakeDoc(text)
        val s = doc.offsetAt(range.start)
        val e = doc.offsetAt(range.end)
        return text.substring(0, s) + insert + text.substring(e)
    }

    @Test
    fun fastApiRoutesResolvePrefixesAndMountsAndLintMissingParams() =
        runBlocking {
            val code =
                """
                from fastapi import APIRouter, FastAPI

                app = FastAPI()
                router = APIRouter(prefix="/items")
                app.include_router(router, prefix="/api/v1")

                @router.get("/{item_id}")
                async def get_item(item_id: int):
                    return {"id": item_id}

                @app.get("/orders/{order_id}")
                def get_order(q: str = "all"):
                    return {"q": q}
                """.trimIndent()
            val routes = FastApiSupport.routesInFile(code)
            assertTrue(routes.any { it.method == "GET" && it.path == "/api/v1/items/{item_id}" })
            val orderRoute = routes.first { it.functionName == "get_order" }
            assertEquals("/orders/{order_id}", orderRoute.path)
            assertEquals(listOf("order_id"), orderRoute.missingParams)

            val issues = lint(FastApiRouteParamsRule(), code)
            assertEquals(1, issues.size)
            val fix =
                FastApiRouteParamsRule().fix(
                    DefaultLintContext("file:///workspace/main.py", "python", code, LintConfiguration.DEFAULT),
                    issues.single(),
                )
            assertTrue(fix is LintFix.Insert)
            val pos = fix.position
            val lines = code.lines().toMutableList()
            val line = lines[pos.line]
            lines[pos.line] = line.substring(0, pos.column) + fix.text + line.substring(pos.column)
            val updated = lines.joinToString("\n")
            assertTrue("def get_order(order_id: str, q: str = \"all\")" in updated)
        }

    @Test
    fun routeAndDependsCodeActionsApplyCleanEditsAndReturnEmptyElsewhere() =
        runBlocking {
            val code =
                """
                from fastapi import Depends, FastAPI

                app = FastAPI()

                def get_db() -> Session:
                    yield Session()

                @app.get("/items/{item_id}")
                def read_item(db = Depends(get_db)):
                    return {}
                """.trimIndent()
            val doc = FakeDoc(code)
            val index = PythonSourceIndex(code)
            val depOffset = code.indexOf("Depends(")
            val depActions = FastApiSupport.dependsCodeActions(doc, depOffset, depOffset, index)
            assertEquals(1, depActions.size)
            val depUpdated =
                applyEdits(
                    code,
                    depActions
                        .single()
                        .edit!!
                        .changes.values
                        .single(),
                )
            assertTrue("def read_item(db: Session = Depends(get_db)):" in depUpdated)

            val decOffset = code.indexOf("@app.get")
            val routeActions = FastApiSupport.routeParamCodeActions(doc, decOffset, decOffset, index)
            assertEquals(1, routeActions.size)
            val routeUpdated =
                applyEdits(
                    code,
                    routeActions
                        .single()
                        .edit!!
                        .changes.values
                        .single(),
                )
            assertTrue("def read_item(item_id: str, db = Depends(get_db)):" in routeUpdated)

            val plainOffset = code.indexOf("Session()")
            assertEquals(emptyList(), FastApiSupport.dependsCodeActions(doc, plainOffset, plainOffset, index))
            assertEquals(emptyList(), FastApiSupport.routeParamCodeActions(doc, plainOffset, plainOffset, index))
        }

    @Test
    fun middlewareCompletionHoverAndUnknownKwargRuleWorkForKnownAliasesAndLocalClasses() =
        runBlocking {
            val code =
                """
                from fastapi import FastAPI
                from structguru.integrations.asgi import StructguruMiddleware
                from fastapi.middleware.cors import CORSMiddleware as CORS

                app = FastAPI()
                app.add_middleware(StructguruMiddleware, log_request=False, wrong_param=1)
                app.add_middleware(CORS, allow_origins=["*"], bad_origin=True)

                class AuthMiddleware:
                    def __init__(self, app, token: str, ttl: int = 60):
                        self.app = app

                app.add_middleware(AuthMiddleware, to=1)
                """.trimIndent()
            val issues = lint(MiddlewareKwargsRule(), code)
            assertEquals(3, issues.size)
            assertTrue(listOf("wrong_param", "bad_origin", "to").all { kw -> issues.any { "'$kw'" in it.message } })
            assertTrue(issues.none { "log_request" in it.message || "allow_origins" in it.message })

            val posLine = code.lines().indexOfFirst { "AuthMiddleware, to=" in it }
            val completion =
                FastApiSupport.middlewareCompletion(
                    FakeDoc(code),
                    TextPosition(posLine, code.lines()[posLine].indexOf("to=1")),
                )
            assertNotNull(completion)
            assertEquals(setOf("token", "ttl"), completion.items.map { it.label }.toSet())

            val sgLine = code.lines().indexOfFirst { "StructguruMiddleware," in it }
            val sgCompletion =
                FastApiSupport.middlewareCompletion(
                    FakeDoc(code),
                    TextPosition(sgLine, code.lines()[sgLine].indexOf("log_request")),
                )
            assertNotNull(sgCompletion)
            assertTrue(sgCompletion.items.none { it.label == "log_request" })
            assertTrue(sgCompletion.items.any { it.label == "request_id_header" })

            val hover =
                FastApiSupport.middlewareHover(
                    FakeDoc(code),
                    TextPosition(
                        sgLine,
                        code.lines()[sgLine].indexOf("log_request") + 2,
                    ),
                )
            assertNotNull(hover)
        }

    @Test
    fun pydanticV1ConfigCodeActionRenamesKeysAndAddsConfigDictImport() {
        val code =
            """
            from pydantic import BaseModel

            class User(BaseModel):
                name: str

                class Config:
                    orm_mode = True
                    allow_mutation = False
                    allow_population_by_field_name = True
            """.trimIndent()
        val doc = FakeDoc(code)
        val offset = code.indexOf("orm_mode")
        val action = PydanticSupport.v1ConfigCodeAction(doc, offset, offset, PythonSourceIndex(code))
        assertNotNull(action)
        val updated =
            applyEdits(
                code,
                action.edit!!
                    .changes.values
                    .single(),
            )
        assertTrue("from pydantic import BaseModel, ConfigDict" in updated)
        assertTrue("model_config = ConfigDict(from_attributes=True, frozen=True, populate_by_name=True)" in updated)
        assertTrue("class Config" !in updated)
    }

    @Test
    fun pydanticSettingsEnvAndJsonToModelGeneration() {
        val settingsCode =
            """
            from pydantic_settings import BaseSettings, SettingsConfigDict
            from pydantic import Field

            class Settings(BaseSettings):
                model_config = SettingsConfigDict(env_prefix="APP_")
                debug: bool = False
                database_url: str = Field(validation_alias="DB_URL")
            """.trimIndent()
        val env = PydanticSupport.settingsEnvVars(settingsCode)
        assertTrue(env.any { it.name == "APP_DEBUG" })
        assertTrue(env.any { it.name == "DB_URL" })

        val result =
            PydanticSupport.jsonToModel(
                """{"user-name": "alice", "age": 30, "address": {"city": "Rome"}, "tags": ["a", "b"], "nick": null}""",
                "User",
            )
        assertTrue(result.isSuccess)
        val model = result.getOrThrow()
        assertTrue("class Address(BaseModel):" in model)
        assertTrue("class User(BaseModel):" in model)
        assertTrue("Field" in model && "alias=\"user-name\"" in model)
        assertTrue("tags: list[str]" in model)
        assertTrue("nick: Optional[Any] = None" in model || "nick: Optional[Any]" in model)
    }

    @Test
    fun dotEnvCompletionSuggestsKeysAndStructguruValues() {
        val doc = FakeDoc("STRUCTGURU_LEV", ".env", LanguageId.DOTENV)
        val keys = DotEnvCompletion.completeDotEnv(doc, TextPosition(0, "STRUCTGURU_LEV".length), emptyList())
        assertNotNull(keys)
        assertTrue(keys.items.any { it.label == "STRUCTGURU_LEVEL" })

        val valDoc = FakeDoc("STRUCTGURU_LEVEL=IN", ".env", LanguageId.DOTENV)
        val values = DotEnvCompletion.completeDotEnv(valDoc, TextPosition(0, "STRUCTGURU_LEVEL=IN".length), emptyList())
        assertNotNull(values)
        assertTrue(values.items.any { it.label == "INFO" })
    }
}
