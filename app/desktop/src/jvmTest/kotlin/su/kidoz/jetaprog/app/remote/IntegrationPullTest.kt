package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.app.agent.CiStatus
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.agent.GitHubReview
import su.kidoz.jetaprog.app.agent.PullAction
import su.kidoz.jetaprog.app.agent.PullAuthor
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val REPO = "example/shop"

internal suspend fun ExplorerFixture.verifiedPlan(): IntegrationPlan =
    coroutineScope {
        val journal = mergeTasks()
        fixtureGit("remote", "add", "origin", "https://github.com/$REPO.git")
        fixtureGit("init", "--bare", "-q", root.resolve("peer.git").path)
        val model = planner(this, journal, planVerifier())
        model.preview()
        model.step(VerificationIntent.Configure)
        model.step(VerificationIntent.Toggle("build"))
        model.step(VerificationIntent.Done)
        model.step(GuideIntent.Save)
        host.allowIntegration = true
        model.confirm(GitAction.MERGE)
        val done = model.confirm(GitAction.MERGE)
        val plan = assertNotNull(done.saved, done.error)
        assertTrue(plan.verified)
        plan
    }

/** Redirect only the push destination to a local bare peer and disallow network Git transports. */
internal class PublicationFixture(
    val plan: IntegrationPlan,
    private val host: ProcessExecutor = TestHost(testConfig()),
) : ProcessExecutor by host {
    var published: String? = null
    var pull: GitHubPull? = null
    var loseReply = false
    var base: String? = "c".repeat(40)
    var pushes = 0
    var reads = 0
    val posts = mutableListOf<String>()

    fun sample() =
        GitHubPull(
            47,
            "Checkout changes",
            "https://github.com/$REPO/pull/47",
            "OPEN",
            plan.publicationBranch,
            plan.target.head,
            "main",
            false,
            true,
            listOf(PullCheck("Build", status = "IN_PROGRESS")),
            "REVIEW_REQUIRED",
        )

    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
        val args = config.command
        if (args.first() == "ssh") {
            val publishing = "publish" in Json.parseToJsonElement(checkNotNull(config.standardInput)).jsonObject
            if (publishing) pushes++ else reads++
            val script = args.last()
            val destination = "remotes.decode(\"ascii\").strip()"
            check(destination in script && "git_env.update(" in script)
            val redirected =
                script
                    .replace(destination, "os.path.join(os.path.dirname(root), \"peer.git\")")
                    .replace("git_env.update(", "git_env.update(GIT_ALLOW_PROTOCOL=\"file\", ")
            val reply = host.executeRaw(config.copy(command = args.dropLast(1) + redirected))
            if (publishing && reply.getOrThrow().stdout.contains("\"repository\"")) published = plan.target.head
            return reply
        }
        check(args.first() == "gh")
        check(config.environment["GH_PROMPT_DISABLED"] == "1")
        val response =
            when {
                args[1] == "pr" -> {
                    check(args.last() == "github.com/$REPO" && args.any { "latestReviews" in it })
                    if (args[2] == "list") {
                        check(plan.publicationBranch in args)
                        Json.encodeToString(listOfNotNull(pull))
                    } else {
                        check(args[2] == "view" && args[3] == "47")
                        Json.encodeToString(checkNotNull(pull))
                    }
                }

                "repos/$REPO" in args -> {
                    """{"default_branch":"main"}"""
                }

                "repos/$REPO/git/matching-refs/heads/main" in args -> {
                    if (base == null) "[]" else """[{"ref":"refs/heads/main","object":{"sha":"$base"}}]"""
                }

                "repos/$REPO/git/matching-refs/heads/${plan.publicationBranch}" in args -> {
                    val ref = "refs/heads/${plan.publicationBranch}"
                    if (published != null) """[{"ref":"$ref","object":{"sha":"$published"}}]""" else "[]"
                }

                "repos/$REPO/pulls" in args -> {
                    check("POST" in args && args.takeLast(2) == listOf("--input", "-"))
                    check(published == plan.target.head)
                    posts += checkNotNull(config.standardInput)
                    pull = sample()
                    if (loseReply) return Result.success(ProcessResult(1, "", "private failure"))
                    """{"number":47,"draft":true,"head":{"sha":"$published"},"base":{"ref":"main"},""" +
                        """"html_url":"https://github.com/$REPO/pull/47"}"""
                }

                else -> {
                    error("Unexpected GitHub request")
                }
            }
        return Result.success(ProcessResult(0, response, ""))
    }
}

private suspend fun ExplorerFixture.publication(
    scope: CoroutineScope,
    commands: PublicationFixture,
    journal: TaskJournal = planJournal(),
    trusted: Boolean = true,
): DashboardModel {
    val verifier = MergeVerifier(commands, { testChecks() }) { trusted }
    val model =
        DashboardModel(copies, scope, journal = journal, verifier = verifier, pulls = IntegrationPulls(commands)) {
            error("Unexpected open")
        }
    model.load(local.path)
    model.dispatch(JournalIntent.History(TaskFilters()))
    model.dispatch(PlanIntent.History(true))
    return model
}

private suspend fun DashboardModel.pullStep(intent: IntegrationPullIntent): IntegrationPull {
    dispatch(intent)
    return checkNotNull(state.first { it.pull?.busy == false }.pull)
}

private suspend fun DashboardModel.review(id: String): IntegrationPull {
    val opened = pullStep(IntegrationPullIntent.Open(id))
    assertNull(opened.error)
    val draft = PullAction.Create("main", "Checkout changes", "line one\nline two")
    pullStep(IntegrationPullIntent.Edit(draft))
    return pullStep(IntegrationPullIntent.Review).also { assertTrue(it.reviewing) }
}

class IntegrationPullTest {
    @Test
    fun createsOnlyTheReviewedDraftAndTracksItsChecksAndReviewsAfterRestart() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            val commands = PublicationFixture(plan)
            val journal = planJournal()
            coroutineScope {
                val model = publication(this, commands, journal)
                val discarded = model.review(plan.id)
                model.pullStep(IntegrationPullIntent.Back)
                val approved = model.pullStep(IntegrationPullIntent.Review)
                model.pullStep(IntegrationPullIntent.Confirm(discarded))
                assertEquals(0, commands.pushes)
                val created = model.pullStep(IntegrationPullIntent.Confirm(approved))
                assertNull(created.error)
                assertEquals(CiStatus.RUNNING, created.report?.pull?.ci)
                model.pullStep(IntegrationPullIntent.Confirm(approved))
            }
            assertEquals(1, commands.pushes)
            val payload = Json.parseToJsonElement(commands.posts.single()).jsonObject
            assertEquals("true", payload.getValue("draft").jsonPrimitive.content)
            assertEquals(plan.publicationBranch, payload.getValue("head").jsonPrimitive.content)
            assertEquals("line one\nline two", payload.getValue("body").jsonPrimitive.content)
            assertEquals(setOf("title", "body", "head", "base", "draft"), payload.keys)
            val bare = root.resolve("peer.git")
            assertEquals(
                plan.target.head,
                fixtureGit("-C", bare.path, "rev-parse", "refs/heads/${plan.publicationBranch}").trim(),
            )
            assertEquals(1, fixtureGit("-C", bare.path, "show-ref").trim().lines().size)
            assertTrue("line one" !in root.resolve("tasks/history.json").readText())
            val reads = commands.reads
            commands.pull =
                commands.sample().copy(
                    isDraft = false,
                    reviewDecision = "APPROVED",
                    latestReviews = listOf(GitHubReview(PullAuthor("morgan"), "APPROVED")),
                    statusCheckRollup = listOf(PullCheck("Build", conclusion = "SUCCESS")),
                )
            val reopened = publication(scope, commands)
            val linked = reopened.pullStep(IntegrationPullIntent.Open(plan.id))
            assertEquals(47, linked.plan.pull?.number)
            assertEquals(CiStatus.PASSED, linked.report?.pull?.ci)
            assertEquals("APPROVED", linked.report?.pull?.reviewDecision)
            assertEquals(reads, commands.reads)
            commands.pull = commands.sample().copy(headRefOid = "a".repeat(40))
            assertFalse(assertNotNull(reopened.pullStep(IntegrationPullIntent.Refresh).report).current)
            commands.pull = commands.sample().copy(isCrossRepository = true)
            assertNotNull(reopened.pullStep(IntegrationPullIntent.Refresh).error)
            assertEquals(1, commands.posts.size)
        }

    @Test
    fun changedTargetOrOriginAndAnUntrustedProjectPreventPublication() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            val commands = PublicationFixture(plan)
            val denied = publication(scope, commands, trusted = false)
            assertNotNull(denied.pullStep(IntegrationPullIntent.Open(plan.id)).error)
            assertEquals(0, commands.reads)
            val model = publication(scope, commands)
            val view = model.review(plan.id)
            fixtureGit("remote", "set-url", "origin", "https://github.com/other/shop.git")
            val blocked = model.pullStep(IntegrationPullIntent.Confirm(view))
            assertTrue("changed" in assertNotNull(blocked.error))
            fixtureGit("remote", "set-url", "origin", "https://github.com/$REPO.git")
            val retry = model.pullStep(IntegrationPullIntent.Refresh)
            assertNull(retry.error)
            val review = model.pullStep(IntegrationPullIntent.Review)
            commitRevision("later.txt", "moved", "Move target")
            assertNotNull(model.pullStep(IntegrationPullIntent.Confirm(review)).error)
            assertEquals(0, commands.pushes)
            assertTrue(commands.posts.isEmpty())
        }

    @Test
    fun invalidBasesDirtyTreesAndChangedPublicationBranchesBlockBothWrites() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            val commands = PublicationFixture(plan)
            val model = publication(scope, commands)
            val opened = model.pullStep(IntegrationPullIntent.Open(plan.id))
            for (name in listOf("bad..branch", plan.publicationBranch, "")) {
                model.pullStep(IntegrationPullIntent.Edit(opened.draft.copy(base = name)))
                assertFalse(model.pullStep(IntegrationPullIntent.Review).reviewing)
            }
            model.pullStep(IntegrationPullIntent.Edit(opened.draft))
            for (base in listOf(null, plan.target.head)) {
                commands.base = base
                val view = model.pullStep(IntegrationPullIntent.Review)
                assertNotNull(model.pullStep(IntegrationPullIntent.Confirm(view)).error)
                model.pullStep(IntegrationPullIntent.Refresh)
            }
            commands.base = "c".repeat(40)
            val view = model.pullStep(IntegrationPullIntent.Review)
            val dirty = remote.resolve("draft.txt")
            dirty.writeText("working")
            assertNotNull(model.pullStep(IntegrationPullIntent.Confirm(view)).error)
            assertTrue(dirty.delete())
            commands.published = "b".repeat(40)
            assertNotNull(model.pullStep(IntegrationPullIntent.Refresh).error)
            assertEquals(0, commands.pushes)
            assertTrue(commands.posts.isEmpty())
        }

    @Test
    fun lostReplyCanBeRecoveredWithoutAnotherPushOrPost() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            val commands = PublicationFixture(plan)
            commands.loseReply = true
            val model = publication(scope, commands)
            val review = model.review(plan.id)
            val lost = model.pullStep(IntegrationPullIntent.Confirm(review))
            assertTrue("unconfirmed" in assertNotNull(lost.error))
            assertFalse(lost.canReview)
            assertEquals(
                47,
                model
                    .pullStep(IntegrationPullIntent.Refresh)
                    .report
                    ?.pull
                    ?.number,
            )
            assertEquals(1, commands.pushes)
            assertEquals(1, commands.posts.size)
        }

    @Test
    fun aBranchCreatedDuringReviewCannotBeOverwrittenEvenWhenFastForwardable() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            val commands = PublicationFixture(plan)
            val model = publication(scope, commands)
            val review = model.review(plan.id)
            val peer = root.resolve("peer.git")
            val ref = "refs/heads/${plan.publicationBranch}"
            fixtureGit("push", "--", peer.path, "HEAD~1:$ref")
            val expected = fixtureGit("-C", peer.path, "rev-parse", ref)
            assertNotNull(model.pullStep(IntegrationPullIntent.Confirm(review)).error)
            assertEquals(expected, fixtureGit("-C", peer.path, "rev-parse", ref))
            assertTrue(commands.posts.isEmpty())
        }

    @Test
    fun onlyACompleteVerifiedTipCanPublishAndAnExistingMatchingBranchIsReused() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            assertFalse(plan.copy(uncertain = true).verified)
            assertFalse(plan.copy(receipts = emptyList()).verified)
            assertFalse(plan.copy(completed = 1).verified)
            assertFalse(plan.copy(target = plan.target.copy(head = "b".repeat(40))).verified)
            val commands = PublicationFixture(plan)
            commands.published = plan.target.head
            val model = publication(scope, commands)
            val view = model.review(plan.id)
            assertTrue(view.published)
            assertNull(model.pullStep(IntegrationPullIntent.Confirm(view)).error)
            assertEquals(0, commands.pushes)
            assertEquals(1, commands.posts.size)
        }
}
