package su.kidoz.jetaprog.build.dotnet

/** An ASP.NET Core HTTP endpoint discovered from minimal APIs or MVC controllers. */
public data class DotNetEndpoint(
    val method: String,
    val route: String,
    val filePath: String,
    val line: Int,
    val source: String,
)

/** Extracts ASP.NET Core endpoints (minimal API `Map*` calls and MVC `[Route]`/`[Http*]` attributes). */
public object AspNetEndpoints {
    /** Parse endpoints from one C# source file. */
    public fun parse(
        text: String,
        filePath: String,
    ): List<DotNetEndpoint> {
        val clean = stripComments(text)
        val lines = clean.lines()
        val lineStarts = mutableListOf(0)
        clean.forEachIndexed { index, ch -> if (ch == '\n') lineStarts += index + 1 }

        fun lineAt(offset: Int): Int {
            val idx = lineStarts.binarySearch(offset)
            return (if (idx >= 0) idx else -idx - 2).coerceAtLeast(0)
        }

        val result = mutableListOf<DotNetEndpoint>()
        val groups = mutableMapOf<String, String>()
        for (match in GROUP_REGEX.findAll(clean)) {
            groups[match.groupValues[1]] = normalizeRoute(match.groupValues[2])
        }

        for (match in MINIMAL_MAP_REGEX.findAll(clean)) {
            val receiver = match.groupValues[1]
            val method = match.groupValues[2].removePrefix("Map").uppercase()
            val route = match.groupValues[3]
            val prefix = groups[receiver].orEmpty()
            val full = joinRoutes(prefix, route)
            result +=
                DotNetEndpoint(
                    method = method,
                    route = full,
                    filePath = filePath,
                    line = lineAt(match.range.first) + 1,
                    source = "Minimal API",
                )
        }

        // MVC controllers: [Route("api/[controller]")] on class + [HttpGet("...")] on methods.
        val classMatches = CONTROLLER_CLASS_REGEX.findAll(clean).toList()
        val httpMatches = HTTP_METHOD_REGEX.findAll(clean).toList()
        for (http in httpMatches) {
            val owner = classMatches.lastOrNull { it.range.first < http.range.first }
            val controllerPrefix = owner?.groupValues?.getOrNull(1).orEmpty()
            val controllerName =
                owner
                    ?.groupValues
                    ?.getOrNull(2)
                    ?.removeSuffix("Controller") ?: ""
            val classPrefix =
                normalizeRoute(controllerPrefix)
                    .replace("[controller]", controllerName, ignoreCase = true)
            val method = http.groupValues[1].removePrefix("Http").uppercase()
            val attrRoute = http.groupValues[2].orEmpty()
            val route = joinRoutes(classPrefix, attrRoute)
            result +=
                DotNetEndpoint(
                    method = method,
                    route = route,
                    filePath = filePath,
                    line = lineAt(http.range.first) + 1,
                    source = owner?.groupValues?.getOrNull(2) ?: "Controller",
                )
        }
        return result
            .distinctBy { Triple(it.method, it.route, it.line) }
            .sortedWith(compareBy({ it.filePath }, { it.line }, { it.route }))
    }

    /** Build an .http request document for an endpoint and base URL. */
    public fun httpRequestFor(
        endpoint: DotNetEndpoint,
        baseUrl: String,
    ): String {
        val base = baseUrl.trimEnd('/').ifBlank { "http://localhost:5000" }
        val path = "/" + endpoint.route.trimStart('/')
        val body =
            if (endpoint.method in setOf("POST", "PUT", "PATCH")) {
                "\nContent-Type: application/json\n\n{\n  \n}\n"
            } else {
                "\n"
            }
        return "### ${endpoint.method} ${endpoint.route}\n${endpoint.method} $base$path\n" + body
    }

    private fun joinRoutes(
        prefix: String,
        route: String,
    ): String {
        val p = prefix.trim('/')
        val r = route.trim('/')
        val joined =
            when {
                p.isEmpty() && r.isEmpty() -> "/"
                p.isEmpty() -> "/$r"
                r.isEmpty() -> "/$p"
                else -> "/$p/$r"
            }
        return if (joined.length > 1 && joined.endsWith('/')) joined.dropLast(1) else joined
    }

    private fun normalizeRoute(route: String): String = route.trim().trim('/').let { if (it.isEmpty()) "" else it }

    private fun stripComments(text: String): String {
        val withoutBlock =
            text.replace(
                Regex("""/\*[\s\S]*?\*/"""),
            ) { match -> match.value.replace(Regex("""[^\n]"""), " ") }
        return withoutBlock.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !inStringLiteral(line, idx)) line.substring(0, idx) else line
        }
    }

    private fun inStringLiteral(
        line: String,
        index: Int,
    ): Boolean {
        var count = 0
        var i = 0
        while (i < index) {
            if (line[i] == '"') count++
            i++
        }
        return count % 2 == 1
    }

    private val GROUP_REGEX = Regex("""(\w+)\s*=\s*[^;\n]*\.MapGroup\s*\(\s*"([^"]*)"""")
    private val MINIMAL_MAP_REGEX = Regex("""(\w+)\.(MapGet|MapPost|MapPut|MapDelete|MapPatch)\s*\(\s*"([^"]*)"""")
    private val CONTROLLER_CLASS_REGEX = Regex("""\[Route\(\s*"([^"]*)"\s*\)\s*\][\s\S]{0,200}?class\s+(\w+)""")
    private val HTTP_METHOD_REGEX =
        Regex("""\[(HttpGet|HttpPost|HttpPut|HttpDelete|HttpPatch)(?:\s*\(\s*"([^"]*)"\s*\))?\s*\]""")
}
