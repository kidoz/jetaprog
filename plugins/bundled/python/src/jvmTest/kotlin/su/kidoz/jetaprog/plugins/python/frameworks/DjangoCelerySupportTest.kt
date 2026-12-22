package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class DjangoDoc(
    private val content: String,
    private val name: String = "urls.py",
    private val lang: LanguageId = LanguageId.PYTHON,
) : TextDocument {
    override val uri: DocumentUri = DocumentUri.fromPath("/proj/$name")
    override val fileName: String = name
    override val languageId: LanguageId = lang
    override val version: Int = 1
    override val isDirty: Boolean = false
    override val isUntitled: Boolean = false
    override val lineCount: Int = content.lines().size

    override fun getText(): String = content

    override fun getText(range: TextRange): String = content

    override fun getLine(lineNumber: Int): String = content.lines().getOrElse(lineNumber) { "" }

    override fun offsetAt(position: TextPosition): Int {
        val lines = content.split('\n')
        var off = 0
        for (i in 0 until position.line.coerceAtMost(lines.size)) off += lines[i].length + 1
        return (off + position.column).coerceIn(0, content.length)
    }

    override fun positionAt(offset: Int): TextPosition {
        val safe = offset.coerceIn(0, content.length)
        val before = content.take(safe)
        return TextPosition(before.count { it == '\n' }, safe - before.lastIndexOf('\n') - 1)
    }

    override suspend fun save(): Boolean = true
}

class DjangoSupportTest {
    private val urlsCode =
        """
        from django.urls import path
        from . import views

        urlpatterns = [
            path("users/<int:pk>/", views.user_detail, name="user-detail"),
            path("items/", views.items_list, name="items-list"),
        ]
        """.trimIndent()

    @Test
    fun extractsDjangoRoutesAndCompletesAndDefinesReverse() {
        val routes = DjangoSupport.routes(urlsCode, "/proj/myapp/urls.py")
        assertEquals(2, routes.size)
        assertEquals("user-detail", routes[0].name)
        assertEquals(4, routes[0].line)

        val code = "from django.urls import reverse\nurl = reverse(\"user-\")"
        val doc = DjangoDoc(code, "views.py")
        val line = 1
        val col = code.lines()[1].indexOf("user-") + "user-".length
        val completion = DjangoSupport.completeReverseUrls(doc, TextPosition(line, col), routes)
        assertNotNull(completion)
        assertEquals(listOf("user-detail"), completion.items.map { it.label })

        val fullCode = "from django.urls import reverse\nurl = reverse(\"user-detail\")"
        val fullDoc = DjangoDoc(fullCode, "views.py")
        val fullCol = fullCode.lines()[1].indexOf("user-detail") + 4
        val def = DjangoSupport.reverseDefinition(fullDoc, TextPosition(line, fullCol), routes)
        assertEquals(1, def.size)
        assertTrue(def[0].uri.endsWith("urls.py"))
        assertEquals(4, def[0].range.start.line)
    }

    @Test
    fun completesOrmKwargsWithLookupsAndRelationHandling() {
        val code =
            """
            from django.db import models

            class Product(models.Model):
                title = models.CharField(max_length=100)
                price = models.DecimalField(max_digits=5, decimal_places=2)
                owner = models.ForeignKey("User", on_delete=models.CASCADE)

            Product.objects.filter(tit)
            """.trimIndent()
        val fields = DjangoSupport.modelFields(code)
        assertEquals(3, fields.size, fields.map { it.fieldName }.toString())
        assertTrue(fields.first { it.fieldName == "owner" }.isRelation)

        val doc = DjangoDoc(code, "models.py")
        val lastLineIdx = code.lines().indexOfLast { it.contains("filter(") }
        val col = code.lines()[lastLineIdx].indexOf("tit") + 3
        val completion = DjangoSupport.completeOrmKwargs(doc, TextPosition(lastLineIdx, col))
        assertNotNull(completion)
        val labels = completion.items.map { it.label }
        assertTrue("title" in labels)
        assertTrue("title__icontains" in labels, "CharField lookup __icontains expected: $labels")

        val segmentEq = "Product.objects.filter(title="
        val docEq = DjangoDoc(segmentEq)
        assertNull(DjangoSupport.completeOrmKwargs(docEq, TextPosition(0, segmentEq.length)))
    }

    @Test
    fun completesDjangoTemplateTagsAndFiltersOnlyInHtml() {
        val html = "<div>{% csrf</div>"
        val doc = DjangoDoc(html, "page.html", LanguageId.HTML)
        val completion = DjangoSupport.completeTemplates(doc, TextPosition(0, 10))
        assertNotNull(completion)
        assertEquals(listOf("csrf_token"), completion.items.map { it.label })

        val filterHtml = "{{ user.name|up }}"
        val filterDoc = DjangoDoc(filterHtml, "page.html", LanguageId.HTML)
        val fCol = filterHtml.indexOf("up") + 2
        val filterComp = DjangoSupport.completeTemplates(filterDoc, TextPosition(0, fCol))
        assertNotNull(filterComp)
        assertEquals(listOf("upper"), filterComp.items.map { it.label })

        val pyDoc = DjangoDoc("{% csrf", "views.py", LanguageId.PYTHON)
        assertNull(DjangoSupport.completeTemplates(pyDoc, TextPosition(0, 7)))
    }

    @Test
    fun extractsFlaskRoutesAndCeleryTasks() {
        val code =
            """
            from flask import Flask
            from celery import shared_task, Celery

            app = Flask(__name__)
            celery_app = Celery("tasks")

            @app.route("/hello", methods=["GET", "POST"])
            def hello():
                return "hi"

            app.add_url_rule("/extra", view_func=hello)

            @shared_task
            def send_email():
                pass

            @celery_app.task
            def cleanup():
                pass
            """.trimIndent()
        val routes = FlaskCelerySupport.flaskAndStarletteRoutes(code)
        assertEquals(2, routes.size)
        assertEquals(listOf("GET", "POST"), routes.first { it.path == "/hello" }.methods)
        assertEquals(listOf("hello", "hello"), routes.map { it.handler })

        val tasks = FlaskCelerySupport.tasks(code)
        assertEquals(listOf("send_email", "cleanup"), tasks.map { it.name })
        assertEquals(listOf("celery_app"), FlaskCelerySupport.celeryAppVariables(code))
    }
}

class SqlAlchemySupportTest {
    @Test
    fun completesModelAttributeAfterDotOnModelReceiverOnly() {
        val code =
            """
            from sqlalchemy.orm import Mapped, DeclarativeBase
            from sqlalchemy import Column, Integer

            class User(DeclarativeBase):
                __tablename__ = "users"
                name: Mapped[str]
                age = Column(Integer)

            q = User.na
            """.trimIndent()
        val lineIdx = code.lines().indexOfFirst { it.contains("User.na") }
        val col = code.lines()[lineIdx].length
        val completion = SqlAlchemySupport.completeModelAttributes(DjangoDoc(code), TextPosition(lineIdx, col))
        assertNotNull(completion)
        assertEquals(listOf("name"), completion.items.map { it.label })

        val otherLine = "other.na"
        val otherDoc = DjangoDoc(code + "\n" + otherLine)
        assertNull(
            SqlAlchemySupport.completeModelAttributes(otherDoc, TextPosition(code.lines().size, otherLine.length)),
        )
    }
}
