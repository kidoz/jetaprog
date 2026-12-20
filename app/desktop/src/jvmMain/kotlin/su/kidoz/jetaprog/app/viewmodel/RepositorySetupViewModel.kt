package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.vcs.RepositoryInitializer
import su.kidoz.jetaprog.vcs.VcsSystem

@Immutable
internal data class RepositorySetupState(
    val directory: String? = null,
    val system: VcsSystem = VcsSystem.GIT,
    val busy: Boolean = false,
    val directoryError: String? = null,
    val error: String? = null,
) : State

internal sealed interface RepositorySetupIntent : Intent {
    data class Show(
        val directory: String,
    ) : RepositorySetupIntent

    data class Directory(
        val path: String,
    ) : RepositorySetupIntent

    data class System(
        val provider: VcsSystem,
    ) : RepositorySetupIntent

    data object Cancel : RepositorySetupIntent

    data object Initialize : RepositorySetupIntent
}

internal data class RepositoryCreated(
    val root: VcsRoot,
) : Effect

internal class RepositorySetupViewModel(
    private val initializer: RepositoryInitializer,
) : MviViewModel<RepositorySetupIntent, RepositorySetupState, RepositoryCreated>(RepositorySetupState()) {
    override suspend fun handleIntent(intent: RepositorySetupIntent) {
        when (intent) {
            is RepositorySetupIntent.Show -> {
                selectDirectory(intent.directory, VcsSystem.GIT)
            }

            is RepositorySetupIntent.Directory -> {
                if (currentState.directory != null) {
                    selectDirectory(intent.path, currentState.system)
                }
            }

            is RepositorySetupIntent.System -> {
                updateState { copy(system = intent.provider, error = null) }
            }

            RepositorySetupIntent.Cancel -> {
                updateState { RepositorySetupState() }
            }

            RepositorySetupIntent.Initialize -> {
                initialize()
            }
        }
    }

    private suspend fun selectDirectory(
        path: String,
        system: VcsSystem,
    ) {
        val issue = initializer.validate(path).exceptionOrNull()?.let { it.message ?: "Choose another directory." }
        updateState { RepositorySetupState(directory = path, system = system, directoryError = issue) }
    }

    private suspend fun initialize() {
        if (currentState.directoryError != null) return
        val path = currentState.directory ?: return
        val system = currentState.system
        updateState { copy(busy = true, error = null) }
        initializer
            .initialize(path, system)
            .onSuccess {
                updateState { RepositorySetupState() }
                emitEffect(RepositoryCreated(VcsRoot(path, system)))
            }.onFailure { cause ->
                updateState { copy(busy = false, error = cause.message ?: "Could not initialize repository.") }
            }
    }
}
