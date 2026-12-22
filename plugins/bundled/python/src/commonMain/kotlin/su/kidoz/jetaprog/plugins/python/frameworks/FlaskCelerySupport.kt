package su.kidoz.jetaprog.plugins.python.frameworks

/** Discovered Flask or Starlette route rule. */
internal data class FlaskRoute(
    val methods: List<String>,
    val path: String,
    val handler: String,
    val line: Int,
)

/** Discovered Celery task definition. */
internal data class CeleryTaskEntry(
    val name: String,
    val line: Int,
    val bind: Boolean,
)

/** Pure Flask, Starlette and Celery indexing helpers. */
internal object FlaskCelerySupport {
    private val routeMethodsArg = Regex("""methods\s*=\s*\[([^\]]*)\]""")
    private val quotedString = Regex("""["']([^"']+)["']""")
    private val celeryAssign = Regex("""(\w+)\s*=\s*(?:[A-Za-z_.]+\.)?Celery\s*\(""")

    fun flaskAndStarletteRoutes(text: String): List<FlaskRoute> {
        if ("route(" !in text && "add_url_rule" !in text) return emptyList()
        val index = PythonSourceIndex(text)
        val routes = mutableListOf<FlaskRoute>()
        for (fn in index.functions) {
            for (deco in fn.decorators) {
                val short = deco.callee.substringAfterLast('.')
                if (short != "route") continue
                val firstStr =
                    deco.arguments
                        .firstOrNull()
                        ?.stringLiteral
                        ?.value ?: continue
                val rawArgs = deco.arguments.joinToString(", ") { text.substring(it.start, it.end) }
                val m = routeMethodsArg.find(rawArgs)
                val methods =
                    if (m !=
                        null
                    ) {
                        quotedString.findAll(m.groupValues[1]).map { it.groupValues[1] }.toList()
                    } else {
                        listOf("GET")
                    }
                val line = text.take(fn.start).count { it == '\n' }
                routes.add(FlaskRoute(methods, firstStr, fn.name, line))
            }
        }
        // Flask app.add_url_rule("/x", view_func=...) calls without decorator.
        for (call in index.calls) {
            if (call.shortName != "add_url_rule") continue
            val rule =
                call.arguments
                    .firstOrNull()
                    ?.stringLiteral
                    ?.value ?: continue
            val view =
                call.arguments.firstOrNull { it.name == "view_func" }?.valueText
                    ?: call.arguments
                        .getOrNull(1)
                        ?.valueText
                        .orEmpty()
            routes.add(FlaskRoute(listOf("GET"), rule, view, text.take(call.start).count { it == '\n' }))
        }
        return routes.distinctBy { Triple(it.path, it.handler, it.methods.joinToString()) }
    }

    fun tasks(text: String): List<CeleryTaskEntry> {
        val index = PythonSourceIndex(text)
        return index.functions.mapNotNull { fn ->
            val deco =
                fn.decorators.firstOrNull { d ->
                    d.callee == "shared_task" || d.callee == "task" || d.callee.endsWith(".task") ||
                        d.callee.endsWith(".shared_task")
                } ?: return@mapNotNull null
            val bind =
                deco.arguments.any { it.valueText.trim() == "True" } &&
                    deco.arguments
                        .firstOrNull { it.name == "bind" }
                        ?.valueText
                        ?.trim() == "True"
            CeleryTaskEntry(fn.name, text.take(fn.start).count { it == '\n' }, bind)
        }
    }

    fun celeryAppVariables(text: String): List<String> =
        celeryAssign
            .findAll(text)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

    /** Built-in Django management commands plus project-specific command scripts. */
    val coreDjangoCommands: List<Pair<String, String>> =
        listOf(
            "runserver" to "Start the Django development server.",
            "migrate" to "Apply database migrations.",
            "makemigrations" to "Create new migrations based on model changes.",
            "check" to "Run Django system checks.",
            "shell" to "Run an interactive Python shell with Django loaded.",
            "createsuperuser" to "Create an admin superuser.",
            "collectstatic" to "Collect static files into STATIC_ROOT.",
            "showmigrations" to "Show migration status.",
            "sqlmigrate" to "Print SQL statements for a migration.",
            "test" to "Run Django unit tests.",
            "dbshell" to "Open a database command-line client.",
            "flush" to "Remove all data from database tables.",
        )
}
