package su.kidoz.jetaprog.editor.language

import su.kidoz.jetaprog.editor.document.LanguageId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LanguageDefinitionRegistryTest {
    @Test
    fun configurationDialectsKeepDistinctIdentities() {
        assertEquals("groovy", LanguageDefinitionRegistry.detect("build.gradle")?.value)
        assertEquals("groovy", LanguageDefinitionRegistry.detect("Main.groovy")?.value)
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("plugin.settings.gradle.kts"))
        assertEquals(LanguageId.TERRAFORM, LanguageDefinitionRegistry.detect("main.tf"))
        assertEquals(LanguageId.TERRAFORM_VARS, LanguageDefinitionRegistry.detect("prod.auto.tfvars"))
        assertEquals(LanguageId.HCL, LanguageDefinitionRegistry.detect(".terraform.lock.hcl"))
        assertEquals(LanguageId.JSON, LanguageDefinitionRegistry.detect("main.tf.json"))
        assertEquals(LanguageId.JSON, LanguageDefinitionRegistry.detect("vars.tfvars.json"))
        assertEquals("yaml", LanguageDefinitionRegistry.lexerIdFor(LanguageId.YAML))
        assertEquals("hcl", LanguageDefinitionRegistry.lexerIdFor(LanguageId.TERRAFORM_VARS))
    }

    @Test
    fun detectsLanguageByExtension() {
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("Main.kt"))
        assertEquals(LanguageId.GO, LanguageDefinitionRegistry.detect("main.go"))
        assertEquals(LanguageId.GO_MOD, LanguageDefinitionRegistry.detect("go.mod"))
        assertEquals(LanguageId.GO_WORK, LanguageDefinitionRegistry.detect("/module/go.work"))
        assertEquals(LanguageId.GO_SUM, LanguageDefinitionRegistry.detect("go.sum"))
        assertEquals(LanguageId.TYPESCRIPT, LanguageDefinitionRegistry.detect("app.tsx"))
        assertEquals(LanguageId.SQL, LanguageDefinitionRegistry.detect("schema.sql"))
        assertEquals(LanguageId.POSTGRESQL, LanguageDefinitionRegistry.detect("functions.pgsql"))
    }

    @Test
    fun detectsLanguageByFilename() {
        assertEquals(LanguageId.MESON, LanguageDefinitionRegistry.detect("meson.build"))
        assertEquals(LanguageId.CMAKE, LanguageDefinitionRegistry.detect("CMakeLists.txt"))
        assertEquals(LanguageId.TOML, LanguageDefinitionRegistry.detect("Cargo.lock"))
        assertEquals(LanguageId.XML, LanguageDefinitionRegistry.detect("pom.xml"))
    }

    @Test
    fun detectsDockerfilesWithoutClaimingIgnoreFilesOrOtherExtensions() {
        for (file in listOf("Dockerfile", "dockerfile", "/build/test.Dockerfile", "C:\\src\\APP.DOCKERFILE")) {
            assertEquals(LanguageId.DOCKERFILE, LanguageDefinitionRegistry.detect(file))
        }
        assertEquals("dockerfile", LanguageDefinitionRegistry.lexerIdFor(LanguageId.DOCKERFILE))
        assertEquals("Dockerfile", LanguageId.DOCKERFILE.displayName)
        assertNull(LanguageDefinitionRegistry.detect("Dockerfile.dockerignore"))
        assertNull(LanguageDefinitionRegistry.detect("Dockerfile.dev"))
        assertEquals(LanguageId.YAML, LanguageDefinitionRegistry.detect("Dockerfile.yml"))
    }

    @Test
    fun detectsMakefilesAndIncludedFragments() {
        for (file in listOf(
            "Makefile",
            "makefile",
            "C:\\src\\GNUmakefile",
            "rules.mk",
            "test.MAK",
            "a.make",
            "a.makefile",
        )) {
            assertEquals(LanguageId.MAKEFILE, LanguageDefinitionRegistry.detect(file))
        }
        assertEquals("makefile", LanguageDefinitionRegistry.lexerIdFor(LanguageId.MAKEFILE))
        assertEquals("Makefile", LanguageId.MAKEFILE.displayName)
        assertNull(LanguageDefinitionRegistry.detect("Makefile.bak"))
        assertEquals(LanguageId.CMAKE, LanguageDefinitionRegistry.detect("config.cmake"))
    }

    @Test
    fun detectsPkgbuildByBasenameOnly() {
        assertEquals(LanguageId.PKGBUILD, LanguageDefinitionRegistry.detect("packaging/archlinux/PKGBUILD"))
        assertEquals("pkgbuild", LanguageDefinitionRegistry.lexerIdFor(LanguageId.PKGBUILD))
        assertEquals("PKGBUILD", LanguageId.PKGBUILD.displayName)
        assertNull(LanguageDefinitionRegistry.detect("example.pkgbuild"))
    }

    @Test
    fun filenameTakesPrecedenceOverExtension() {
        // meson_options.txt would otherwise fall through to no language at all
        assertEquals(LanguageId.MESON, LanguageDefinitionRegistry.detect("meson_options.txt"))
    }

    @Test
    fun detectsGitignoreTemplates() {
        assertEquals(LanguageId.GITIGNORE, LanguageDefinitionRegistry.detect(".gitignore"))
        assertEquals(LanguageId.GITIGNORE, LanguageDefinitionRegistry.detect("Node.gitignore"))
    }

    @Test
    fun detectsJustfilesInAnyCase() {
        // `just` matches its file name case-insensitively, so `Justfile` and `JUSTFILE` are valid too
        assertEquals(LanguageId.JUST, LanguageDefinitionRegistry.detect("justfile"))
        assertEquals(LanguageId.JUST, LanguageDefinitionRegistry.detect("Justfile"))
        assertEquals(LanguageId.JUST, LanguageDefinitionRegistry.detect("JUSTFILE"))
        assertEquals(LanguageId.JUST, LanguageDefinitionRegistry.detect(".justfile"))
        assertEquals(LanguageId.JUST, LanguageDefinitionRegistry.detect("/project/deploy.just"))
        assertEquals("just", LanguageDefinitionRegistry.lexerIdFor(LanguageId.JUST))
    }

    @Test
    fun stripsDirectoriesFromPaths() {
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("/src/main/kotlin/App.kt"))
        assertEquals(LanguageId.MESON, LanguageDefinitionRegistry.detect("/project/meson.build"))
    }

    @Test
    fun distinguishesClassicSolutionTextFromXml() {
        assertEquals(LanguageId.SLN, LanguageDefinitionRegistry.detect("App.sln"))
        assertEquals(LanguageId.SLNX, LanguageDefinitionRegistry.detect("App.SLNX"))
        assertEquals(LanguageId.SLNF, LanguageDefinitionRegistry.detect("filters/App.slnf"))
        for (path in listOf("App.csproj", "Directory.Build.props", "Directory.Packages.props")) {
            assertEquals(LanguageId.MSBUILD, LanguageDefinitionRegistry.detect(path))
        }
    }

    @Test
    fun detectsDotPrologFiles() {
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("pricing.pl"))
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("pricing.dpli"))
        assertEquals(LanguageId.DOTPROLOG, LanguageDefinitionRegistry.detect("models.DPLMAP"))
        assertEquals(LanguageId.MSBUILD, LanguageDefinitionRegistry.detect("Pricing.dplproj"))
    }

    @Test
    fun sharedHeaderExtensionMapsToC() {
        assertEquals(LanguageId.C, LanguageDefinitionRegistry.detect("util.h"))
        assertEquals(LanguageId.CPP, LanguageDefinitionRegistry.detect("util.hpp"))
    }

    @Test
    fun longestCompoundExtensionSelectsSqlDialect() {
        assertEquals(LanguageId.POSTGRESQL, LanguageDefinitionRegistry.detect("schema.postgresql.sql"))
        assertEquals(LanguageId.STARROCKS, LanguageDefinitionRegistry.detect("warehouse.starrocks.sql"))
        assertEquals(LanguageId.STARROCKS, LanguageDefinitionRegistry.detect("warehouse.sr.sql"))
        assertEquals(LanguageId.SQL, LanguageDefinitionRegistry.detect("warehouse.sql"))
    }

    @Test
    fun unknownFilesReturnNull() {
        assertNull(LanguageDefinitionRegistry.detect("archive.zip"))
        assertNull(LanguageDefinitionRegistry.detect("README"))
    }

    @Test
    fun lexerIdResolvesForBuiltinLanguages() {
        assertEquals("kotlin", LanguageDefinitionRegistry.lexerIdFor(LanguageId.KOTLIN))
        assertEquals("typescript", LanguageDefinitionRegistry.lexerIdFor(LanguageId.TYPESCRIPT))
        assertEquals("csharp", LanguageDefinitionRegistry.lexerIdFor(LanguageId.CSHARP))
        assertEquals("sql", LanguageDefinitionRegistry.lexerIdFor(LanguageId.SQL))
        assertEquals("postgresql", LanguageDefinitionRegistry.lexerIdFor(LanguageId.POSTGRESQL))
        assertEquals("starrocks", LanguageDefinitionRegistry.lexerIdFor(LanguageId.STARROCKS))
        assertEquals("dotprolog", LanguageDefinitionRegistry.lexerIdFor(LanguageId.DOTPROLOG))
        assertEquals("go.mod", LanguageDefinitionRegistry.lexerIdFor(LanguageId.GO_MOD))
        assertEquals("go.work", LanguageDefinitionRegistry.lexerIdFor(LanguageId.GO_WORK))
        assertEquals("go.sum", LanguageDefinitionRegistry.lexerIdFor(LanguageId.GO_SUM))
        assertEquals("xml", LanguageDefinitionRegistry.lexerIdFor(LanguageId.SLNX))
        for (id in listOf(LanguageId.MSBUILD, LanguageId.JSON, LanguageId.SLN, LanguageId.SLNF)) {
            assertEquals(id.value, LanguageDefinitionRegistry.lexerIdFor(id))
        }
        assertEquals(LanguageId.JSON, LanguageDefinitionRegistry.detect("package.json"))
        assertEquals("json", LanguageDefinitionRegistry.lexerIdFor(LanguageId.JSON))
    }

    @Test
    fun registrationMergesAndDisposeRestores() {
        val custom = LanguageId("mylang")
        val disposable =
            LanguageDefinitionRegistry.register(
                LanguageDefinition(id = custom, extensions = listOf(".mylang")),
            )
        assertEquals(custom, LanguageDefinitionRegistry.detect("test.mylang"))

        // Extending an existing language merges extensions instead of replacing them
        val kotlinExtra =
            LanguageDefinitionRegistry.register(
                LanguageDefinition(id = LanguageId.KOTLIN, extensions = listOf("ktm")),
            )
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("x.ktm"))
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("x.kt"))

        kotlinExtra.dispose()
        assertNull(LanguageDefinitionRegistry.detect("x.ktm"))
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("x.kt"))

        disposable.dispose()
        assertNull(LanguageDefinitionRegistry.detect("test.mylang"))
    }

    @Test
    fun pluginRegistrationCannotStealBuiltinExtension() {
        val impostor = LanguageId("impostor")
        val disposable =
            LanguageDefinitionRegistry.register(
                LanguageDefinition(id = impostor, extensions = listOf("kt")),
            )
        assertEquals(LanguageId.KOTLIN, LanguageDefinitionRegistry.detect("Main.kt"))
        disposable.dispose()
    }
}
