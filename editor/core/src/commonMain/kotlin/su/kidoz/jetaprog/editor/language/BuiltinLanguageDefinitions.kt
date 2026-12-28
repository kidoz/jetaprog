package su.kidoz.jetaprog.editor.language

import su.kidoz.jetaprog.editor.document.LanguageId

/**
 * Built-in language definitions seeded into [LanguageDefinitionRegistry].
 *
 * These cover every language the IDE recognizes out of the box, including ones without a
 * dedicated plugin (Markdown, TOML, JSON, ...). Plugins may extend them at activation time.
 */
internal object BuiltinLanguageDefinitions {
    val all: List<LanguageDefinition> =
        listOf(
            LanguageDefinition(
                id = LanguageId.GROOVY,
                extensions = listOf("groovy", "gradle"),
                aliases = listOf("Groovy"),
                lexerId = "groovy",
            ),
            LanguageDefinition(
                id = LanguageId.KOTLIN,
                extensions = listOf("kt", "kts"),
                aliases = listOf("Kotlin"),
                lexerId = "kotlin",
            ),
            LanguageDefinition(
                id = LanguageId.JAVA,
                extensions = listOf("java"),
                aliases = listOf("Java"),
                lexerId = "java",
            ),
            LanguageDefinition(
                id = LanguageId.JAVASCRIPT,
                extensions = listOf("js", "mjs", "cjs", "jsx"),
                aliases = listOf("JavaScript"),
                lexerId = "javascript",
            ),
            LanguageDefinition(
                id = LanguageId.TYPESCRIPT,
                extensions = listOf("ts", "mts", "cts", "tsx"),
                aliases = listOf("TypeScript"),
                lexerId = "typescript",
            ),
            LanguageDefinition(
                id = LanguageId.PYTHON,
                extensions = listOf("py", "pyi", "pyw"),
                aliases = listOf("Python"),
                lexerId = "python",
            ),
            LanguageDefinition(
                id = LanguageId.CSHARP,
                extensions = listOf("cs", "csx"),
                aliases = listOf("C#"),
                lexerId = "csharp",
            ),
            LanguageDefinition(
                id = LanguageId.RAZOR,
                extensions = listOf("razor", "cshtml"),
                aliases = listOf("Razor"),
                lexerId = "razor",
            ),
            LanguageDefinition(
                id = LanguageId.VB,
                extensions = listOf("vb"),
                aliases = listOf("Visual Basic", "VB"),
                lexerId = "vb",
            ),
            LanguageDefinition(
                id = LanguageId.FSHARP,
                extensions = listOf("fs", "fsx", "fsi"),
                aliases = listOf("F#", "FSharp"),
                lexerId = "fsharp",
            ),
            LanguageDefinition(id = LanguageId.PLAIN_TEXT),
            LanguageDefinition(
                id = LanguageId.SLN,
                lexerId = "sln",
                extensions = listOf("sln"),
                aliases = listOf("Visual Studio Solution"),
            ),
            LanguageDefinition(
                id = LanguageId.SLNX,
                extensions = listOf("slnx"),
                aliases = listOf("XML Solution"),
                lexerId = "xml",
            ),
            LanguageDefinition(
                id = LanguageId.SLNF,
                extensions = listOf("slnf"),
                aliases = listOf("Solution Filter"),
                lexerId = "slnf",
            ),
            LanguageDefinition(
                id = LanguageId.MSBUILD,
                extensions = listOf("csproj", "fsproj", "vbproj", "dplproj", "props", "targets"),
                aliases = listOf("MSBuild"),
                lexerId = "msbuild",
            ),
            LanguageDefinition(
                id = LanguageId.DOTPROLOG,
                extensions = listOf("pl", "pro", "dpli", "dplmap"),
                aliases = listOf("DotProlog", "Prolog"),
                lexerId = "dotprolog",
            ),
            LanguageDefinition(
                id = LanguageId.PERL,
                extensions = listOf("pm", "pl"),
                aliases = listOf("Perl"),
                lexerId = "perl",
            ),
            LanguageDefinition(
                id = LanguageId.POSTGRESQL,
                extensions = listOf("postgres.sql", "postgresql.sql", "pgsql", "psql"),
                aliases = listOf("PostgreSQL", "Postgres", "PL/pgSQL"),
                lexerId = "postgresql",
            ),
            LanguageDefinition(
                id = LanguageId.STARROCKS,
                extensions = listOf("starrocks.sql", "sr.sql", "starrocks"),
                aliases = listOf("StarRocks", "StarRocks SQL"),
                lexerId = "starrocks",
            ),
            LanguageDefinition(
                id = LanguageId.SQL,
                extensions = listOf("sql"),
                aliases = listOf("SQL", "ANSI SQL"),
                lexerId = "sql",
            ),
            LanguageDefinition(
                id = LanguageId.RUST,
                extensions = listOf("rs"),
                aliases = listOf("Rust"),
                lexerId = "rust",
            ),
            LanguageDefinition(
                id = LanguageId.GO,
                extensions = listOf("go"),
                aliases = listOf("Go", "Golang"),
                lexerId = "go",
            ),
            LanguageDefinition(
                id = LanguageId.GO_MOD,
                filenames = listOf("go.mod"),
                aliases = listOf("Go Module", "go.mod"),
                lexerId = "go.mod",
            ),
            LanguageDefinition(
                id = LanguageId.GO_WORK,
                filenames = listOf("go.work"),
                aliases = listOf("Go Workspace", "go.work"),
                lexerId = "go.work",
            ),
            LanguageDefinition(
                id = LanguageId.GO_SUM,
                filenames = listOf("go.sum"),
                aliases = listOf("Go Checksum", "go.sum"),
                lexerId = "go.sum",
            ),
            // ".h" is shared between C and C++; clangd resolves the real dialect from the
            // compilation database, so map it to C like most editors do.
            LanguageDefinition(
                id = LanguageId.C,
                extensions = listOf("c", "h", "m"),
                aliases = listOf("C"),
                lexerId = "c",
            ),
            LanguageDefinition(
                id = LanguageId.CPP,
                extensions =
                    listOf(
                        "cpp",
                        "cc",
                        "cxx",
                        "c++",
                        "cppm",
                        "ixx",
                        "ccm",
                        "cxxm",
                        "c++m",
                        "hpp",
                        "hh",
                        "hxx",
                        "h++",
                        "mm",
                        "inl",
                        "ipp",
                        "tpp",
                    ),
                aliases = listOf("C++"),
                lexerId = "cpp",
            ),
            LanguageDefinition(
                id = LanguageId.JSON,
                extensions = listOf("json"),
                aliases = listOf("JSON"),
                lexerId = "json",
            ),
            LanguageDefinition(
                id = LanguageId("properties"),
                extensions = listOf("properties"),
                aliases = listOf("Properties"),
            ),
            LanguageDefinition(
                id = LanguageId.DOTENV,
                extensions = listOf("env"),
                filenames =
                    listOf(
                        ".env",
                        ".env.local",
                        ".env.development",
                        ".env.development.local",
                        ".env.test",
                        ".env.test.local",
                        ".env.production",
                        ".env.production.local",
                        ".env.staging",
                        ".env.staging.local",
                        ".env.example",
                        ".env.sample",
                        ".env.template",
                        ".env.defaults",
                        ".env.dist",
                        ".env.ci",
                        ".env.override",
                    ),
                aliases = listOf("Dotenv", ".env"),
            ),
            LanguageDefinition(
                id = LanguageId.YAML,
                extensions = listOf("yaml", "yml"),
                aliases = listOf("YAML"),
                lexerId = "yaml",
            ),
            LanguageDefinition(
                id = LanguageId.HCL,
                extensions = listOf("hcl"),
                aliases = listOf("HCL"),
                lexerId = "hcl",
            ),
            LanguageDefinition(
                id = LanguageId.TERRAFORM,
                extensions = listOf("tf"),
                aliases = listOf("Terraform"),
                lexerId = "hcl",
            ),
            LanguageDefinition(
                id = LanguageId.TERRAFORM_VARS,
                extensions = listOf("tfvars"),
                aliases = listOf("Terraform Variables"),
                lexerId = "hcl",
            ),
            LanguageDefinition(
                id = LanguageId.TOML,
                extensions = listOf("toml"),
                filenames = listOf("cargo.lock"),
                aliases = listOf("TOML"),
                lexerId = "toml",
            ),
            LanguageDefinition(
                id = LanguageId.XML,
                extensions = listOf("xml", "pom", "xsd", "xsl", "xslt", "svg"),
                filenames = listOf("pom.xml"),
                aliases = listOf("XML"),
                lexerId = "xml",
            ),
            LanguageDefinition(
                id = LanguageId.HTML,
                extensions = listOf("html", "htm"),
                aliases = listOf("HTML"),
            ),
            LanguageDefinition(
                id = LanguageId.CSS,
                extensions = listOf("css"),
                aliases = listOf("CSS"),
            ),
            LanguageDefinition(
                id = LanguageId.DOCKERFILE,
                filenames = listOf("dockerfile"),
                extensions = listOf("dockerfile"),
                aliases = listOf("Dockerfile"),
                lexerId = "dockerfile",
            ),
            LanguageDefinition(
                id = LanguageId.MAKEFILE,
                extensions = listOf("mk", "mak", "make", "makefile"),
                filenames = listOf("makefile", "gnumakefile"),
                aliases = listOf("Makefile", "GNU Make"),
                lexerId = "makefile",
            ),
            LanguageDefinition(
                id = LanguageId.CMAKE,
                extensions = listOf("cmake"),
                filenames = listOf("cmakelists.txt", "cmakecache.txt"),
                aliases = listOf("CMake"),
                lexerId = "cmake",
            ),
            LanguageDefinition(
                id = LanguageId.MARKDOWN,
                extensions = listOf("md", "markdown"),
                aliases = listOf("Markdown"),
                lexerId = "markdown",
            ),
            LanguageDefinition(
                id = LanguageId.VALA,
                extensions = listOf("vala", "vapi"),
                aliases = listOf("Vala"),
                lexerId = "vala",
            ),
            LanguageDefinition(
                id = LanguageId.MESON,
                filenames = listOf("meson.build", "meson_options.txt"),
                aliases = listOf("Meson"),
                lexerId = "meson",
            ),
            // Covers ".gitignore" itself plus the "<name>.gitignore" templates some tools keep.
            LanguageDefinition(
                id = LanguageId.GITIGNORE,
                extensions = listOf("gitignore"),
                aliases = listOf("Git Ignore"),
                lexerId = "gitignore",
            ),
            // Detection lower-cases the file name, so `Justfile` and `JUSTFILE` match too,
            // the way `just` itself searches. `.just` is the extension of modules and imports.
            LanguageDefinition(
                id = LanguageId.JUST,
                extensions = listOf("just"),
                filenames = listOf("justfile", ".justfile"),
                aliases = listOf("Just", "justfile"),
                lexerId = "just",
            ),
            LanguageDefinition(
                id = LanguageId.PKGBUILD,
                filenames = listOf("PKGBUILD"),
                aliases = listOf("PKGBUILD", "Arch Linux PKGBUILD"),
                lexerId = "pkgbuild",
            ),
        )
}
