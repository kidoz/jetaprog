# Loading plugins and features per project or solution

Research and proposal · 18 December 2026 · Reviewed the working tree based on `1b1fb667`

**Keep file recognition available everywhere. Create a plugin only when a project
needs one of its features.** For a C# solution with no Python use, this means zero
Python plugin instances, tool view models, environment lookups, Python-specific
discovery passes or Python processes. Opening a helper script should still work
immediately. Closing the solution should release everything it started.

## Implemented behavior

[ProjectPlugins](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/ProjectPlugins.kt)
tracks workspace markers, open documents, settings and running commands. The
desktop registers manifests and factories for the 17 bundles. An explicit .NET
selection limits automatic activation to its model. Opening a folder uses a
shared scan with exclusions. Relevant file and selection changes refresh the
decision. Opening a file can always establish demand outside the selected model.

- Opening a C# solution leaves Python idle. Opening `Cargo.toml` also leaves it
  idle. Opening `pyproject.toml` enables local metadata features. In folder mode,
  recognized root files can trigger Python run configuration discovery.
- Opening a Python source file requests language support. Late servers receive
  the current text of still-open documents, including unsaved edits. Python
  tools resolve an environment on source focus or explicit request.
- By default, unused plugins release their instances and providers after 30 seconds.
  Reopening a file cancels the timer. Active dependencies and running commands
  delay release. Disabling Python Language Support also disables its metadata
  plugin. Settings apply to open sessions. Project shutdown skips the timer.

Bundled classes stay on the desktop classpath.

### Python environments in a mixed solution

[PythonServers](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/python/PythonServers.kt)
uses the same project and interpreter resolver as Python tools. Open Python
files determine which roots need editor servers. For example, opening
`api/main.py` and `jobs/main.py` with separate project manifests or virtual
environments starts two Pyright processes. Each receives its own working
directory, workspace URI and interpreter. If Pyright cannot start for a
project, JetaProg tries pylsp for that project.

- Files with the same owning root share a process. Members of a detected uv
  workspace share their workspace environment. A standalone file with no
  project markers falls back to the open workspace.
- Each server receives only its assigned open buffers. Moving a document to
  another owner sends its current text, including unsaved edits. Editor
  requests and diagnostics follow that assignment. Workspace symbol searches
  still query all running servers.
- Changing the interpreter restarts the affected server. Switching focus
  between files leaves the other environments alone. The Python tools panel
  follows the focused file.
- Closing the last tab for one root starts that server’s idle timeout. Reopening
  a file before expiry reuses the process. **Settings → Plugins** lists the
  server name, owning root, PID and available CPU time for each process.

### JavaScript and TypeScript in a mixed solution

Opening a folder with frontend sources, a C# solution containing a web app,
or a JSON manifest leaves the JavaScript and TypeScript plugin inactive.
JSON editing and Node run configuration discovery remain available.
Opening or restoring a JavaScript or TypeScript source tab activates the
plugin. This includes JSX, TSX, CommonJS and ECMAScript modules.

[ProjectLanguageServers](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/ProjectLanguageServers.kt)
manages Python, frontend, Rust, Go, clangd, Vala, Java and Kotlin servers.
It tracks open files by project,
routes unsaved buffers and starts an independent idle timer when the last
source tab for a root closes. The **Plugins and Python tools** timeout in
**Settings → Performance** applies to all of them. **Settings → Plugins** shows the
project path, PID and available CPU time for each server.

For each open frontend source, JetaProg walks up to the nearest directory
with `tsconfig.json`, `jsconfig.json` or `package.json`, stopping at the
workspace root. Without a marker, the workspace is the fallback. Files
outside the workspace use their containing directory. Creating or removing
a marker triggers a new ownership check for open sources.

JavaScript and TypeScript share one `typescript-language-server` process
per root. JSX and TSX buffers use their React language IDs on the wire.
Prettier receives the actual file path and the owning working directory,
so per-package settings and file overrides apply even to unsaved changes.
The IDE uses the configured launcher commands and does not install tools
or package dependencies when a project opens.

### Rust projects and Cargo workspaces

Opening a folder, solution, `Cargo.toml` or `Cargo.lock` leaves Rust support
inactive. The command palette lists the eight Cargo commands before activation.
Running one loads the plugin without starting `rust-analyzer`. A Rust source,
manifest or lockfile selects its nearest Cargo project within the open folder.
With another tab focused, commands use the folder's own manifest if present.

[Rust server management](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/RustRoot.kt)
starts an analyzer when a Rust source tab opens or is restored. For a nested
package, `cargo locate-project --workspace --offline` identifies its workspace.
Open files in the same package reuse that lookup. A change to `Cargo.toml`
refreshes ownership. If Cargo is unavailable or returns a manifest outside
the open folder, the package directory is the fallback. Sources without a
manifest use the open folder, or their containing directory if outside it.

Workspace members share one analyzer. Independent and excluded packages use
separate processes. Closing the last Rust source for one workspace starts
its idle timer even when a Cargo manifest remains open. Project close stops
all analyzers immediately.

### Go modules and workspaces

Go source files on disk and open `go.mod`, `go.work` or `go.sum` tabs leave
the plugin inactive. The command palette lists all 13 Go commands. Running
one activates the plugin without starting `gopls`. Opening or restoring a
`.go` tab requests a server. Closing the last source for a root starts its
idle timer even if its manifest stays open.

The desktop tries `gopls` on PATH first. If that fails, it checks the install
directory selected by `GOBIN`, the first `GOPATH` entry’s `bin` directory,
or `~/go/bin` when neither variable is set. This lookup runs on first use.

[GoRoots](../../../plugins/bundled/go/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/go/GoRoots.kt)
walks up from the file to the nearest `go.mod` and `go.work`, stopping at the
open folder. Modules listed in the workspace’s `use` directives share one
[Go server](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/GoServers.kt).
An unlisted module gets its own server with `GOWORK=off`. Changes to `go.mod`
and `go.work` refresh the assignment of open files. The resolver respects
`GOWORK=off` and explicit workspace paths inside the open folder.

Module commands use the active Go file’s module. `go work sync` runs from the
owning workspace. With another type of file focused, commands look for a
manifest at the open folder’s root. Formatting passes the source path and
workspace selection to `goimports` and falls back to `gofmt`.

### C and C++ projects with clangd

Opening a folder, a solution or a build file leaves C and C++ inactive.
The command palette lists six commands for each enabled language. Commands
can configure, build, test, clean, install or write a local `.clangd` file
without starting a server. Select a source, header, build script or
compilation database to target its project in a mixed folder.

Opening or restoring a C or C++ source, header or module unit activates its
language plugin. [ClangdServers](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/ClangdServers.kt)
shares one process across both languages in each project. Disabling C leaves
the C++ buffers in that process active, and vice versa. Each project has
its own idle timer. A build tab can stay open after the server exits.
Formatting uses the file’s actual path so nested `.clang-format` styles apply.

[CFamilyProject](../../../plugins/bundled/cfamily/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/cfamily/CFamilyProject.kt)
looks for `compile_commands.json` in each ancestor’s `build`, `builddir` and
source directory, stopping at the open folder. Meson projects prefer
`builddir`. A nested CMake or Meson `project()` declaration starts a separate
project even before configuration. Subdirectories with only target definitions
can use the parent’s database. Without a database or project declaration,
the nearest build script, `compile_flags.txt` or `.clangd` sets the root,
with the open folder as the fallback.

IDE build commands recheck the database location, including generated folders
excluded from file watching. A changed location restarts the affected server.
For a database generated externally in an unwatched build folder, reopen the
source or run an IDE build command to refresh discovery.

### Vala and Meson projects

Opening a folder or a `meson.build` file leaves both **Vala Language Support**
and **Meson Build Support** idle. Their switches in **Settings → Plugins** work
independently. Meson activates when you run setup, compile, test, clean or
install. The existing `vala.build` and `vala.test` commands are Meson aliases.
All seven commands work with Vala language support disabled. Integrations
that used the former `ValaPlugin.mesonRunner` or `ValaPlugin.mesonProject`
properties can dispatch commands through the command service or resolve
the build with `MesonProjects.resolve(workspace, path)`.

[MesonProjects](../../../plugins/bundled/meson/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/meson/MesonProjects.kt)
walks from the active file toward the open folder. A nested `project()`
declaration owns its sources, while `subdir()` build scripts share their
parent project. With no active file, commands check the workspace root.
New builds use `builddir`. A project already configured in `build` keeps
that directory unless both directories are configured.

Opening or restoring a `.vala` or `.vapi` tab starts one `vala-language-server`
per project, with `vls` as a fallback. Files without a Meson project use the
open folder, and external files use their containing directory. Changing a
`meson.build` file refreshes ownership. Each server can exit after its last
source or binding closes, even with a build script still open.

Once idle release starts, the LSP client waits up to two seconds for a
shutdown reply before sending exit and closing the transport. This limit
applies to all managed language servers. Editor requests retain their
normal timeout. Vala Language Server 0.48.7 cancels its own shutdown reply,
so it can use the full two seconds.

### Java and Kotlin in mixed workspaces

Java and Kotlin editor plugins activate on open or restored documents.
Finding Java sources, Kotlin scripts, Maven or Gradle files on disk leaves
both plugins idle. Java language levels remain available to build tools,
ACP and MCP. A workspace symbol search can still request the Kotlin index
before the first Kotlin document opens. Editing a Kotlin script, including
`build.gradle.kts`, counts as Kotlin editing.

[JvmServers](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/JvmServers.kt)
walks up from a source to the nearest Maven project or Gradle settings
directory. Gradle modules under the same settings share a root. Without
settings, the nearest Gradle build script supplies the root. Standalone
sources use the open workspace, or their containing directory outside it.

Each root gets a separate Eclipse JDT LS process for Java and an optional
`kotlin-language-server` process for Kotlin. Set `JETAPROG_KOTLIN_LSP` to
choose a Kotlin executable. Closing the last tab for a language in a root
starts that process’s idle timer. Kotlin’s embedded server is shared across
the session. Kotlin plugin unloading removes the factory, shuts down the
embedded server and clears compiler caches. Re-enabling Kotlin sends the
current text of open buffers to the new servers.

Spring Boot configuration completion and hover require both a matching
dependency and an open `application*.properties`, `application*.yml` or
`application*.yaml` file. They work with Java editing disabled. Kotlin
Multiplatform discovers targets when a command runs. Its
`kotlin.mpp.targets.list`, `kotlin.mpp.compile` and `kotlin.mpp.test` commands
work with Kotlin editing disabled. Listing targets reads the build scripts
and source directories without running Gradle.

### Justfiles and recipe commands

A workspace can contain `Justfile`, `.justfile` and `*.just` files without
activating the Just plugin. All five commands appear in the command palette.
Running a command activates its handlers. Completion, hover, navigation,
linting and formatting register when the first Just document opens. The
plugin follows the workspace idle timeout once no Just tabs or commands
need it.

Recipe commands look for the nearest Justfile starting in the active file’s
directory and stop at the workspace root. With no file open, they check the
workspace root directly. **Create Justfile** opens an existing root file,
including a hidden or capitalized one. Only the interactive recipe picker
needs to parse the recipe graph before running a command. Editing works
without `just` installed, except for formatting.

### .NET solutions, commands and C# editing

Opening a solution populates the solution tree, project membership and
startup candidates without activating the .NET plugin. Folder mode performs
the same read-only discovery when it finds a .NET entry. The editor can
recognize C# and MSBuild files and offer MSBuild completion using that
model. Restored C# tabs count as open documents.

The command palette offers restore, build, run, test, publish, pack and
SDK information before activation. A C# tab, a .NET command or a dependent
plugin can activate .NET. A CLI command creates its runner on first use.
The command handlers read the current selection so a change of startup
project takes effect without a restart.

[RoslynDocuments](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/RoslynDocuments.kt)
starts Roslyn only when the user has trusted MSBuild evaluation and a C#
file in the evaluated build is open. Linked sources count even when they
live outside the solution directory. Other open C# files stay outside
that server. A build command or a sync with no matching document leaves
Roslyn idle. Switching solutions releases the previous server. Closing
the last matching tab starts the idle timer even if another .NET feature
keeps the plugin active.

### Entity Framework Core commands

Opening a solution that references EF Core leaves both .NET and Entity
Framework inactive until needed. The command palette offers six EF commands for
migrations, database updates and DbContext inspection. Running one activates
the plugin. Each invocation checks the current .NET model before creating a
CLI runner or starting `dotnet ef`. No separate EF package search runs during
project discovery.

The startup project and framework take priority. Without a startup selection,
the command requires a single EF target in the selected solution or project.
The target must reference `Microsoft.EntityFrameworkCore` or one of its
subpackages. An ambiguous selection, missing reference or stale model stops
the command before it runs. Select the intended project and framework or
refresh the .NET model, then retry.

After the last command completes, the plugin follows the workspace idle
timeout. Its commands remain available after release. Disabling either
Entity Framework Core Support or .NET Language Support hides them.

### DotProlog project commands

Opening a `.pl` source or `.dpli` contract uses the editor’s built-in language
recognition, syntax highlighting and symbol extraction. A `.dplproj` file
uses the built-in MSBuild support. DotProlog stays
idle until you choose **List Projects**, **Build Project**, **Run Project**
or **Test Project** in the command palette.

**List Projects** uses the current .NET model and reads candidate project
files without launching the CLI. A selected solution limits the search to
its members. If a folder has no selected entry, the command checks its
discovered `.dplproj` files. Build, run and test use the configured .NET
toolchain and target a single project. They prefer a matching startup project
and otherwise require a single candidate. A command can also supply the
project’s workspace-relative or absolute path. An unknown path or a changing
selection stops execution.

An open Prolog tab does not keep the commands loaded. After idle release,
all four commands can activate the plugin again. Disabling DotProlog or its
.NET dependency removes the commands and leaves basic editing available.

## Configure automatic unloading

Open **Settings → Performance**. Choose **Workspace** to change one project or
solution. Each setting inherits from **User** and then **IDE** unless overridden.
Choose **Inherit** to remove an override. **Apply** updates the open project.
A changed timeout starts a fresh interval for an idle tool or plugin. Changing
one tool’s timeout leaves the other timers alone.

| Setting | Default | Effect |
| --- | --- | --- |
| Plugins and Python tools | 30 seconds | Release unused providers and Python tools. |
| NuGet and Test Explorer | 2 minutes each | Release each hidden tool after its work finishes. |
| Gradle and Debugger | 5 minutes each | Release each hidden tool after its work finishes. |
| Index idle time | 1 minute | Allow each unused symbol index to be released under heap pressure. |
| Heap usage threshold | 80% | Require two high samples ten seconds apart. The selectable range is 50% to 95%. |

Choose **Never** on a timeout to retain that feature after its first use.
Turn off **Automatic unloading** to suspend all these timers and the index
pressure monitor. Both options preserve on-demand startup. A C# solution
still leaves Python unloaded until needed. Explicit plugin disabling and
project shutdown still release resources.

In the JSON settings file, the `performance` object accepts `pluginIdleSeconds`
from 0 to 3600 and the other idle delays in minutes from 0 to 60. Zero means
**Never**. Out-of-range numbers fall back to the built-in value for that field.

## Inspect a running project

Open **Settings → Plugins** in the project window. The summary shows active
bundles and heap used by the whole IDE. Each plugin row shows its live state,
the current reason for keeping it active, and elapsed activation time, including
provider startup. The checkbox controls whether the plugin may run. An enabled
plugin can be inactive. Python and its metadata provider share a checkbox and
have separate status lines. Settings edits affect live status once applied.

The panel samples external language servers once per second while visible.
Each entry shows the process ID and, when available, CPU time accumulated by
that process since it started. An active plugin can provide local features
even if no external server is running. The panel omits embedded servers and
does not attribute shared JVM heap to individual plugins.

The [idle project audit](project-idle-services.md) covers work outside this
panel, including file watching, Git checks, agent discovery and profile reads.

## Feature activation within a project

The project window can display idle state without constructing each tool.
In **Settings → Plugins**, the loaded features line appears once one of the
following features has started. The feature list is sampled once per second
while the panel is open. A loaded tool can be idle. Its presence does not mean
a build or debug adapter is running.

| Feature | First use |
| --- | --- |
| Debugger | Opening a debug panel, changing a breakpoint, or launching a debug target. Existing debugger preferences also restore the model so saved breakpoints appear in the gutter. |
| Workspace index | A project-wide symbol lookup or navigation fallback that needs the index. File structure and file-scoped queries can read individual files. |
| Kotlin index | A Kotlin project symbol lookup when the workspace scan found Kotlin sources or scripts. |
| Gradle | A build or sync request, opening the Build panel in a Gradle workspace, or opening a Java, Kotlin or Groovy document in that workspace. Import and task discovery retain the existing trust check. |
| NuGet and Test Explorer | Opening the corresponding tool. Selecting a solution does not open either one. |
| Python tools | Focusing a Python source file or explicitly requesting the tools. |

Folder detection still reads workspace markers and Java compatibility metadata.
An explicit .NET entry loads its solution model immediately. Folder mode starts
.NET discovery only after the shared scan encounters a project or solution.
Build and debug status requests through MCP can read idle state.

The first project search waits for the relevant scans. Concurrent searches
share each scan, and canceling a query leaves the scan available to other
callers. Subsequent file events maintain the populated indexes while they
are loaded. Symbol indexes have a separate idle policy from plugins.

### Symbol indexes under memory pressure

[The pressure monitor](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/IndexMemoryPressure.kt)
checks JVM heap usage every ten seconds while the project has cached symbols.
By default, two samples in a row at or above 80% of maximum heap trigger a check
for idle indexes. These initial thresholds leave room for short allocation
spikes. The monitor never requests garbage collection.

The workspace and Kotlin indexes qualify independently after one minute
without a lookup. Scans, active readers and file updates prevent eviction.
The next high sample retries busy indexes. Each release drops symbol tables,
file caches and the completed scan. Full indexes disappear from the loaded
features list in **Settings → Plugins**. The editor keeps open documents and
the Kotlin semantic analyzer separate from these tables.

The first lookup after release may take longer. A file-scoped lookup reads
only the requested file. Concurrent project queries share a new scan of the
current files, including changes made while the index was unloaded.

#### Local heap measurement

A temporary JVM test on 18 December 2026 populated 50,000 workspace symbols
directly in memory across 1,000 paths and parsed 10,000 Kotlin classes from
100 local files. It requested garbage collection before both heap readings,
waited 180 ms each time, and forced both eligible indexes to release their
tables between readings. It checked the counts after every rebuild and
verified that both indexes returned zero symbols after release.

After one warmup, the three paired measurements showed about 21.8 MiB less
used heap. Rebuilding took 61, 42 and 46 ms. This measures the synthetic
tables only. A real workspace also incurs file traversal and symbol extraction
costs. The pressure thresholds are provisional. The regression tests below
simulate the pressure signal and time without forcing garbage collection.

### Gradle and the debugger

By default both tools unload after **five minutes** hidden and idle. Reopening cancels
the countdown. Reading status in Settings or through MCP leaves the timer alone.

- [ProjectGradle](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/gradle/ProjectGradle.kt)
  keeps the tools loaded during approval, task discovery, sync, builds and
  report collection, including work started by a run configuration. Expiry
  releases the panel model, import coordinator and execution backend. The
  project keeps its trust decision, imported model, task list, favorites,
  output and test results. Reopening the panel does not repeat the import.
- The debugger stays loaded during startup, attachment, preference changes,
  and every running or paused session. The Debug sidebar, Debugger tab and
  Breakpoints dialog also keep it open. Expiry disposes the debugger service
  and its view model. The editor keeps the breakpoints, mute setting, watches,
  exception filters and inline value preference. Reopening starts with those
  settings and clears transient inspection data from the previous adapter.

### NuGet and Test Explorer

[FeatureLifecycleManager](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/FeatureLifecycleManager.kt)
by default releases each view model and its subscriptions after **two minutes** hidden
and idle. Closing the NuGet dialog cancels a search. Package changes must
finish before the dialog can close. Switching away from Test Explorer leaves
discovery, test runs and debugging active. Once work finishes, a hidden tool
gets the full idle interval. Reopening cancels the timer and reuses the tool.
**Settings → Plugins** shows each loaded tool as open, running or idle.
Unloaded tools disappear from the list.

Reopening after expiry creates a new view model. NuGet remembers the project,
search term and prerelease filter for the same solution. Search results and
pending approvals are discarded. Test Explorer retains its immutable results,
filters and scope in project memory so failed tests can be rerun. It drops
results for removed targets and resets on a different solution. Closing the
project releases both tools and their saved state immediately.

```sh
./gradlew :app:desktop:jvmTest --tests '*SessionFeaturesTest' --tests '*SessionIndexTest'
./gradlew :app:desktop:jvmTest --tests '*NuGetViewModelTest' --tests '*TestExplorerViewModelTest'
./gradlew :app:desktop:jvmTest --tests '*BuildDebugLifecycleTest' --tests '*PerformanceSettingsTest'
./gradlew :app:desktop:uiTest --tests '*PerformancePanelUiTest'
./gradlew :core:settings:jvmTest
```

## Continuous integration

The [Plugin isolation workflow](../../../.github/workflows/plugin-isolation.yml)
runs on pull requests and pushes to `main`. You can also run it manually from
GitHub Actions. Its Gradle step runs the plugin runtime tests, desktop plugin
tests, Python server routing and session feature tests, then both startup
benchmarks. It uses JDK 26 and requires no separately installed language servers.

The check fails on unexpected activation, incorrect document ownership or
failure to release idle plugins. Elapsed time, heap and CPU samples are
diagnostic only. The live server tests below remain separate. On failure,
open the failed Gradle task in the log or download `plugin-isolation-reports`
for the available HTML and JUnit XML reports. Reports expire after seven days.

## Reproduce the measurements

Run these optional tasks separately from other builds for less timing noise.

```sh
./gradlew :app:desktop:pluginBenchmark --console=plain
./gradlew :app:desktop:mixedPluginBenchmark --console=plain
./gradlew :app:desktop:projectIdleBenchmark --console=plain
./gradlew :app:desktop:pluginServerTest --console=plain
./gradlew :app:desktop:frontendServerTest --console=plain
./gradlew :app:desktop:rustServerTest --console=plain
./gradlew :app:desktop:goServerTest --console=plain
./gradlew :app:desktop:clangdTest --console=plain
./gradlew :app:desktop:valaServerTest --console=plain
./gradlew :app:desktop:jvmServerTest --console=plain
./gradlew :app:desktop:justTest --console=plain
./gradlew :app:desktop:entityFrameworkTest --console=plain
./gradlew :app:desktop:dotPrologTest --console=plain
./gradlew :app:desktop:dotNetServerTest --console=plain
```

[PluginStartupBenchmark](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/PluginStartupBenchmark.kt)
creates one temporary `.slnx`, one C# project and one source file. Each
`PLUGIN_SAMPLE` times `openProject` in a headless desktop instance, including
MCP startup. Run 0 opens the solution for the first time in that worker.
Runs 1–7 reopen it after closing the previous session. The test checks that
the solution model contains the expected project and that no plugin,
optional feature or external server starts.
It leaves the project unevaluated. JVM launch, rendering, trusted builds and
Roslyn indexing are outside this measurement.

The test waits 500 ms after opening, requests garbage collection and samples
used JVM heap 250 ms later. Idle CPU is the process CPU time consumed during
the next second divided by elapsed time, expressed as a percentage of one
core. These short samples are useful for spotting large changes. They cannot
establish a leak or a statistically significant speedup.

[MixedProjectBenchmark](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/MixedProjectBenchmark.kt)
adds sibling projects and language files to the same C# fixture. It measures
eight folder opens (`MIXED_FOLDER_SAMPLE`), then eight explicit solution opens
(`MIXED_SOLUTION_SAMPLE`) in the same worker. The solution series therefore
starts with a warm JVM. Each sample checks the passive solution model and
requires zero active plugins, optional features and external servers both
on return from `openProject` and after the idle interval.

A separate folder session uses a one-second plugin timeout. With `Program.cs`
open, the test opens and closes one other file at a time, then invokes
commands for Kotlin Multiplatform, Meson, Entity Framework and DotProlog.
The cases cover all 17 registered bundles. Each case must return to .NET
alone, with no external servers or Python tools. Closing `Program.cs` must
leave no active plugins.

- `MIXED_EDIT` reports elapsed time from the open request to observing the
  expected plugins and from the close request to observing inactive status
  with no reported servers. Release includes the idle timeout and diagnostic
  sampling delay. The server list is a snapshot one second after activation.
  The test allows at most one external server for the current language and
  project directory. It checks the embedded Kotlin server separately. Use the
  individual live tests below to check readiness.
- `MIXED_COMMAND` identifies the command and its plugin. These checks cover
  activation and release, including cases with no applicable build target.

[PluginServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/PluginServerLiveTest.kt)
requires `pyright-langserver`, `clangd` and Python with the `venv` module
on PATH (`python3` on Unix, `python` on Windows). It opens the same solution
with unrelated Python and C files beside it. It verifies that no server starts
until a document opens, that Pyright survives a brief idle period, exits after
the last Python tab closes, and starts again on reopen. It also checks that
both server processes exit after project close. The `PLUGIN_SERVER` log lines
give the observed PIDs. A second check opens a workspace with the plugin
timeout set to **Never**, closes a Python tab, then applies a one-second
timeout and verifies that both Pyright and Python tools unload. A third
check creates two temporary virtual environments without pip, verifies the
interpreter and PID of each server, closes one file and queries symbols in
the other. Reopening the closed file must start a new process while the
other process stays alive.

[FrontendServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/FrontendServerLiveTest.kt)
requires Node, `typescript-language-server`, TypeScript and Prettier on PATH.
It opens a C# solution with two frontend projects, checks that JSON files
start no servers, resolves a TypeScript path alias, and compares formatting
under different Prettier configurations. The `FRONTEND_SERVER` log lines
show which process is shared, stopped and restarted.

[RustServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/RustServerLiveTest.kt)
requires Cargo, rustc and `rust-analyzer` on PATH. It runs `cargo check` from
a member manifest, checks symbols from two members and one excluded crate,
and verifies independent release, restart and shutdown using the PIDs in
the `RUST_SERVER` log.

[GoServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/GoServerLiveTest.kt)
requires Go 1.22 or later and `gofmt` on PATH. Supply `gopls` on PATH or
set `GOBIN` or `GOPATH` for the isolated test home. It runs `go list` and
`go work sync` before opening any Go source, checks symbols and formatting,
and changes workspace membership with the source files still open. The
`GO_SERVER` log shows process sharing, release, restart and shutdown.

[ClangdLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/ClangdLiveTest.kt)
requires CMake, Meson, Ninja, C and C++ compilers, `clangd` and `clang-format`.
It configures a CMake project before any source opens, then configures a
second project with Meson while its source is open. Symbols guarded by
project-specific compiler definitions verify database selection. The test
also checks formatting, disabling and re-enabling C, and independent process
lifetimes using the `CLANGD_SERVER` log.

[ValaServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/ValaServerLiveTest.kt)
requires Meson, Ninja, a C compiler, `valac`, GLib and GObject development
files, pkg-config and `vala-language-server`. It builds C and Vala projects
before opening source files. The `VALA_SERVER` log shows process sharing
between source and binding files, independent release and restart.

[JvmServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/JvmServerLiveTest.kt)
requires `jdtls` on PATH and `kotlin-language-server` on PATH or configured
through `JETAPROG_KOTLIN_LSP`. It checks actual symbol responses, Java process
sharing and isolation, Kotlin disable and re-enable with an open tab, idle
release and project shutdown. The `JVM_SERVER` log records process IDs.

[JustLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/JustLiveTest.kt)
requires `just` on PATH. It runs temporary recipes in the workspace root and
a subdirectory before opening a Just document, then verifies formatting.

[EntityFrameworkLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/EntityFrameworkLiveTest.kt)
requires a .NET SDK that can build `net10.0`, `dotnet-ef` on PATH and access
to `Microsoft.EntityFrameworkCore.Design` 10.0.16 through NuGet or its cache.
The test lists contexts in a temporary solution before and after idle release.
It checks that a sibling project stays outside the selection. It performs
no migrations or database updates.

[DotPrologLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/DotPrologLiveTest.kt)
requires .NET 10 and access to version 0.16.1 of `DotProlog.Sdk`,
`DotProlog.Compiler` and `DotProlog.Runtime` through NuGet or its cache.
It opens a Prolog source, lists and builds the selected solution’s project,
waits for idle release and runs the program while the source stays open.
It also verifies that a sibling project outside the solution remains untouched.

[DotNetServerLiveTest](../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/plugin/DotNetServerLiveTest.kt)
requires the .NET 10 runtime, an SDK that can build `net10.0` and
`roslyn-language-server` on PATH. The test creates a temporary solution,
allows evaluation for that fixture, builds it and verifies symbol responses,
document isolation, idle release, restart and shutdown.

The benchmarks and live checks run separately from routine JVM tests.

### Feature activation check on 18 December 2026

All eight opens of the C# fixture activated only .NET and reported no loaded
features or external servers. The live test also confirmed Pyright shutdown
after the idle period, restart on reopen, and shutdown of both Pyright and
clangd at project close. Other builds ran concurrently, so this run checks
activation and cleanup only.

### Local validation before feature-level deferral on 18 December 2026

The headless fixture ran on an Apple M4 Max using macOS arm64 and the JDK 26
test toolchain. The working tree was based on `b9db4ae0`. One control run
used the existing demand-driven plugin host before adding diagnostics. Three
subsequent workers included diagnostics. Each reopened the same fixture seven
times. The control had no live report assertion. Both variants checked that
Python tools and its language server stayed idle.

| Measurement | Before diagnostics | With diagnostics |
| --- | ---: | ---: |
| First open per worker | 171 ms | 295, 323, 404 ms |
| Reopen median | 16.33 ms | 16.64 ms |
| Reopen range | 12.77–27.14 ms | 13.33–31.13 ms |
| Median used heap after reopen | 26.11 MiB | 26.05 MiB |
| Median idle CPU after reopen | 0.13% | 0.15% |

The 95th percentile of the 21 instrumented reopens was 27.00 ms using the
nearest rank. First opens were slower than the single control. Concurrent
builds and variation in embedded MCP startup make the cause uncertain.
Ktor reported 106 ms of startup in the control and 182–282 ms in the other
benchmark workers. Repeat on an idle host before setting a performance budget.

The live check passed with Pyright 1.1.414 and Apple clangd 21.0.0. Only
the .NET plugin was active on solution open. The first Pyright process exited
after the idle period. Reopening the file produced a new process. Both it and
clangd exited on project close. This checks direct server processes only.

## Baseline before implementation

| Action | Observed behavior |
| --- | --- |
| Open a project | [ProjectSession](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt) constructs 16 plugin objects before [JvmPluginManager](../../../plugins/runtime/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/runtime/manager/JvmPluginManager.kt) filters disabled IDs. Enabled plugins share one scan for workspace patterns. Many objects remain pending. |
| Open a C# document | Both Python plugins remain pending. No Python server request. |
| Open any TOML document, including `Cargo.toml` | [PyprojectPlugin](../../../plugins/bundled/python/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/python/PyprojectPlugin.kt) activates on `onLanguage:toml`. Its providers check the filename only after activation. |
| Open a Python document | [PythonPlugin](../../../plugins/bundled/python/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/python/PythonPlugin.kt) registers formatting and Ruff lint support and requests Pyright, falling back to pylsp on failure. Registering a provider alone does not run Ruff. |
| Deactivate Python, then open another Python document | The plugin drops subscriptions but never calls the returned language client's `stop()`. The next language event leaves the plugin deactivated. Full session shutdown separately calls [LanguageRegistry](../../../plugins/support/src/commonMain/kotlin/su/kidoz/jetaprog/plugins/support/LanguageRegistry.kt)'s `shutdown()`. |

**Previous workaround.** In Settings, select the **Workspace** scope, open
**Plugins**, disable **Python Language Support**, apply and reopen the project.
[DefaultSettingsService](../../../core/settings/src/jvmMain/kotlin/su/kidoz/jetaprog/settings/DefaultSettingsService.kt) combines disabled IDs across scopes. The session reads
the result during registration. This prevents activation of
`su.kidoz.jetaprog.python`. The separate `su.kidoz.jetaprog.pyproject` ID is
missing from [BundledPluginCatalog](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/plugin/BundledPluginCatalog.kt), and desktop discovery and tools have their
own entry points. Workspace settings also apply to other solutions in that folder.

### Evidence and limits

Two temporary JVM probes exercised the original code without changing production sources.

- **Activation.** Registered both real Python plugins with the real manager and
  [LazyPluginActivator](../../../plugins/runtime/src/commonMain/kotlin/su/kidoz/jetaprog/plugins/runtime/activation/LazyPluginActivator.kt), mocked host services and a successful mock language client.
  After starting the collector, emitted `csharp`, `toml`, `python`, explicitly
  deactivated Python and emitted `python` again, draining the test scheduler
  between actions. The table reports those states. There was one server start
  request and zero client stops before session shutdown. This tests the lifecycle
  contract without launching a real server.
- **Discovery.** In a directory containing only `App.sln` and `Program.cs`, a
  counting wrapper around `JvmFileSystem.exists` recorded **10 Python path checks**
  in `discoverConfigurations` and **the same 10 again** in `pythonConfigurations`.
  These are the two calls [ConfigurationViewModel](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/ConfigurationViewModel.kt) makes on successful initialization
  with no saved configurations. With saved configurations it still refreshes Python.
  The paths were `pyproject.toml`, `.python-version`, `uv.lock`, `poetry.lock`,
  `setup.py`, `main.py`, `app.py`, `__main__.py`, `src/main.py` and `src/__main__.py`.
  Physical disk reads and elapsed time were outside the scope of this probe.

There is also work outside the manager. [MainScreen](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt) reads `session.pythonTools`
unconditionally, forcing lazy initialization. [PythonTools](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/python/PythonTools.kt) skips resolution for
a null path, but focusing a manifest or lockfile can trigger environment lookup.
Shutdown also accesses the lazy property. Merely changing plugin activation
events would leave these paths intact.

The same issue extends beyond Python. `ProjectSession` schedules Kotlin symbol
indexing and Java language-level discovery independently of plugin activation.
Audit those jobs separately and preserve cross-language search when deferring
indexing. A count of active plugins alone cannot show how much work was saved.

## Proposed activation rules

Treat a workspace as a set of independently useful features. A single “project
language” would miss mixed repositories and standalone files.

| Signal | Enable | Keep idle |
| --- | --- | --- |
| C# solution with only unrelated TOML or an unopened `tools/release.py` | Built-in file recognition and relevant solution features | All Python services |
| Open a file named exactly `pyproject.toml` | Local completion, validation and script navigation, even for an invalid manifest | Interpreter discovery, Ruff execution and language servers |
| Recognized Python project or entry point in scope | Generate run suggestions once from saved metadata, preserving uv workspace membership | Interpreter and server until requested |
| Open or restore `.py`, `.pyi` or `.pyw` | Editing providers and one server for the owning environment. Resolve the environment when needed | Unrelated projects and tools |
| Explicit Python run, debug, test or tools action without an editor | Only the requested execution or environment services | Editor language server |
| Last consumer goes away | Keep descriptors available for reactivation | Stop unused services after a short, cancellable idle period |

**Choose the scope first.** For an open folder, reuse the existing
[WorkspaceServiceImpl](../../../plugins/runtime/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/runtime/services/WorkspaceServiceImpl.kt) traversal and [ScanExclusions](../../../core/platform/src/commonMain/kotlin/su/kidoz/jetaprog/platform/filesystem/ScanExclusions.kt). Record relevant relative
paths and owning roots, since today's matcher returns only matched basename
patterns. Skip Python virtual environments and caches during automatic detection.
Use [ProjectDetector](../../../core/configuration/src/commonMain/kotlin/su/kidoz/jetaprog/configuration/discovery/ProjectDetector.kt) and [PythonProjects](../../../build-system/python/src/commonMain/kotlin/su/kidoz/jetaprog/build/python/PythonProjects.kt) for actual project semantics. A
Ruff-only manifest is useful to edit but insufficient to create run targets.

For a selected solution, follow [DotNetSession](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/build/DotNetSession.kt)'s selected entry and targets,
including linked sources where known. Ignore unrelated sibling projects for
automatic activation. If membership is uncertain, defer expensive work until a
document or action establishes demand. Switching solutions in the same folder
must recompute membership. An open file or running task keeps its own services
even if its project leaves the selection. Reuse [ProjectFileObserver](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectFileObserver.kt) for
debounced additions, removals and renames. Reconcile after branch changes or
missed events without adding a recursive scan per plugin.

**Respect user choices.** Default to automatic activation. Keep existing disabled
IDs authoritative over every trigger, including dependencies and explicit actions.
Offer one Python family switch covering both IDs and desktop integrations.
Preserve saved run configurations and explain why an action is unavailable.
Detection should neither execute project code nor grant permission to run it.

## Implementation order

1. **Start with Python.** Add an exact filename event to [ActivationEvent](../../../plugins/runtime/src/commonMain/kotlin/su/kidoz/jetaprog/plugins/runtime/activation/ActivationEvent.kt) and
   pass the document path from [EditorViewModel](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/EditorViewModel.kt). Replace the broad TOML trigger.
   Share the discovery result between initial configuration loading and refresh.
   Gate Python tools, watcher callbacks, execution preparation and cleanup on
   demand. Use the existing lazy library disposal check in `ProjectSession` as a
   model. Keep the existing server activation rule for Python documents.
2. **Register descriptions and factories.** Give the settings UI, command palette
   and runtime one source of manifest data. Replace the palette's
   `getPlugin(id)?.manifest` lookup with descriptor access. Store a per-session
   factory alongside each manifest and call it only after policy and dependency
   checks. Keep [BuiltinLanguageDefinitions](../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/language/BuiltinLanguageDefinitions.kt) available before activation. C and C++ now activate on source demand.
   Check the actual project model before activating framework dependencies.
3. **Make activation repeatable.** Let the manager own the transition
   `Pending → Activating → Active → Deactivating → Pending`. Concurrent requests
   for one plugin await the same result. Avoid holding the manager-wide mutex
   during plugin callbacks. Today the lazy activator marks a plugin activated
   before checking success. Publish handlers only on success, roll back partial
   registrations, restore command stubs and allow a deliberate retry. Reject
   missing or disabled required dependencies and cycles. Stop dependents first.
   Avoid using `uninstallPlugin` for idling. It reacquires the same mutex through
   `deactivatePlugin` for an active entry.
4. **Own each resource before enabling live unload.** Keep the language client
   and await `stop()` as [DotNetPlugin](../../../plugins/bundled/dotnet/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/dotnet/DotNetPlugin.kt) does for Roslyn. [LanguageServiceImpl](../../../plugins/runtime/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/runtime/services/LanguageServiceImpl.kt)
   removes providers and stops the server. Use scoped ownership for shared
   servers because [LanguageServerManager](../../../plugins/support/src/jvmMain/kotlin/su/kidoz/jetaprog/plugins/support/LanguageServerManager.kt) currently keys by name. Scope formatter
   registrations to the session and keep global language metadata immutable.
   [FormatterRegistry](../../../plugins/support/src/commonMain/kotlin/su/kidoz/jetaprog/plugins/support/formatters/CodeFormatter.kt) and [LanguageDefinitionRegistry](../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/language/LanguageDefinitionRegistry.kt) currently restore previous
   global registrations, which can restore stale state when windows close out
   of order. Cancel jobs, clear diagnostics, dispose subscriptions and release
   the instance even on failure. Propagate cancellation through server fallback.
5. **Connect live changes.** Track open documents, in-flight operations, active
   dependents and relevant project metadata separately. A manifest can keep
   discovery active without pinning a server. Reconcile on settings or solution
   changes. Drain or explicitly cancel active work before stopping its resources.
   Close immediately on session shutdown. Until cleanup is proven for a plugin,
   apply its disable switch on project reopen.

A first-open race deserves a dedicated test. The editor emits a language event
and then forwards the buffer to currently registered servers. Emission does
not wait for server readiness. On attachment, synchronize each still-open
document exactly once with its latest unsaved content, as the session already
does for late Roslyn startup. A close or solution switch during startup must
invalidate stale results.

## Alternatives and precedent

| Option | Assessment |
| --- | --- |
| Keep today's manual switches | Useful immediately. Requires per-workspace maintenance and leaves desktop features running independently. |
| **Use per-session factories and disposable services** | Recommended. [VS Code activation events](https://code.visualstudio.com/api/references/activation-events) separate language, command and workspace triggers. [Workspace disablement](https://code.visualstudio.com/docs/configure/extensions/extension-marketplace#_disable-an-extension) is a separate choice. [IntelliJ project services](https://plugins.jetbrains.com/docs/intellij/plugin-services.html) demonstrate lazy creation and cancellation tied to project and plugin lifetimes. |
| Load separate JARs in disposable class loaders | Revisit for independent plugin installation or measured class retention. Bundles are [desktop dependencies](../../../app/desktop/build.gradle.kts). [Java 26 §12.7](https://docs.oracle.com/javase/specs/jls/se26/html/jls-12.html#jls-12.7) ties class unloading to loader reclamation. [IntelliJ dynamic plugins](https://plugins.jetbrains.com/docs/intellij/dynamic-plugins.html) document the cleanup and leak checks involved. Releasing instances and external processes is sufficient for the first iteration. |

## Regression tests

```sh
./gradlew :app:desktop:jvmTest --tests '*ProjectPluginsTest' --tests '*PythonServersTest' \
  :plugins:runtime:jvmTest --tests '*PluginLifecycleTest' --tests '*LanguageRegistryLifecycleTest' \
  :plugins:bundled:cfamily:jvmTest --tests '*CFamilyPluginTest' \
  :plugins:bundled:javascript:jvmTest --tests '*JavaScriptTypeScriptPluginTest'
```

These tests exercise project selection and discovery with temporary files,
and lifecycle and document replay with simulated language clients.
They do not measure startup performance or launch external language servers.

## Additional verification

- Repeat the two probes as regression tests. Assert zero Python construction,
  dedicated probes and process starts for the C# fixture. Count shared traversal
  separately. Check an unrelated TOML file and an ignored virtual environment.
- Open two Python files concurrently. Expect one server, both current buffers
  synchronized, no stop after closing just one, one stop after the last user
  leaves, and one fresh activation on reopen. Repeat with failed startup.
- Switch between two solutions sharing a folder, edit a helper script, change
  branches, disable Python during a run and close two windows in both orders.
  Check for lost edits, stale diagnostics, duplicate handlers, orphan processes
  and wrong-environment formatting.
- Compare cold and warm project opening, first Python completion latency,
  background CPU and retained heap on identical checkouts before and after.
  Choose the idle delay from measured restart cost. No speedup is assumed.

Existing checks passed for [BundledPluginRegistrationTest](../../../plugins/runtime/src/jvmTest/kotlin/su/kidoz/jetaprog/plugins/runtime/manager/BundledPluginRegistrationTest.kt), [PythonDiscoveryTest](../../../core/configuration/src/jvmTest/kotlin/su/kidoz/jetaprog/configuration/discovery/PythonDiscoveryTest.kt)
and the metadata completion case in [PythonIntegrationTest](../../../plugins/bundled/python/src/jvmTest/kotlin/su/kidoz/jetaprog/plugins/python/PythonIntegrationTest.kt). The additional
probes were temporary and are not part of this test command.

```sh
./gradlew :plugins:runtime:jvmTest --tests '*BundledPluginRegistrationTest' \
  :core:configuration:jvmTest --tests '*PythonDiscoveryTest' \
  :plugins:bundled:python:jvmTest --tests '*PythonIntegrationTest.projectCompletionRespectsItsTable'
```
