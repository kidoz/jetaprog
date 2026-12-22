package su.kidoz.jetaprog.plugins.dotnet

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit

/** Lightweight in-process C# and Razor assists that complement Roslyn LSP without requiring it. */
internal object CSharpCodeAssist {
    private val usingRegex = Regex("""(?m)^[ \t]*(?:global\s+)?using\s+(?:static\s+)?([A-Za-z0-9_.]+)\s*;""")
    private val declarationRegex =
        Regex(
            """(?m)^[ \t]*(?:namespace|public|internal|file|abstract|sealed|partial|static|class|record|interface|struct)\b""",
        )

    /** Offer `using X;` insertion when the identifier at caret is a known framework type not yet imported. */
    fun addUsingAction(
        document: TextDocument,
        position: TextPosition,
    ): List<CodeAction> {
        val text = document.getText()
        val offset = document.offsetAt(position).coerceIn(0, text.length)
        var start = offset
        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_')) start--
        var end = offset
        while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
        val word = text.substring(start, end).trimStart('@')
        if (word.isBlank() || !word.first().isLetter()) return emptyList()

        val namespace = KNOWN_TYPE_NAMESPACES[word] ?: return emptyList()
        val imported = usingRegex.findAll(text).mapTo(mutableSetOf()) { it.groupValues[1] }
        if (namespace in imported) return emptyList()
        // Skip identifiers declared as types in this file.
        if (Regex("""\b(?:class|struct|interface|record|enum)\s+$word\b""").containsMatchIn(text)) return emptyList()

        val lastUsing = usingRegex.findAll(text).lastOrNull()
        val (editOffset, insertion) =
            if (lastUsing != null) {
                val after = lastUsing.range.last + 1
                after to "\nusing $namespace;"
            } else {
                val decl = declarationRegex.find(text)
                if (decl != null) {
                    val lineStart = text.lastIndexOf('\n', decl.range.first).let { if (it < 0) 0 else it + 1 }
                    lineStart to "using $namespace;\n\n"
                } else {
                    0 to "using $namespace;\n\n"
                }
            }
        val pos = document.positionAt(editOffset)
        val edit = TextEdit(TextRange(pos, pos), insertion)
        return listOf(
            CodeAction(
                title = "Add using $namespace",
                kind = CodeActionKind.QuickFix,
                edit = WorkspaceEdit(mapOf(document.uri.value to listOf(edit))),
            ),
        )
    }

    /** Offer Razor directives after `@` and HTML/component tags after `<`. */
    fun razorCompletion(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position).coerceIn(0, text.length)
        val before = text.take(offset)
        val wordStart = offset - before.takeLastWhile { it.isLetterOrDigit() || it == '_' }.length
        val prefix = text.substring(wordStart, offset)
        val range = TextRange(document.positionAt(wordStart), position)
        val preceding = text.getOrNull(wordStart - 1)

        if (preceding == '@') {
            val items =
                RAZOR_DIRECTIVES
                    .map { directive ->
                        CompletionItem(directive, CompletionItemKind.Keyword, detail = "Razor directive", range = range)
                    }.filter { it.label.startsWith(prefix, ignoreCase = true) }
            return if (items.isEmpty()) null else CompletionList(items)
        }

        if (preceding == '<') {
            val items =
                RAZOR_TAGS
                    .map { tag ->
                        CompletionItem(tag, CompletionItemKind.Class, detail = "Tag", range = range)
                    }.filter { it.label.startsWith(prefix, ignoreCase = true) }
            return if (items.isEmpty()) null else CompletionList(items)
        }
        return null
    }

    private val RAZOR_DIRECTIVES =
        listOf(
            "page",
            "model",
            "inject",
            "using",
            "inherits",
            "implements",
            "namespace",
            "layout",
            "rendermode",
            "code",
            "typeparam",
            "attribute",
            "section",
            "functions",
        )

    private val RAZOR_TAGS =
        listOf(
            "div",
            "span",
            "p",
            "button",
            "input",
            "form",
            "label",
            "select",
            "option",
            "textarea",
            "table",
            "thead",
            "tbody",
            "tr",
            "td",
            "th",
            "ul",
            "ol",
            "li",
            "a",
            "img",
            "h1",
            "h2",
            "h3",
            "h4",
            "section",
            "main",
            "header",
            "footer",
            "nav",
            "Router",
            "RouteView",
            "AuthorizeView",
            "CascadingValue",
            "PageTitle",
            "HeadContent",
        )

    private val KNOWN_TYPE_NAMESPACES =
        mapOf(
            "List" to "System.Collections.Generic",
            "Dictionary" to "System.Collections.Generic",
            "HashSet" to "System.Collections.Generic",
            "IEnumerable" to "System.Collections.Generic",
            "ICollection" to "System.Collections.Generic",
            "IList" to "System.Collections.Generic",
            "KeyValuePair" to "System.Collections.Generic",
            "Queue" to "System.Collections.Generic",
            "Stack" to "System.Collections.Generic",
            "Task" to "System.Threading.Tasks",
            "ValueTask" to "System.Threading.Tasks",
            "CancellationToken" to "System.Threading",
            "CancellationTokenSource" to "System.Threading",
            "Thread" to "System.Threading",
            "StringBuilder" to "System.Text",
            "Encoding" to "System.Text",
            "Regex" to "System.Text.RegularExpressions",
            "Guid" to "System",
            "DateTime" to "System",
            "DateOnly" to "System",
            "TimeOnly" to "System",
            "TimeSpan" to "System",
            "Console" to "System",
            "Math" to "System",
            "Random" to "System",
            "Uri" to "System",
            "IDisposable" to "System",
            "Exception" to "System",
            "InvalidOperationException" to "System",
            "ArgumentNullException" to "System",
            "File" to "System.IO",
            "Directory" to "System.IO",
            "Path" to "System.IO",
            "Stream" to "System.IO",
            "MemoryStream" to "System.IO",
            "StreamReader" to "System.IO",
            "StreamWriter" to "System.IO",
            "HttpClient" to "System.Net.Http",
            "HttpResponseMessage" to "System.Net.Http",
            "HttpRequestMessage" to "System.Net.Http",
            "HttpStatusCode" to "System.Net",
            "IPAddress" to "System.Net",
            "XDocument" to "System.Xml.Linq",
            "XElement" to "System.Xml.Linq",
            "XmlReader" to "System.Xml",
            "JsonSerializer" to "System.Text.Json",
            "JsonSerializerOptions" to "System.Text.Json",
            "JsonDocument" to "System.Text.Json",
            "Parallel" to "System.Threading.Tasks",
            "ConcurrentDictionary" to "System.Collections.Concurrent",
            "Lazy" to "System",
            "Assembly" to "System.Reflection",
            "DbContext" to "Microsoft.EntityFrameworkCore",
            "DbSet" to "Microsoft.EntityFrameworkCore",
            "Migration" to "Microsoft.EntityFrameworkCore.Migrations",
            "ILogger" to "Microsoft.Extensions.Logging",
            "ILoggerFactory" to "Microsoft.Extensions.Logging",
            "IConfiguration" to "Microsoft.Extensions.Configuration",
            "IServiceProvider" to "System",
            "IServiceScopeFactory" to "Microsoft.Extensions.DependencyInjection",
            "ServiceCollection" to "Microsoft.Extensions.DependencyInjection",
            "IServiceCollection" to "Microsoft.Extensions.DependencyInjection",
            "Host" to "Microsoft.Extensions.Hosting",
            "IHost" to "Microsoft.Extensions.Hosting",
            "IHostBuilder" to "Microsoft.Extensions.Hosting",
            "HostBuilder" to "Microsoft.Extensions.Hosting",
            "IOptions" to "Microsoft.Extensions.Options",
            "Options" to "Microsoft.Extensions.Options",
            "IHttpClientFactory" to "System.Net.Http",
            "HttpContext" to "Microsoft.AspNetCore.Http",
            "HttpRequest" to "Microsoft.AspNetCore.Http",
            "HttpResponse" to "Microsoft.AspNetCore.Http",
            "IResult" to "Microsoft.AspNetCore.Http",
            "Results" to "Microsoft.AspNetCore.Http",
            "TypedResults" to "Microsoft.AspNetCore.Http",
            "WebApplication" to "Microsoft.AspNetCore.Builder",
            "WebApplicationBuilder" to "Microsoft.AspNetCore.Builder",
            "ControllerBase" to "Microsoft.AspNetCore.Mvc",
            "Controller" to "Microsoft.AspNetCore.Mvc",
            "ApiController" to "Microsoft.AspNetCore.Mvc",
            "Route" to "Microsoft.AspNetCore.Mvc",
            "HttpGet" to "Microsoft.AspNetCore.Mvc",
            "HttpPost" to "Microsoft.AspNetCore.Mvc",
            "HttpPut" to "Microsoft.AspNetCore.Mvc",
            "HttpDelete" to "Microsoft.AspNetCore.Mvc",
            "HttpPatch" to "Microsoft.AspNetCore.Mvc",
            "FromBody" to "Microsoft.AspNetCore.Mvc",
            "FromQuery" to "Microsoft.AspNetCore.Mvc",
            "FromRoute" to "Microsoft.AspNetCore.Mvc",
            "FromServices" to "Microsoft.AspNetCore.Mvc",
            "ActionResult" to "Microsoft.AspNetCore.Mvc",
            "IActionResult" to "Microsoft.AspNetCore.Mvc",
            "Authorize" to "Microsoft.AspNetCore.Authorization",
            "AllowAnonymous" to "Microsoft.AspNetCore.Authorization",
            "IAuthorizationService" to "Microsoft.AspNetCore.Authorization",
            "ClaimsPrincipal" to "System.Security.Claims",
            "ClaimsClaim" to "System.Security.Claims",
            "Claim" to "System.Security.Claims",
            "ClaimsIdentity" to "System.Security.Claims",
            "ComponentBase" to "Microsoft.AspNetCore.Components",
            "Parameter" to "Microsoft.AspNetCore.Components",
            "CascadingParameter" to "Microsoft.AspNetCore.Components",
            "Inject" to "Microsoft.AspNetCore.Components",
            "RouteAttribute" to "Microsoft.AspNetCore.Components",
            "NavigationManager" to "Microsoft.AspNetCore.Components",
            "IComponent" to "Microsoft.AspNetCore.Components",
            "RenderFragment" to "Microsoft.AspNetCore.Components.Rendering",
            "Fact" to "Xunit",
            "Theory" to "Xunit",
            "InlineData" to "Xunit",
            "Test" to "NUnit.Framework",
            "TestFixture" to "NUnit.Framework",
            "Assert" to "Xunit",
            "TestMethod" to "Microsoft.VisualStudio.TestTools.UnitTesting",
            "TestClass" to "Microsoft.VisualStudio.TestTools.UnitTesting",
        )
}
