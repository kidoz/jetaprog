package su.kidoz.jetaprog.app.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.util.UUID

internal const val PLAN_LIMIT = 30
internal const val CHANGED_PLAN = "This plan changed in another window. Reopen it from integration history."
private const val MISSING_COPY = "Reopen the original remote workspaces before resuming this plan."
private const val INTERRUPTED = "Check interrupted. Inspect the host for a running command before retrying."

@Serializable
internal data class PlanBranch(
    val endpoint: SshEndpoint,
    val resolved: String,
    val ref: String,
    val head: String,
) {
    val name get() = ref.removePrefix("refs/heads/")

    fun checkout(workspaces: List<SavedWorkspace>?): MergeCheckout {
        val copy =
            if (workspaces == null) {
                SavedWorkspace(endpoint, "", false, resolved = resolved)
            } else {
                checkNotNull(workspaces.singleOrNull { it.target == endpoint && it.resolved == resolved }) {
                    MISSING_COPY
                }
            }
        return MergeCheckout(copy, ref, head)
    }
}

private fun MergeCheckout.branchRecord() = PlanBranch(copy.target, copy.resolved, ref, head)

@Serializable
internal data class PlanCheck(
    val id: String,
    val label: String,
    val fingerprint: String,
)

private fun MergeCheck.key() = PlanCheck(id, label, command.preview.digest())

@Serializable
internal data class PlanAttempt(
    val label: String,
    val passed: Boolean,
    val code: Int?,
    val elapsedMs: Long,
    val interrupted: Boolean,
) {
    fun restore(): CheckAttempt {
        val error =
            when {
                interrupted -> INTERRUPTED
                !passed -> "Previous check failed. Diagnostic output was kept only in the original session."
                else -> null
            }
        return CheckAttempt(label, CheckResult(code, error = error), elapsedMs, interrupted)
    }
}

@Serializable
internal data class PlanReceipt(
    val index: Int,
    val head: String,
    val attempts: List<PlanAttempt>,
)

/** The journal never stores executable arguments, raw diagnostics, review tokens or approvals. */
@Serializable
internal data class IntegrationPlan(
    val id: String,
    val updated: Long,
    val target: PlanBranch,
    val sources: List<PlanBranch>,
    val completed: Int,
    val checks: List<PlanCheck>,
    val receipts: List<PlanReceipt>,
    val paused: Boolean,
    val uncertain: Boolean,
    @Transient val active: Boolean = false,
    val pull: IntegrationLink? = null,
) {
    private val lastAttempt get() = receipts.lastOrNull()?.attempts?.lastOrNull()
    val blocked get() = lastAttempt?.passed == false
    val finished get() = completed == sources.size && !blocked
    val verified get() =
        finished && !active && !paused && !uncertain &&
            receipts.lastOrNull()?.head == target.head && lastAttempt?.passed == true
    val publicationBranch get() = "jetaprog/verified-${target.head.take(12)}"
    val status get() =
        when {
            active -> "In progress"
            uncertain -> "Check host"
            lastAttempt?.interrupted == true -> "Check interrupted"
            blocked -> "Verification paused"
            paused -> "Merge paused"
            finished -> "Complete"
            else -> "Ready to resume"
        }

    fun validate() {
        check(id.isNotBlank() && updated >= 0)
        pull?.let { check(verified && it.valid()) }
        check(sources.size in 1..MAX_COMPARE_TASKS && completed in 0..sources.size)
        val rows = sources + target
        check(rows.distinctBy { it.resolved }.size == rows.size && rows.distinctBy { it.ref }.size == rows.size)
        for (row in rows) {
            check(row.endpoint.problem == null && row.endpoint.copy(folder = row.resolved).problem == null)
            check(row.endpoint.host == target.endpoint.host && row.endpoint.port == target.endpoint.port)
            check(row.ref.localRef() && gitObject.matches(row.head) && row.head.length == target.head.length)
        }
        check(checks.distinctBy { it.id }.size == checks.size && checks.all { gitToken.matches(it.fingerprint) })
        check(receipts.map { it.index } == receipts.map { it.index }.distinct().sorted())
        for (receipt in receipts) {
            check(receipt.index in 0 until completed && gitObject.matches(receipt.head))
            check(receipt.attempts.all { it.elapsedMs >= 0 && (!it.passed || (it.code == 0 && !it.interrupted)) })
            if (receipt.attempts.lastOrNull()?.passed == false) {
                check(receipt.index == completed - 1 && receipt.head == target.head && !paused)
                var passed = 0
                for (attempt in receipt.attempts) {
                    check(checks.getOrNull(passed)?.label == attempt.label)
                    if (attempt.passed) passed++
                }
            }
        }
    }

    /** A null catalog produces an offline report only. Live commands come exclusively from the open project. */
    fun restore(
        workspaces: List<SavedWorkspace>? = null,
        verifier: MergeVerifier? = null,
    ): GuidedMerge {
        validate()
        val destination = target.checkout(workspaces)
        val branches = sources.map { it.checkout(workspaces) }
        val selected =
            if (workspaces == null || checks.isEmpty()) {
                emptyList()
            } else {
                val available = verifier?.choices?.invoke(destination).orEmpty()
                checks.map { key ->
                    checkNotNull(available.singleOrNull { it.command.agent == null && it.key() == key }) {
                        "Open the target project and restore the original check configurations before resuming."
                    }
                }
            }
        val results =
            receipts.map { r ->
                MergeReceipt(branches[r.index], r.head, r.attempts.map { it.restore() })
            }
        return GuidedMerge(
            target = destination,
            sources = branches,
            completed = completed,
            attempted = true,
            verification = Verification(selected, receipts = results),
            saved = this,
        )
    }
}

internal fun GuidedMerge.snapshot(): IntegrationPlan {
    val checks = verification
    val rows =
        checks.receipts.map { receipt ->
            val attempts =
                receipt.attempts.map {
                    PlanAttempt(it.label, it.result.passed, it.result.exitCode, it.elapsedMs, it.interrupted)
                }
            val pending =
                if (receipt === checks.receipts.last() && checks.running != null) {
                    listOf(PlanAttempt(checks.running, false, null, 0, true))
                } else {
                    emptyList()
                }
            PlanReceipt(sources.indexOf(receipt.source), receipt.head, attempts + pending)
        }
    return IntegrationPlan(
        saved?.id ?: UUID.randomUUID().toString(),
        maxOf(System.currentTimeMillis(), (saved?.updated ?: 0L) + 1),
        checkNotNull(target).branchRecord(),
        sources.map { it.branchRecord() },
        completed,
        checks.selected.map { it.key() },
        rows,
        preview?.snapshot?.paused != null,
        uncertain = (writing || error != null) && checks.running == null && !checks.failed && !finished,
        active = writing,
    )
}

internal sealed interface PlanIntent : DashboardIntent {
    data class History(
        val show: Boolean,
    ) : PlanIntent

    data class Report(
        val id: String?,
    ) : PlanIntent

    data class Resume(
        val id: String,
    ) : PlanIntent

    data class Remove(
        val id: String,
    ) : PlanIntent
}
