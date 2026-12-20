package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.vcs.VcsSystem
import java.io.File
import java.nio.file.Files

internal data class VcsRoot(
    val path: String,
    val system: VcsSystem,
) {
    val label: String get() = "${system.label} · $path"
}

internal data class VcsWorkspaceState(
    val root: VcsRoot,
    val model: VcsReviewModel,
    val roots: List<VcsRoot> = emptyList(),
)

/** Repository selection and model lifetime belong to the project, independent of the visible panes. */
internal class VcsWorkspace(
    private val project: String,
    private val primary: GitViewModel,
    private val create: (VcsRoot) -> VcsReviewModel,
) : Disposable {
    private val fallback = VcsRoot(project, VcsSystem.GIT)
    private val initialized = linkedSetOf<VcsRoot>()
    private val models = mutableMapOf<VcsRoot, VcsReviewModel>(fallback to primary)
    private val mutable = MutableStateFlow(VcsWorkspaceState(fallback, primary))
    val state = mutable.asStateFlow()

    suspend fun open(
        activeFile: String?,
        requestedDiff: String? = null,
        created: VcsRoot? = null,
    ) {
        val file = requestedDiff?.let { File(project).resolve(it).path } ?: activeFile
        val initial = state.value
        // A chosen directory may lie outside the discovery depth or the project itself.
        if (created != null) {
            initialized.add(created)
            (models[created] as? GitViewModel)?.repositoryInitialized()
        }
        val added = initialized.toList()
        val roots =
            withContext(Dispatchers.IO) {
                val existing = added.filter { File(it.path, it.system.marker).exists() }
                (discoverRoots(File(project), file) + existing).distinct()
            }
        if (state.value !== initial) return
        val focused = file?.let { File(it).absoluteFile.toPath().normalize() }
        val chosen =
            created?.takeIf { it in roots }
                ?: roots.filter { focused?.startsWith(File(it.path).toPath()) == true }.maxByOrNull { it.path.length }
                ?: roots.find { it == state.value.root } ?: roots.firstOrNull() ?: fallback
        activate(chosen, roots)
        val model = state.value.model
        if (requestedDiff != null && model !== primary && model is GitViewModel && focused != null) {
            model.openWorkingTreeDiff(File(chosen.path).toPath().relativize(focused).toString())
        }
    }

    fun select(root: VcsRoot) {
        if (root in state.value.roots && !state.value.model.state.value.isBusy) activate(root, state.value.roots)
    }

    private fun activate(
        root: VcsRoot,
        roots: List<VcsRoot>,
    ) {
        val model = models.getOrPut(root) { create(root) }
        mutable.value = VcsWorkspaceState(root, model, roots)
        if (!model.state.value.isBusy) model.refresh()
    }

    override fun dispose() {
        models.values.filterNot { it === primary }.forEach { it.dispose() }
        models.clear()
    }
}

private val excluded = setOf("build", "node_modules", "out", "target", "vendor")
private const val DISCOVERY_DEPTH = 4

/** Find nearby roots on demand and always include the active file's ancestors inside the project. */
internal fun discoverRoots(
    project: File,
    activeFile: String?,
): List<VcsRoot> {
    val base = project.absoluteFile.normalize()
    val roots = linkedSetOf<VcsRoot>()

    fun inspect(directory: File): Boolean {
        val systems = VcsSystem.entries.filter { directory.resolve(it.marker).exists() }
        systems.forEach { roots.add(VcsRoot(directory.path, it)) }
        return systems.isNotEmpty()
    }
    for (directory in generateSequence(base) { it.parentFile }) {
        if (inspect(directory)) break
    }
    val focused = activeFile?.let { File(it).absoluteFile.normalize().parentFile }
    generateSequence(
        focused,
    ) { it.parentFile }.takeWhile { it.toPath().startsWith(base.toPath()) }.forEach { inspect(it) }

    fun include(dir: File): Boolean =
        dir == base || (!dir.name.startsWith('.') && dir.name !in excluded && !Files.isSymbolicLink(dir.toPath()))

    base
        .walkTopDown()
        .maxDepth(DISCOVERY_DEPTH)
        .onEnter(::include)
        .filter { it.isDirectory && include(it) }
        .forEach { inspect(it) }
    return roots.toList()
}
