package su.kidoz.jetaprog.app.ui.agent

internal fun AgentUiState.finishedTurn(): Boolean =
    !isStreaming && !interrupted && error.isNullOrBlank() && questions.isEmpty() && turns.lastOrNull() is Turn.Agent
