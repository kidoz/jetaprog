package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** Pure completion and validation for `requirements*.txt` files. */
internal object RequirementsSupport {
    val popularPackages: List<String> =
        """
        pydantic fastapi uvicorn structguru httpx requests rich typer click numpy pandas pillow pyyaml
        pytest pytest-asyncio pytest-cov pytest-mock pytest-xdist pytest-html ruff mypy black isort flake8 pylint bandit
        flask django django-rest-framework starlette uvloop gunicorn hypercorn litestar quart
        sqlalchemy sqlmodel alembic psycopg psycopg2-binary asyncpg pymysql aiomysql aiosqlite databases
        celery redis rq huey kombu dramatiq apscheduler rocketry
        pydantic-settings pydantic-extra-types email-validator python-dotenv python-dateutil arrow pendulum pytz tzdata
        jinja2 jinja2-time liquidpy markupsafe jmespath pytoml toml tomli tomli-w tomlkit
        aiohttp httpcore anyio trio curio sniffio websockets websockets-client graphql-core strawberry-graphql
        beautifulsoup4 bs4 lxml html5lib requests-html feedparser selectolax parsel scrapy playwright selenium
        boto3 botocore aioboto3 s3fs fsspec paramiko fabric invoke docker kubernetes oci-cli azure-core azure-identity google-cloud-storage
        cryptography pynacl bcrypt passlib pyjwt python-jose authlib oauthlib itsdangerous
        pillow opencv-python opencv-python-headless scikit-image imageio qrcode barcode qrcodegen
        scipy scikit-learn statsmodels sympy networkx numba polars pyarrow duckdb modin dask vaex
        torch torchvision torchaudio tensorflow keras jax flax transformers datasets accelerate sentence-transformers huggingface-hub
        openai anthropic cohere mistralai tiktoken langchain langchain-core llama-index chromadb qdrant-client pinecone-client
        matplotlib seaborn plotly bokeh altair plotly-express streamlit gradio dash panel nicegui shiny
        ipython ipykernel ipywidgets jupyter jupyterlab notebook nbconvert nbformat papermill jupytext jupyter-client jupyter-server
        structlog loguru logzero structguru sentry-sdk opentelemetry-sdk opentelemetry-api prometheus-client
        pydantic-yaml dataclasses-json marshmallow attrs cattrs orjson ujson msgspec cbor2 msgpack
        click-options-group rich-click questionary inquirer prompt-toolkit textual pyfiglet colorama tqdm alive-progress
        sphinx mkdocs mkdocs-material pdoc pyinstaller nuitka cx-freeze briefcase hatch hatchling flit poetry pipenv virtualenv build wheel twine
        pytest-benchmark hypothesis factory-boy faker responses respx vcrpy pytest-socket locust
        xgboost lightgbm catboost optuna hyperopt mlflow wandb tensorboard onnx onnxruntime
        pymongo motor elasticsearch opensearch-py qdrant-client faiss-cpu cassandra-driver neo4j redis-py-cluster
        shapely pyproj fiona rasterio geopandas folium cartopy pydeck
        """.trimIndent().split(Regex("\\s+")).distinct()

    private val packageHead = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]*)""")
    private val versionOperator = Regex("""(===|==|~=|!=|>=|<=|>|<)""")
    private val badSingleEquals = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]*)\s*=(?!=)""")
    private val versionSpecToken = Regex("""[A-Za-z0-9.*+!]+""")

    fun isRequirementsFile(nameOrPath: String): Boolean {
        val name = nameOrPath.substringAfterLast('/').substringAfterLast('\\').lowercase()
        return name.endsWith(".txt") && "requirements" in name
    }

    fun completeNames(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        if (!isRequirementsFile(document.fileName) && !isRequirementsFile(document.uri.value)) return null
        val line = document.getLine(position.line)
        val before = line.take(position.column.coerceIn(0, line.length))
        val trimmed = before.trimStart()
        if (trimmed.startsWith('#') || trimmed.startsWith('-')) return null
        if (versionOperator.containsMatchIn(trimmed) || '[' in trimmed) return null
        val prefix =
            packageHead
                .find(trimmed)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        val candidates =
            popularPackages
                .filter { it.startsWith(prefix, ignoreCase = true) }
                .let { list -> if (prefix.isEmpty()) list.take(40) else list.take(50) }
        if (candidates.isEmpty()) return null
        return CompletionList(
            candidates.map { CompletionItem(label = it, kind = CompletionItemKind.Reference, detail = "PyPI package") },
        )
    }

    fun completeVersions(
        document: TextDocument,
        position: TextPosition,
        versions: List<String>,
    ): CompletionList? {
        if (!isRequirementsFile(document.fileName) && !isRequirementsFile(document.uri.value)) return null
        val line = document.getLine(position.line)
        val before = line.take(position.column.coerceIn(0, line.length))
        val eq = before.lastIndexOf("==")
        if (eq <= 0) return null
        val pkg = packageHead.find(before.substring(0, eq).trim())?.groupValues?.get(1) ?: return null
        val typed = before.substring(eq + 2).trimStart()
        if (!typed.all { it.isLetterOrDigit() || it == '.' }) return null
        val matches = versions.filter { it.startsWith(typed) }.take(60)
        if (matches.isEmpty()) return null
        return CompletionList(
            matches.map {
                CompletionItem(label = it, kind = CompletionItemKind.Value, detail = "$pkg version")
            },
        )
    }

    fun packageBeforeEq(
        document: TextDocument,
        position: TextPosition,
    ): String? {
        val line = document.getLine(position.line)
        val before = line.take(position.column.coerceIn(0, line.length))
        val eq = before.lastIndexOf("==")
        if (eq <= 0) return null
        return packageHead.find(before.substring(0, eq).trim())?.groupValues?.get(1)
    }

    fun hoverPackageName(
        document: TextDocument,
        position: TextPosition,
    ): String? {
        if (!isRequirementsFile(document.fileName) && !isRequirementsFile(document.uri.value)) return null
        val line = document.getLine(position.line)
        val trimmedStart = line.takeWhile { it == ' ' || it == '\t' }.length
        if (line.trimStart().startsWith('#') || line.trimStart().startsWith('-')) return null
        val match = packageHead.find(line.substring(trimmedStart)) ?: return null
        val s = trimmedStart + match.range.first
        val e = trimmedStart + match.range.last + 1
        val col = position.column
        return if (col in s..e) match.groupValues[1] else null
    }

    fun validationErrorForLine(line: String): String? {
        val content = line.substringBefore("  #").trim()
        if (content.isEmpty() || content.startsWith('#') || content.startsWith('-')) return null
        badSingleEquals.find(content)?.let {
            if (!content.startsWith(
                    "===",
                )
            ) {
                return "Single '=' is not a valid requirement operator; use '==' for pinned versions."
            }
        }
        val specPart = content.substringBefore(';').trim()
        if (versionOperator.containsMatchIn(specPart)) {
            val op = versionOperator.find(specPart) ?: return null
            val versionText = specPart.substring(op.range.last + 1).trim()
            if (versionText.isEmpty()) return "Missing version after '$op' requirement operator."
            if (versionSpecToken.findAll(versionText).joinToString(" ") != versionText.replace(Regex("\\s+"), " ")) {
                // Allow spaces only around operators (already stripped); flag embedded whitespace in version.
                if (versionText.any { it.isWhitespace() }) return "Unexpected whitespace inside version specifier."
            }
        }
        val head = packageHead.find(specPart)
        if (head == null || head.range.first != 0) return "Requirement line must start with a package name."
        return null
    }

    fun hoverMarkdown(
        name: String,
        version: String,
        summary: String,
    ): String =
        buildString {
            append("**").append(name).append("** ")
            if (version.isNotBlank()) append(version)
            if (summary.isNotBlank()) append("\n\n").append(summary.trim().replace("\n", " "))
            append("\n\n[PyPI package page](https://pypi.org/project/").append(name).append("/)")
        }
}

/** Validates requirement syntax in requirements*.txt without touching other plain-text files. */
internal class RequirementsLintRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("requirements", "syntax"),
            name = "Requirements file syntax",
            description = "Validate requirement specifiers in requirements*.txt files",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            hasFix = false,
            languages = listOf("plaintext"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        if (!RequirementsSupport.isRequirementsFile(context.uri)) return emptyList()
        val results = mutableListOf<LintResult>()
        context.lines.forEachIndexed { index, line ->
            val message = RequirementsSupport.validationErrorForLine(line) ?: return@forEachIndexed
            results.add(
                createResult(
                    message = message,
                    range =
                        su.kidoz.jetaprog.common.text.TextRange(
                            TextPosition(index, 0),
                            TextPosition(index, line.length.coerceAtLeast(1)),
                        ),
                ),
            )
        }
        return results
    }
}
