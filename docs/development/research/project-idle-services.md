# What still runs in an idle project?

**The project watcher now skips installed packages inside nested Python
virtual environments.** On macOS, the median heap cost of keeping a C#
solution open beside 2,048 dependency files fell from 727 to about 272 KiB.
Project startup also defers the list of closed agent worktrees until the
Agent window is visible. The IDE searches for agent executables and reads
database profiles independently, when each feature is first used.

## How project watching works

The [project file observer](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectFileObserver.kt)
watches the project directory even when the user selects a specific solution.
The [JVM project watcher](../../../core/platform/src/jvmMain/kotlin/su/kidoz/jetaprog/platform/filesystem/DirectoryWatcher.kt)
recognizes a nested `.venv` by name and other environments by `pyvenv.cfg`.
An ordinary source folder named `venv` retains full coverage. Adding or removing
the marker changes the coverage while the project stays open.

The watcher tracks the environment directory, `pyvenv.cfg`, `bin/python` and
`Scripts/python.exe`. The session can refresh existing Python tools or open
Python documents when these change. Opening a file under the environment adds
watches along its path, so edits to neighboring packages stay quiet. Closing
the last tab using that path releases the extra watches. Selecting an
environment as the project root keeps ordinary project coverage.

This filter applies to project sessions and agent worktrees. It leaves
[shared exclusions](../../../core/platform/src/commonMain/kotlin/su/kidoz/jetaprog/platform/filesystem/ScanExclusions.kt),
file search, direct directory watches and plugin subscriptions unchanged.
[Plugin discovery](../../../plugins/runtime/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/runtime/services/WorkspaceServiceImpl.kt)
has its own filters for `.venv`, `venv`, `.tox`, `.nox` and `__pycache__`.

## Results with the project watcher

Both platforms ran the same six fixtures, with one warmup and six measured
rounds per fixture. The table shows median open-minus-closed heap in KiB.
The last column compares the two fixtures within each run.

| Platform and watcher | C# solution alone | Beside `.venv` | Difference |
| --- | ---: | ---: | ---: |
| macOS, original | 269 | 727 | +458 |
| macOS, project watcher | 269 | 271.5 | +2.5 |
| Ubuntu 24.04 ARM64, project watcher | 264 | 266 | +2 |

On macOS, median idle CPU beside `.venv` fell from 1.30% to 0.24% of one
core. Opening times overlapped (26–46 ms originally and 17–89 ms with the
project watcher). Other builds were running. The Ubuntu run used local
Docker and Temurin 26.0.2.1. Linux CPU samples often rounded to zero.
The container was removed during a separate baseline build, so the Linux
comparison uses only the single-solution control. Windows remains unmeasured.

Across the 84 cycles with the project watcher, both startup checks found no
active plugins, optional features or external servers. All 84 weak references
cleared by the post-close sample.

## Why package writes triggered Git

In a separate profiling run, HotSpot class histograms showed **129 polling
watch keys and 2,182 cached directory entries** while the mixed folder was
open. The empty folder had one of each. The watcher was waiting for events
in a thread dump. The polling implementation and its resource costs depend
on the OS and JDK.

The watcher also triggers Git work. With a C# solution open and no editor
tabs, a separate local probe wrote one file under `node_modules`, one under
`.venv/lib/site-packages`, then edited `Program.cs`, waiting 3.4 seconds
after each write. Java Flight Recorder (JFR) recorded these child processes
with the original watcher.

| Change | Outside a repository | In a newly initialized repository |
| --- | --- | --- |
| New file in `node_modules` | None | None |
| New file in `.venv` | `git rev-parse --is-inside-work-tree` | `git status` |
| Edit to `Program.cs` | `git rev-parse --is-inside-work-tree` | `git status` |

Repeating the probe with the project watcher on macOS recorded **no child
processes for either dependency write**. The edit to `Program.cs` still
triggered the same Git command in each case. Each probe ran once per project
type. The observer debounces changes, so a burst can share one refresh.

### Isolated experiment

The experimental build changed only `JvmFileSystem.watch` in a disposable copy.
In `registerTree`, immediately after the traversal root check in `preVisitDirectory`,
it returned `FileVisitResult.SKIP_SUBTREE` for directories named `.venv`.
A fresh worker repeated the same 42 opens. This experiment preceded the project-specific implementation.

| Median for the C# solution beside `.venv` | Baseline | Experimental filter |
| --- | ---: | ---: |
| Open minus closed heap | 727 KiB | 269 KiB (269–270) |
| Idle CPU, one core | 1.30% | 0.16% (0.13–0.20%) |
| Opening time | 29.23 ms | 25.35 ms (21.54–45.20) |

Heap differences for the mixed folder and the `node_modules` control remained
within 1 KiB of their original medians. Opening times overlapped substantially.
The experiment supports a change to idle file watching. It gives little
evidence of an improvement in opening time.

### Verifying project coverage

The [watcher tests](../../../core/platform/src/jvmTest/kotlin/su/kidoz/jetaprog/platform/filesystem/ProjectWatchTest.kt)
use real filesystem events to check environment replacement, interpreter
paths, marker changes, sibling sources, explicit tabs and project roots.

```sh
./gradlew :core:platform:jvmTest --tests '*ProjectWatchTest' --tests '*JvmFileSystemWatchTest'
```

## Git detection and agent worktrees

In the original JFR trace, each of 16 opens outside a Git repository ran
both `git rev-parse --is-inside-work-tree` and `git rev-parse --show-toplevel`.
The first command came from [Git status](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/GitViewModel.kt).
The second came from [agent session restoration](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentSessionHost.kt),
which looked for closed worktrees on every project open.

The [Agent window](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt)
now requests this list when visible, after saved tabs have been restored and
Git has confirmed the repository. Ordinary status updates leave the list alone.
Reopening the window requests a fresh list. If the project becomes a repository
after opening, a Git refresh makes the list available. The [worktree launcher](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/GitAgentWorktreeLauncher.kt)
runs `git worktree list` directly in the project directory, including for projects
nested inside a checkout.

[Saved checkouts](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/AgentCheckoutStore.kt)
still reopen during startup. One restore reads the project root, common Git
directory and worktree listing once for all saved tabs. Each target must
still be registered and point to the same common Git directory. A later
restore reads Git again to pick up removed worktrees or changed branches.

The same macOS JFR probe used for the watcher audit opened a C# solution
with no saved tabs and the Agent window hidden. It recorded the following
startup calls in one trial per case before and after the change.

| Location | Original Git calls | Revised Git calls | Remaining commands |
| --- | ---: | ---: | --- |
| Outside a repository | 2 | 1 | `rev-parse --is-inside-work-tree` |
| Newly initialized repository | 5 | 3 | `status`, `branch`, `log` |

The source edit still triggered a refresh in both locations. These are
process counts. The probe did not measure a startup time improvement.

## Agent executable discovery

The [agent model](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentSessionViewModel.kt)
reads saved preferences, drafts and the selected transcript during startup.
It can show the saved agent's name and pass the preference to a linked
checkout without searching the filesystem.

Opening either [Agent view](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/agent/AgentSurface.kt)
or requesting a connection triggers the first [executable search](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/AgentDiscovery.kt).
One scan runs on the I/O dispatcher and supplies both the menu and the list
of installed agents. Each checkout caches its own result, including an empty
one. Opening the picker, selecting an agent or explicitly resuming a saved
chat checks for changes. Displaying a saved chat leaves its connection closed.

[AgentSwitchTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentSwitchTest.kt)
counts calls to a test catalog. A hidden session makes zero calls. A window
opening at the same time as the first prompt makes one. The C# startup
benchmark also checks that the agent menu and installed list remain empty.

## Database profiles

Opening a project with the database tools hidden and no active SQL tab
leaves `database-connections.json` unread. The [Database window, query results panel and SQL editor toolbar](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt)
request profiles when shown. Direct database commands and [SQL completion](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/database/SqlDatabaseCompletionProvider.kt)
can also request them. The first completion uses the saved dialect even if
the Database window has never opened. Suggestions use cached schema metadata
without opening a JDBC connection.

The [database model](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/database/DatabaseViewModel.kt)
serializes the read with profile edits. Concurrent requests share a successful
read, including an empty result. An explicit reload reads the file again.
If the initial read fails, a save stops before it can replace existing
profiles. The next request retries the read.

[DatabaseViewModelTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/database/DatabaseViewModelTest.kt)
checks read counts, cancellation, recovery and first-use dialect selection.
The startup benchmark checks that profile loading stays idle across project opens.

## Command palette

The [project session](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt)
creates its command palette when a shortcut, menu or other action opens it.
The main screen observes whether the model exists. Ordinary keystrokes check
only an existing model, and closing an unused project skips palette disposal.

The [palette](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/command/CommandPaletteViewModel.kt)
rebuilds its catalog from registered commands and plugin manifests each time
it opens. Closing the popup releases the catalog. The model stays available
until project shutdown so the [host](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/command/CommandPaletteHost.kt)
can report the result of a command that finishes later.

[SessionFeaturesTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/SessionFeaturesTest.kt)
covers ordinary keys, shortcut overrides, command removal and project shutdown.
The startup benchmark checks for an unused palette before and after each close.

## Terminal

The [project session](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt)
creates its terminal model on the first terminal action or when the Terminal
panel is displayed. Project shutdown checks whether the model exists before
disposing it. A session that never uses the terminal skips both steps.

Restoring the [Terminal panel](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/TerminalPanel.kt)
shows the empty panel without starting a shell. An explicit open request
starts a shell in the project directory if there are no tabs. Repeated open
requests reuse the active tab. **New Terminal** creates an additional tab.

Hiding the panel stops the UI from collecting output. The
[terminal model](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/TerminalViewModel.kt)
continues processing output so the terminal is up to date when reopened.
If the project closes during shell startup, the model receives the new
backend and disposes it before it can start collecting output.

The [panel test](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/ui/panels/TerminalTabBarUiTest.kt)
checks hidden output with a simulated shell. The [model tests](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/viewmodel/TerminalViewModelTest.kt)
cover repeated opens and shutdown during shell startup. The startup benchmark
checks that opening and closing an unused project leaves the model uninitialized.

## Find in Files

The [project session](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt)
reads search and replacement histories as part of workspace restoration.
Opening **Find in Files** creates the [search model](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/TextSearchViewModel.kt)
and restores both lists without running a search. The panel reuses that
model until project shutdown. If the panel stays closed, saving the workspace
preserves the histories on disk without creating the panel's searcher or replacer.

The [session test](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/SessionFeaturesTest.kt)
checks an unused session, an actual replacement and a subsequent reopen.
The startup benchmark checks that opening and closing an idle project
leaves the model uninitialized.

## Gradle task discovery

Opening the first Java, Kotlin or Groovy document in a Gradle workspace
requests the project model for classpaths and compiler settings. Reloading
that model also works with the Build panel closed. Neither operation runs
`gradlew tasks --all`. A command with a known task path can run directly.

The [Gradle tools](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/gradle/ProjectGradle.kt)
create the import coordinator and Build panel view model independently.
An editor import leaves the panel uninitialized. A direct call to the
execution service uses only the backend. Opening the panel or running a
build through it creates the view model. Idle unloading and project
shutdown release the backend and any active panel. The project retains
build history, favorites and the last sync result across idle unloading.

The Build panel requests the task list when it opens. Repeated requests
share an active discovery. Even an empty list survives idle unloading
until the project closes. Reopening retries a failed first discovery.
The refresh button requests fresh tasks and a model sync. All Gradle
operations still use the same project trust decision.

## Java language levels

The [session](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/build/java/SessionJavaLevels.kt)
exposes an empty snapshot until a Java document, the Java settings panel,
or a language-level lookup needs the build settings. Opening a mixed
folder or changing a build file alone leaves the Java index uninitialized.

The first request reads local Gradle and Maven hints and module settings.
It does not run a build. Editor lookups use the current snapshot while
the scan runs. Java validation, write approval and agent prompts wait for
the shared scan. A project-wide agent request uses detected Java sources
as a hint. An explicit Java path also works for a proposed file.

An earlier Gradle import can supply exact source-set settings when Java
analysis starts. A failed sync or a subsequent Gradle file change marks
these settings stale. Linked worktrees read their own build files and
never use the main checkout's imported model.

## Kotlin navigation and rename

[Find Usages](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/KotlinIndexNavigationService.kt)
and [Kotlin rename](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/refactoring/KotlinRenameService.kt)
share one project text searcher. The first request that needs a whole-word
scan creates it. A language server answer, a file outline or a rename
request without a Kotlin classpath skips that scan. Each query keeps its
own matches, result limit and cancellation state.

The editor and MCP create the Kotlin rename service on the first Kotlin
rename request. C# rename continues to use Roslyn. The
[session tests](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/SessionFeaturesTest.kt)
cover unsupported files and cross-file usage search without opening the
Find in Files panel.

## Kotlin quick fixes and auto-imports

The [project session](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt)
creates one [Kotlin quick-fix service](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/quickfix/KotlinQuickFixService.kt)
when a user first requests a quick fix or needs a local completion import
in a `.kt` or `.kts` file. Opening a file alone leaves the service idle.
When a language server supplies additional edits, the editor applies them
directly and skips the local import lookup.

The [session tests](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/SessionFeaturesTest.kt)
cover plain text, script imports, unused import removal and a completion
that imports a class declared in another Kotlin file.

## Workspace symbol extractors

The [symbol registry](../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/navigation/index/SymbolIndexer.kt)
matches file names and extensions before creating an extractor. Each project
session creates an extractor when it first indexes a matching file. Java,
Go, C#, SQL, Prolog and Just each have their own extractor. TypeScript and
JavaScript share one across all their extensions.

File watcher checks and skipped files leave the extractors idle. A file
outline can load just one language, while a workspace search loads the
languages it actually indexes.

When memory pressure evicts an idle workspace index, the session also
releases its cached extractors and their compiled regular expressions.
Active scans, edits and readers postpone eviction. The registry keeps the
file associations and factories, so the next file outline recreates only
that language's extractor. Extractors supplied as existing instances stay
registered because the registry has no factory to recreate them.

## Kotlin symbol index

A session creates one shared [Kotlin symbol index](../../../plugins/bundled/kotlin/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/kotlin/KotlinSymbolIndex.kt)
on first Kotlin use. A nonblank symbol search with a positive limit can
create it before a file opens if the project scan found Kotlin sources
and the higher-ranked workspace matches leave room for more results.
A selected C# solution ignores sibling Kotlin files. Explicitly requesting
a Kotlin file's outline makes its symbols searchable without scanning
the rest of that folder.

The memory monitor observes a file presence signal from session startup.
Direct writes by the embedded server update it immediately. Eviction
clears the symbols and scan history while preserving the shared index
for navigation, the plugin and the server.

## Index monitoring on demand

The [index monitor](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/IndexMemoryPressure.kt)
waits without a timer until the first file lookup, workspace scan or direct
write from the embedded Kotlin server. It samples heap usage every ten
seconds while either index is resident. Releasing the last index stops
the timer and resets the consecutive high sample count.

The [index tests](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/navigation/SessionIndexTest.kt)
use a virtual clock to check sampling across loads and releases, including
the idle grace period for files written directly by the Kotlin server.

## Kotlin semantic analysis

The empty-project baseline contained a Kotlin semantic analyzer and its empty
caches. The [project session](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt)
now shares a [lazy analyzer provider](../../../plugins/bundled/kotlin/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/kotlin/analysis/KotlinSemanticAnalyzerProvider.kt)
across diagnostics, member completion, navigation, rename and the embedded
server. The first semantic request for a file with a classpath creates the
analyzer. Each request checks that file's current module classpath, so
Gradle import can enable analysis without reopening the file.

While a module is waiting for import, navigation can use the symbol index
and text search. Rename still requires semantic resolution. Unloading the
Kotlin plugin clears existing compiler caches. Neither unloading nor project
shutdown creates an analyzer.

## Other work that starts without an editor tab

The [embedded MCP server](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/JetaProgApplication.kt)
starts by design so clients can connect before the first edit.

## Baseline measurements on 19 December 2026

The [opt-in benchmark](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/ProjectIdleBenchmark.kt)
runs in a headless desktop worker with real project sessions, MCP on an
ephemeral port, synthetic local files and no restored documents. Run it
from the repository root.

```sh
./gradlew :app:desktop:projectIdleBenchmark --console=plain
```

The table uses six measured rounds after one warmup per case. Each round
rotates the first project in the sequence. Values are medians, with observed
ranges for heap and CPU. The mixed tree has 128 directories containing 1,024
Python and 1,024 TypeScript files alongside the C# solution and two manifests.
The last two fixtures instead put the same files under a dependency directory.
They use a synthetic directory layout without installing any packages.

| Project opened | Open (ms) | Open minus closed heap (KiB) | Idle CPU (% of one core) |
| --- | ---: | ---: | ---: |
| Empty folder | 26.08 | 266.5 (263–267) | 0.13 (0.11–0.15) |
| Single C# solution | 28.19 | 269 (264–270) | 0.15 (0.13–0.40) |
| Mixed tree as folder | 74.61 | 720 (719–721) | 1.24 (0.96–4.17) |
| Same tree as solution | 70.52 | 720 (718–720) | 1.12 (0.96–1.34) |
| C# solution beside `.venv/lib/site-packages` | 29.23 | 727 (717–727) | 1.30 (1.02–1.55) |
| C# solution beside `node_modules` | 35.17 | 269 (264–269) | 0.16 (0.10–0.25) |

All 84 cycles across the two builds had zero active plugins, reported external
servers and loaded optional features at both checks. Each sample showed 233
file descriptors with the project open and 229 after close. The JVM cleared all
84 weak session references by the post-close sample. A short run cannot rule out
leaks in other objects or after prolonged use.

### Reading the results

Each `PROJECT_IDLE` line reports the time spent in `openProject` in microseconds.
After opening and again after closing, the test waits 500 ms, requests garbage
collection and waits 200 ms before sampling used heap and file descriptors.
For each pair, subtract `heap_closed_kib` from `heap_open_kib` before taking the
median. This estimates the change in whole-process JVM heap, including shared
caches. Native allocations and child process memory are outside the measurement.
The CPU sample covers the 1.5 seconds after the open heap reading. The interval
is too short to capture every periodic task. CPU time and Unix descriptor
counts may be unavailable on other platforms. GC and weak reference clearance
are observations, never release deadlines.

The isolated build used revision `6b85b0f3` with local benchmark changes on an
Apple M4 Max running macOS 27.3, Temurin 26.0.2 and Gradle 9.8.0. Other builds
were running. Timing variations warrant a quieter run before setting budgets.
The profiling run used `jcmd GC.class_histogram`, `Thread.print` and the JFR
`jdk.ProcessStart` event separately from the table. The headless benchmark
excludes window rendering, user profiles, language server workloads, trusted
builds and long-lived editing sessions.
