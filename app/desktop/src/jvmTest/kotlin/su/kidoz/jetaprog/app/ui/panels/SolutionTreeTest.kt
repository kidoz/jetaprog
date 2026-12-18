package su.kidoz.jetaprog.app.ui.panels

import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.PackageReference
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal fun explorerFixture(): DotNetWorkspace {
    val app =
        DotNetTarget(
            "/repo/src/Web/Web.csproj",
            "net11.0",
            true,
            false,
            "Web",
            "15.0",
            sources = setOf("/repo/src/Web/Program.cs", "/repo/Shared/Value.cs"),
            sourceLinks = mapOf("/repo/Shared/Value.cs" to "Models/Price.cs"),
            packages = listOf(PackageReference("Serilog", "4.*", "4.2.0")),
            references = listOf("/repo/src/Core/Core.csproj"),
            frameworkReferences = listOf("Microsoft.NETCore.App"),
        )
    val legacy = app.copy(framework = "net10.0", language = "14.0", packages = listOf(PackageReference("Legacy")))
    val core = DotNetTarget("/repo/src/Core/Core.csproj", "net10.0", false, false, "Core", "14.0")
    return DotNetWorkspace(
        entries = listOf("/repo/Shop.slnx", "/repo/Other.sln"),
        entry = "/repo/Shop.slnx",
        targets = listOf(legacy, app, core),
        startup = app,
        evaluated = true,
        solutionFolders = mapOf(app.path to listOf("Services"), core.path to listOf("Libraries")),
    )
}

class SolutionTreeTest {
    @Test
    fun filtersAcrossTargetsPreservingAncestorsAndPhysicalSourcePaths() {
        val tree = solutionTree(explorerFixture())
        val links = tree.solutionRows("price", emptyMap(), collapsed = true)
        assertEquals(2, links.count { it.node.kind == SolutionKind.SOURCE })
        assertEquals(links.size, links.map { it.id }.distinct().size)
        assertEquals("/repo/Shared/Value.cs", links.last().node.path)
        val packages = tree.solutionRows("serilog", emptyMap(), collapsed = true)
        assertEquals(
            listOf("Services", "Web.csproj", "net11.0", "Dependencies", "NuGet", "Serilog"),
            packages.map { it.node.name },
        )
        assertEquals("4.2.0", packages.last().node.detail)
        assertTrue(
            packages
                .last()
                .node.description
                .orEmpty()
                .contains("Requested 4.*"),
        )
        assertTrue(tree.solutionRows("", emptyMap(), collapsed = true).none { it.expanded })
    }

    @Test
    fun distinguishesUnavailableProjectsAndSameNamedReferences() {
        val workspace = explorerFixture()
        val app =
            requireNotNull(workspace.startup).copy(
                references = listOf("/a/Core.csproj", "/b/Core.csproj", "/b/Core.csproj"),
            )
        val tree = solutionTree(workspace.copy(targets = listOf(app)))
        val rows = tree.solutionRows("Core", emptyMap(), collapsed = false)
        val refs = rows.filter { it.node.kind == SolutionKind.REFERENCE }
        assertEquals(2, refs.map { it.id }.distinct().size)
        assertTrue(rows.any { it.node.kind == SolutionKind.UNAVAILABLE })
        assertFalse(rows.any { it.node.kind == SolutionKind.PACKAGE })
    }

    @Test
    fun standaloneProjectUsesRealDirectoriesAndNoSiblings() {
        val project = File("app/App.csproj").absoluteFile
        val source = project.parentFile.resolve("Domain/Invoice.cs")
        val target = DotNetTarget(project.path, "net10.0", false, false, "App", "14.0", sources = setOf(source.path))
        val tree = solutionTree(DotNetWorkspace(entry = project.path, targets = listOf(target)))
        assertEquals("App.csproj", tree.single().name)
        assertEquals(
            listOf("App.csproj", "Domain", "Invoice.cs"),
            tree.solutionRows("Invoice", emptyMap(), false).map {
                it.node.name
            },
        )
    }
}
