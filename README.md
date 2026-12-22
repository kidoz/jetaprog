<p align="center">
  <img src="packaging/branding/readme-banner.png" alt="JetaProg" width="360">
</p>

A modern, extensible, cross-platform IDE built with Kotlin and Compose Multiplatform —
inspired by the power of JetBrains IntelliJ IDEA and the extensibility of VS Code, with an
**embedded MCP server** for first-class AI-agent integration.

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose Multiplatform](https://img.shields.io/badge/Compose-1.13.0-4285F4.svg?logo=jetpackcompose&logoColor=white)](https://www.jetbrains.com/compose-multiplatform/)
[![Platforms](https://img.shields.io/badge/platforms-Windows%20%7C%20macOS%20%7C%20Linux-informational.svg)](#getting-started)

> **Status:** under active development. The core editor, language services, build integration,
> plugin system, debugging (DAP), and Git integration are working; the plugin marketplace
> and third-party plugin installation are on the roadmap.

[Documentation](docs/README.md) · [Make your first edit](docs/tutorials/first-edit.md) ·
[Change the editor font](docs/how-to/change-editor-font.md) · [Font settings](docs/reference/editor-fonts.md)

---

## Features

### Code editor
- Syntax highlighting with incremental hand-written lexers and LSP semantic overlays
- Code completion, signature help, and hover information
- In `.gitignore`, type a filename or press Ctrl+Space to suggest files and folders,
  including hidden and untracked entries. Type `/` after a folder name to see its contents.
- Find & replace with case / whole-word / regex options and live match highlighting
- Project-wide find in files, plus replace in files with a confirmation dialog
  (files open with unsaved changes are skipped and clean buffers reload automatically)
- Undo/redo with edit coalescing
- [Scratches, Markdown notes and reusable snippets](docs/how-to/scratches-notes-snippets.md)
  scoped to one project or available across all projects on this machine
- Smart typing: auto-indent, auto-closing brackets and quotes, comment toggling,
  indent/dedent, move-line, and bracket matching
- Inline diagnostics with severity highlighting and hover messages
- Java completion and inspections use the active source set and its preview flag.
  Completion filters unsupported keywords and snippets from native and LSP providers.
  Press Alt+Enter on highlighted syntax to see compatible rewrites or review a
  module override in Java settings. Overrides only affect editor assistance.
- Java platform inspections flag standard library calls such as `List.of()` under
  `--release 8`. When only a source level is known, the IDE uses it as a suggested
  portability baseline and issues warnings. An editor override leaves that baseline intact.
  Press Alt+Enter on flagged calls to `List.of()`, `Set.of()`, `Map.of()`, `String.isBlank()`,
  `String.repeat()`, or `Stream.toList()` for Java 8-compatible rewrites. Multi-element
  sets and multi-entry maps require distinct literal elements or keys. The editor skips
  unsafe argument reordering, checks each replacement against the target release,
  and applies it as one undoable edit.
- Per-language code formatting (format on demand)

### Maven and JVM frameworks
- Open a folder containing `pom.xml` and choose **Build → Maven Projects and Dependencies...**.
  **Sync Maven** resolves the modules, dependency trees, managed versions and classpaths.
  Use **Compile and sync** if a sibling dependency has no build output.
- Build the selected module with its prerequisites, preview direct dependency changes
  and run or debug a Java, Spring Boot or Micronaut application. The **Run** tab
  accepts Spring profiles or Micronaut environments separately from Maven profiles.
- **Beans and routes** links to Java, Kotlin and XML source candidates.
  Configuration completion and hover use the current module's metadata.

### Language intelligence
- LSP client with a hybrid model: fast in-process providers with LSP fallback
- Bundled language plugins: **Kotlin, Java (+Spring and Micronaut), Python, Rust, Vala, Go,
  JavaScript/TypeScript, C/C++ (clangd), .NET (Roslyn), just** — with framework
  sub-plugins for Spring Boot, Kotlin Multiplatform, Entity Framework Core, and DotProlog
- Native JSON highlighting and syntax checks. The editor flags the first error on open
  and save. Set `"lintOnType": true` in `.jetaprog/lint.json` for checks while typing.
  Formatting leaves invalid JSON unchanged.
- Native XML highlighting and offline syntax checks for `.xml` files, including `pom.xml`.
  The `xml/syntax` inspection reports the first structural or namespace error on open
  and save. Enable `lintOnType` for unsaved edits. Checks skip external resources and
  documents over 1,000,000 characters. The inspection does not validate against a schema.
- Open `Dockerfile` or `*.Dockerfile` for native highlighting and offline syntax checks.
  The `dockerfile/syntax` inspection flags unknown instructions, malformed arguments,
  invalid escape directives and unterminated here-documents on open and save.
  Set `"lintOnType": true` in `.jetaprog/lint.json` for unsaved edits. Checks skip
  custom frontends and never start Docker, resolve images or execute commands.
- Editor syntax support for Markdown, TOML, Meson, Prolog, MSBuild, and more
- Arch Linux `PKGBUILD` files get syntax highlighting and inline checks for required
  fields, packaging functions, and checksum formats and counts. Checks run without
  executing the recipe. Computed values and full Bash syntax still need separate verification.

### Debugging & VCS
- DAP-based debugger with a bundled JVM/JDI adapter: breakpoints, stepping,
  stack frames, variables, watches, and inline value hints
- Git integration: status, staging, commit, push/pull, branches, diffs,
  merge, interactive rebase, three-way text conflict resolution and gutter markers
- [Version Control workspace](docs/how-to/git-history.md) with Git and Mercurial
  initialization, repository selection, a branch graph and history filters.
  Mercurial supports read-only review after setup.

#### Line breakpoints

Hover over a line number to preview a breakpoint. Click the translucent
dot to add a breakpoint. Click a plain red dot again to remove it.
With line numbers hidden, use the same action in the narrow left gutter.
You can also use **Run → Toggle Line Breakpoint** at the caret
(**Ctrl+F8**, **⌘F8** on macOS).

**Alt-click** a marker (**Option-click** on macOS) to disable or re-enable
it. Clicking a configured breakpoint also toggles its enabled state to
preserve its settings. To delete it, right-click and choose **Remove Breakpoint**.

#### Breakpoint properties

Right-click a line number or marker and choose **Breakpoint Properties…**.
With the caret on a line, **Shift+Enter** opens the same gutter menu. You can
start on an empty line or edit an existing breakpoint.

Set **Enabled**, **Hit count**, and **Remove after first pause** together.
C# files also offer a **C# condition** field. Leave the hit count blank to
pause on every matching hit. The marker beside the filename previews your
changes. Choose **Apply** or press **Enter** in a field to save them.
**Cancel** or **Escape** discards the draft.

#### Dependent breakpoints

To pause in a loop only after a particular call, set a breakpoint on the
call first. Open **Breakpoint Properties…** on the loop line, choose the
call under **Activate after**, and select **Apply**. The trigger can be in
another file. Only permanent breakpoints that pause execution can be triggers.

A pause symbol in the gutter means **Waiting**. When the trigger stops
execution, resume to use the dependent breakpoint. Its hit count starts
then. It stays active for the rest of that session unless disabled, muted,
or removed. Each new session starts with the breakpoint waiting again.

To jump between related lines, right-click a gutter marker or press
**Shift+Enter** on its line. Choose **Go to Trigger** or **Go to Dependent
Breakpoint**. The debugger sidebar also links the lines under **Trigger**
and **Activates**. If several breakpoints depend on the same trigger, use
the arrow keys and **Enter** to choose one or **Escape** to cancel.
Navigation leaves breakpoint settings and execution unchanged.

In the debugger sidebar, open **Grouped** beside **Breakpoints** and choose
**Dependencies** to see each trigger above its dependents, even across
groups. Click a row to open its source or use **Tab** and **Enter**.
Click a chevron to toggle a branch. With the branch focused, press **Left**
to collapse it or **Right** to expand it. Each view keeps its own expanded
branches while you switch between them.

Select **Search breakpoints** in the sidebar or breakpoint editor, or use
**Ctrl+F** (**⌘F** on macOS) while it has focus. Type part of a path,
a location such as `Cart.kt:8`, or a group name. Select **Filter breakpoints**
to combine an exact file, group, and status. **Enabled** includes enabled
breakpoints that are waiting or muted.

The count excludes parent triggers shown for context in **Dependencies**.
Group actions affect only matches. Press **Escape** to clear the search and
restore collapsed branches, then press it again to close search.

To reuse a search, open **Breakpoint filter presets** (the bookmark icon)
beside the filter button. Choose **Save current filter**, enter a name,
and press **Enter**. Select a preset to restore its text, file, group,
and status in either view. A filled bookmark means the current search
matches a saved preset.

Click the star beside a preset to add it to the end of your favorites.
Favorites appear first, followed by the other presets in alphabetical
order. With two or more favorites, drag a handle or focus a favorite
and press **Alt+↑** or **Alt+↓** (**Option+↑** or **Option+↓** on macOS).
The project saves the new order and updates the numbered shortcuts
immediately. Renaming a favorite with the pencil keeps its position.

With focus in the Breakpoints panel, editor, or preset list, press
**Ctrl+Shift+1** through **Ctrl+Shift+9** (**⌥⌘1** through **⌥⌘9** on
macOS) to apply the corresponding preset. Check the shortcut shown on
each row. Existing keymap assignments take priority.

To update a preset, adjust the search and choose **Replace preset** on
its row. Confirm **Replace** or **Delete** to make the change. Presets
are saved immediately for this project, independently of **Apply** in
the breakpoint editor. Deleting a preset leaves the current search intact.

Drag a breakpoint by its left handle onto the breakpoint that should
activate it. Release when the target says **Set trigger**. The entire
branch moves with its conditions, hit counts, and groups intact. Hold
near the top or bottom of the list to scroll. To remove an existing
link, drag the dependent breakpoint onto **Drop here to clear trigger**
in the panel header. Press **Escape** or release outside a valid target
to cancel.

Use **Undo trigger change** and **Redo trigger change** in the Breakpoints
header to reverse or repeat a link change. With focus in the panel, use
**Ctrl+Z** and **Ctrl+Shift+Z** (**⌘Z** and **⇧⌘Z** on macOS) or your
configured Undo and Redo shortcuts. Only the link changes. The breakpoint,
its other settings, and source edits stay intact. History lasts until you
close the project.

Right-click a tree row or focus it and press **Shift+Enter** or the
**Menu** key. Choose **Breakpoint Properties…** to edit the marker, or
**Edit Logpoint…** to change a log message. **Enable Breakpoint** and
**Disable Breakpoint** take effect immediately and keep the dependency.

Choose **Set Trigger…** or **Change Trigger…** to link the row to another
breakpoint. Selecting a trigger applies the change immediately. Choose
**Immediately** to clear the link or press **Escape** to cancel. The list
excludes logpoints, temporary breakpoints, and choices that would create
a cycle.

**Waiting** changes to **Active** when the trigger has fired and the adapter
verifies the dependent breakpoint. A deleted trigger leaves its dependents
under **Missing triggers**. Use **Change Trigger…** to reconnect them.
Creating a new breakpoint at the same location leaves the old link unresolved.

#### Breakpoint groups

In **Breakpoint Properties…**, type a **Group** name or pick an existing one.
Groups can span files in the same project. Clear the name to ungroup a
breakpoint. In **View Breakpoints…**, use the folder button beside a
breakpoint or logpoint to move it to another group.

In the debugger sidebar, expand a group to see its members. The count shows
how many are enabled. The checked and empty boxes enable or disable all
members immediately. In **View Breakpoints…**, choose **Enable all** or
**Disable all**, then **Apply**. **Mute breakpoints** still takes precedence.
Clicking a grouped marker in the gutter toggles it without losing its group.

In **View Breakpoints…**, the trash button marks every breakpoint in a group
for removal. **Undo** restores pending removals. **Apply** saves all changes,
and **Cancel** discards them. Temporary breakpoints belong to a group only
until they fire or the project closes.

#### Run to Cursor

While paused, right-click an executable line in the editor or its gutter and
choose **Run to Cursor**. To use the caret, press **Alt+F9** (**Option+F9**
on macOS) or choose **Run → Run to Cursor**.

A green arrow marks the destination. The next pause clears it, even if an
earlier breakpoint interrupts the run. Your saved breakpoints stay in place.
If the debugger cannot verify the selected line, execution stays paused.

#### Hit count breakpoints

Right-click a line number and choose **Add Hit Count
Breakpoint…** or **Set Hit Count…** on an existing breakpoint. Enter a
positive whole number and press **Enter**. In the bundled JVM debugger,
`3` pauses only on the third visit. The count starts over when you restart
the session, change the number, or disable and re-enable the breakpoint.

A **#** marks the breakpoint. Choose **Edit Hit Count…** and clear the field
to remove the count while keeping the breakpoint. You can also edit counts
in **View Breakpoints…**. Other debug adapters interpret the count according
to their own rules. Adapters without hit count support leave the breakpoint
inactive and show an explanation.

#### Temporary breakpoints

Right-click a line number and choose **Add Temporary Breakpoint**. A small clock marks the breakpoint.
On the first hit, execution pauses and the marker disappears. Resume to
continue past that line on later iterations.

Choose **Make Temporary** on an existing breakpoint to keep its condition
and enabled state. Choose **Make Permanent** to save it with the project.
Unused temporary breakpoints last until you remove them or close the project.

#### Logpoints

Right-click a line number and choose **Add Logpoint…**. Enter a message such as `User {user.id}, count {count}`
and press **Enter**. In the **Debugger** panel, choose **Debug Console**
(the terminal icon) to see messages without pausing. Click a source link
to return to the line.

Click the orange diamond to disable or re-enable logging. Right-click it
to edit or remove the logpoint. Messages are saved with project breakpoints
and follow the code through edits and undo.

The bundled JVM debugger reads locals and field paths without calling methods.
Use `{{` and `}}` for literal braces. Missing values appear as `<unavailable: name>`.
Other adapters supply their own expression support. If an adapter lacks
logpoint support, the outlined diamond’s tooltip explains why logging is inactive.

### Build & tooling
- Build/run integration: **Gradle, CMake, Cargo, Meson, Python (Poetry / uv), Java, Go, Node.js, and .NET**
- Run-configuration system (JetBrains-style)
- Integrated terminal and build-output panels

### Run configurations and Tomcat

Open **Edit run configurations** from the toolbar. Use **+** to add a configuration.
You can group configurations in folders, duplicate an entry, or use one as the defaults
for new configurations of that type. **Compound** launches a selection in sequence or together.

1. Choose **Tomcat Local**. Set Tomcat home to an unpacked installation containing
   `bin/bootstrap.jar`. Give the installation a name to reuse it across project configurations.
   Editing the home for that name updates its other references. Select a Java home if needed.
2. On **Deployment**, choose a WAR, an exploded directory, or a Maven or Gradle WAR build.
   File paths resolve from the project root. Build outputs resolve from `target/` or `build/`.
   A directory containing exactly one WAR works too. Add each application at a distinct
   context such as `/demo`. Optional **Before launch** tasks run first.
3. Choose **Run** or **Debug** and open `http://127.0.0.1:8080/demo/` for that example.
   The local server uses a temporary Catalina base with a loopback HTTP connector.
   Its generated configuration does not import custom connectors or applications from
   the installation. Debug starts the JVM suspended on the configured loopback JDWP port.
4. Use **Run** to inspect logs, redeploy, restart or stop a service. Static files in an exploded
   directory are served directly. Redeploy after recompiling classes. To run a second configuration,
   give it separate ports and enable **Allow parallel run** on that configuration.

**Tomcat Remote** uploads WARs to an already running Tomcat Manager text endpoint with
`update=true`, replacing deployments at the selected contexts. Use a user with the
`manager-script` role and set `TOMCAT_MANAGER_PASSWORD` in the IDE process environment
(or specify another variable name). HTTPS is required outside loopback. Debug also
requires an existing JDWP listener, preferably through a local tunnel. Disconnecting
leaves the external server running. Stopping a transfer does not undo completed deployments.

Tomcat configurations start out private. **Store as project file** exports configurations to
`.jetaprog/runConfigurations.json`. Named installation paths, private configurations, selection
and history stay in the IDE home. Explicit JVM options, Java home and environment overrides
are plain text, so keep secrets out of shared settings. Existing Manager passwords in old
project files must be moved to the selected environment variable before use.

For live verification, set `JETAPROG_TEST_TOMCAT` to an unpacked Tomcat distribution
with its Manager webapp, then run `./gradlew :build-system:server:jvmTest :app:desktop:tomcatTest`.
These tests use temporary server bases and loopback ports. Without the variable the live cases are skipped.

### Integrated terminal

Open **Settings → Tools → Terminal** in the **User** scope. Select a default shell or use **Add profile**
to configure an executable. **+** starts the default shell. The arrow beside it opens a specific profile
without changing the default. Changes apply to new tabs.

**Open a project file** — Hover over a path in terminal output and choose **Open in Editor**.
The default gestures are **⌘-click** on macOS and **Ctrl-click** on Windows and Linux.
Click anywhere in a path such as `Integration.Application/DEV-3479-payment-methods.md`.
A suffix like `:42:7` jumps to line 42, column 7. If an agent prints only a filename,
use the same modified click to search the project. Choose a path if several files match.
Ordinary clicks still reach interactive programs such as Codex.

**Codex image previews** — Choose **Codex** from the arrow beside **+** to start a new session with
inline previews. The profile appears when JetaProg finds the Codex executable on its terminal PATH.
In an existing macOS or Linux shell, launch a new session with `TERM_PROGRAM=JetaProg-kitty-graphics codex`.
JetaProg renders Codex's Kitty PNG previews; Sixel and other image protocols are not supported.

- Enter one argument per line. A path containing spaces needs no surrounding quotes.
- Leave the starting directory blank for the project root, enter a relative or absolute path, or use `~` for home.
- Enter one environment override per line as `NAME=value`. User settings store values in plain text.
- The default is 10,000 scrollback lines and a steady block cursor. Choose a bar or underline, enable blinking,
  or change the clipboard shortcuts and close confirmation in the same panel.
- Shell integration tracks the current folder and command status when reported. It wraps the interactive
  PowerShell prompt and supplies default hooks for Bash and Command Prompt. Disable it for an unmodified prompt.

**Automatic** on Windows tries `JETAPROG_TERMINAL_SHELL` (an executable name or path), a custom `COMSPEC`,
PowerShell 7 on PATH, Windows PowerShell, then `cmd.exe`. Fallback happens only on launch failure. A named profile
uses its own executable. The picker also detects Git Bash and registered WSL distributions.
On macOS and Linux, Automatic uses `SHELL` or `/bin/sh`.

The toolbar shows the one-based cursor row and column when space permits. Typing after scrolling through history
returns to the live prompt. By default, use **Ctrl+Shift+C** to copy, **Ctrl+Shift+V** to paste, and **Ctrl+C**
to interrupt the running program.

### Python projects

Open a Python file, `pyproject.toml`, `uv.toml`, `uv.lock` or `poetry.lock` and click **Python** in the status bar.
Select a manager and an interpreter, then choose **Apply**. JetaProg remembers those choices on this machine.
If both lockfiles exist, choose which manager to use. A uv workspace shares its environment and lockfile across members.

- **Run file** uses the selected interpreter directly. For a script with inline dependency metadata, **Run with uv** lets uv manage its environment. A generated `uv run --locked` target can still sync packages.
- **Check lock**, **Lock**, **Install** and **Sync** are separate actions. Review the command before choosing **Run command**. Sync can remove packages. JetaProg shows changes to the manifest and lockfile after the command finishes.
- Use the gutter beside a saved pytest test to run or debug it. **Discover tests** runs pytest collection, which can execute project code.
- Install the tools you use separately. Put uv or Poetry 2 on your PATH, install pytest and debugpy in the chosen environment, and make Ruff available there or on PATH. Pyright or pylsp provides language intelligence.

### .NET and C#

Open a folder, a `.csproj`, or a classic `.sln` or XML `.slnx` solution. In **Run Configurations**,
choose the solution or standalone project, then the startup project and target framework.
Selections are local to this machine. Build and Test use the selected entry. Run and Debug use
the startup project. Build the matching configuration before debugging.

Open a `.csproj`, `.props`, `.sln`, `.slnx` or `.slnf` file for highlighting and inline
validation without the SDK. With the .NET plugin enabled, hover over a keyword or use
**Go to Definition** on a literal workspace path. Press **Alt+Enter** to correct a
recognized XML element typo or remove an incompatible trailing comma in a solution filter.
Checks run on open, after a typing pause and on save. If the project has a
`.jetaprog/lint.json` file, its `lintOnType` and `lintOnSave` settings take precedence.

A `.slnf` filter is editable independently of the selected build entry. The editor checks
its project list against the saved solution. The solution path is relative to the filter,
and project paths are relative to the solution. Comments and trailing commas can cause
compatibility warnings for the .NET 10 CLI. Literal path checks stay inside the workspace.
Use trusted sync for conditional imports, computed values and central package versions.
Sync and Build diagnostics appear on saved project files when the SDK identifies the file.

Choose **Sync .NET** for a trusted workspace to evaluate MSBuild imports, shared properties,
central package versions and C# language levels. Sync uses the installed `dotnet` SDK and
respects `global.json`. The usual defaults are C# 14 for `net10.0` and C# 15 for `net11.0`.
Evaluation and automatic refresh are allowed for the current session. Without sync the IDE
uses project-file estimates. Explicit launches can run project code.

Open **View → Solution Explorer** or click the layers icon in the activity bar. The tree
follows the selected solution or project. Expand a target framework to inspect its sources,
project references, NuGet packages, frameworks and assemblies. Select a package to compare
its requested and last restored versions. Click a file or project reference to open it.
Use the flag next to a runnable target to choose it for Run and Debug.

Before sync, the tree shows an estimate from explicit project declarations. Use **Sync .NET**
in the explorer to load imported settings and SDK-selected sources. Filter by name to find
entries inside collapsed folders. Clearing the filter restores the previous tree.

For a trusted workspace, run **Sync .NET**, then choose a project or a NuGet
reference in **Solution Explorer** and click **Manage NuGet packages**. Search
the configured feeds, optionally include prereleases, or use **Versions** to
choose a release. Review and confirm an install, update or removal. JetaProg
uses the selected .NET 10 or 11 SDK and refreshes the solution after the change.

If the project uses central package management, the review shows the active
`Directory.Packages.props` and lists known projects sharing the version being
changed. Removal keeps the shared version. Save affected files first. Edit
imported references, overrides and versions that differ across target
frameworks directly in their declaring files.

In **Settings → Languages & Frameworks → .NET**, choose **User** scope. Leave the paths
blank for automatic detection or browse to the executable files. **Check tools** runs
`dotnet --list-sdks` and checks whether Roslyn and the debugger are executable.
**Apply** saves these paths for your user account. Workspace settings cannot override
them. The selected `dotnet` host still uses the project’s SDK pin.

The panel links to the [.NET SDK](https://dotnet.microsoft.com/en-us/download/dotnet),
[Roslyn language server](https://www.nuget.org/packages/roslyn-language-server) and
[netcoredbg releases](https://github.com/Samsung/netcoredbg/releases). Install the tools
you need, then check again. A custom debug adapter in a run configuration takes precedence.
Offline syntax highlighting, symbol navigation and MSBuild XML completions remain available
without Roslyn.

For C# editing, point the Roslyn setting to the `roslyn-language-server` executable
and run **Sync .NET** on a trusted project or solution. This enables semantic
completion, hover information, diagnostics, Go to Definition and Find References.
Use **Alt+Enter** on a caret or selection for quick fixes and refactorings that
return text edits. Actions requiring server commands or file operations are
unsupported.

Use **Shift+F6** to preview a C# symbol rename. Save other affected tabs first.
JetaProg checks the files against the preview before applying Roslyn’s edits.
Open files change in their editor buffers and closed files are written to disk.
Rename stops if Roslyn requests additional files or targets outside the workspace.

To run the live integration tests with both SDKs installed, set
`JETAPROG_ROSLYN` to the server executable path and run
`./gradlew :app:desktop:jvmTest --tests '*RoslynLiveTest'`.

For one-click Roslyn and netcoredbg installation, C#/Razor inlay hints and semantic highlighting,
Razor `.razor` support, NuGet version completion and audit tabs, CSharpier formatting and format on
save, `ilspycmd` decompilation fallback, launch profile-aware debugging and PID attach, EF Core
migration/script tooling, test coverage, `dotnet watch`, ASP.NET Core endpoint discovery and an
HTTP client, use **Settings → Languages & Frameworks → .NET** and the **.NET** bottom tab (or
**View → .NET**). See [Use C# and the .NET ecosystem](docs/how-to/csharp-dotnet.md).

#### C# breakpoints

Breakpoints follow their lines as you edit. Deleting a marked line removes
its breakpoint. Undo restores the line, the condition and the enabled state.

Right-click the gutter and choose **Add Conditional Breakpoint…** or **Edit
Condition…**. Enter a C# expression such as `count > 10` and choose **Apply**.
Clear the field to stop on every hit. Clicking a conditional marker disables
or re-enables it without losing the expression. Right-click and choose
**Remove Breakpoint** to delete it.

A gray ring means disabled. A slash means muted. During debugging, hover
over a red ring with a center dot to read why the adapter could not verify
the breakpoint. Open **View Breakpoints…** to review all project breakpoints
or correct a condition rejected by netcoredbg.

Under **.NET exceptions**, select **All thrown exceptions** to pause even when
a catch block handles an exception, or **User-unhandled exceptions** to pause
when user code leaves it unhandled. These settings also apply to Test Explorer.
**Mute breakpoints** temporarily suspends the selected stops. The adapter may
still pause on an unhandled exception.

#### Inspect C# expressions

When a .NET program or test pauses, select a stack frame and hover over a local
variable in its source file. The popup uses the values already loaded for that
frame, so hovering never calls a method or property getter.

For an expression such as `count + 1`, select it in the C# editor and choose
**Quick Evaluate** from the context menu or the debugger toolbar. Edit the
expression if needed and press **Enter** or **Evaluate**. The debugger shows
the value and type or an error. Expand an object or collection to inspect
nested properties and indexed elements such as `Values[0]`. Click a row or
use the right and left arrow keys to expand and collapse it. The debugger
adapter determines which members appear. For example, netcoredbg can show a
`List<T>` with `Count` and an expandable backing array named `_items`.

Open **Expression history** in the input field or press **Alt+Down**
(**⌥↓** on macOS). Type in **Search history** to match any part of an
expression. Search ignores case by default. Click **Aa** (Match case) or
press **Alt+C** (**⌘⌥C** on macOS) to distinguish `data.Count` from
`data.count`. Click **W** (Whole words) or press **Alt+W** (**⌘⌥W** on
macOS) to find `Count` in `data.Count` while skipping `Count2` and `_Count`.
Click **`.*`** (Regular expression) or press **Alt+R** (**⌘⌥R** on macOS)
to search with a pattern such as `items\[\d+\]`. An invalid pattern shows
an error below the search field. Edit it or turn off regex mode to search
for the same text literally. Matches that contain no text are skipped.

All three options work together for pinned and recent expressions, highlights,
and match navigation. Click **Reset search options** beside the toggles or
press **Alt+Shift+X** (**⌘⌥⇧X** on macOS) to turn all three off and keep
your search text. The options also reset when you reopen history.

The search field shows how many expressions match out of all pinned and
recent entries. Each expression counts once, even if it contains several
matches. The preview counts individual matches within the selected expression.
Click **Clear search** (×) or press **Alt+X** (**⌘⌥X** on macOS) to show
all entries again without closing history.
The field stays focused, and your search options, draft, and result stay intact.

Matches are highlighted in the list and the full preview.
Long rows show the first match with nearby code, and the preview
scrolls to that match when needed. Use the arrow keys and
**Enter** or click a match to edit the original expression. Recalling it does not
run it. Press **Escape** to keep your draft. Each time you open history,
the search starts empty.

Click the chevron beside a truncated expression or press **F1** on the
selected row to read the full expression below the list. With a search active,
press **F3** for the next match or **Shift+F3** for the previous one. The
arrows beside the match count do the same. Navigation wraps within the
previewed expression and keeps the current match in view.

Scroll the preview or use **Page Up** and **Page Down**. Press **F1** or **Escape** to close
the preview and keep searching. Previewing leaves your draft and result
unchanged and never runs the expression.

Choose **Copy Expression** (`<>`) beside a pinned or recent expression or press
**Ctrl+Shift+C** (**⌘⇧C** on macOS) to copy the full selected expression.
History stays open, and copying never runs the expression. If the clipboard
is busy, click the error icon to retry.

Click **+** beside a pinned or recent expression or press **Shift+Enter**
to add it to Watches without running it. The watch starts disabled. A check
mark means the expression is already in Watches. You can add several watches
without closing history or changing your search, draft, or current result.

Click the pin beside an expression or press **Ctrl+P** (**⌘P** on macOS)
to pin or unpin the selected row. Pinned expressions appear first, including
in search results. Unpinning moves an expression to the top of the recent list.
Neither action runs the expression.

Drag a pin by its left handle and drop it on another pin to move it to that
position. Hold near the top or bottom edge to scroll. Drop outside the pins
to cancel. To move one position, use the arrows beside a pin or press
**Alt+Up** or **Alt+Down** (**⌥↑** or **⌥↓** on macOS). When you filter
the list, hidden pins keep their positions. The order lasts for the current
debug session. Moving a pin never evaluates the expression.

History keeps pins and up to 20 recent unpinned expressions, including failed
attempts, in memory for the current debug session. Click **Remove from history**
or press **Shift+Delete** to remove one entry. With the search empty and both
pinned and unpinned expressions in the list, choose **Clear Unpinned History**
to keep your pins or **Clear All History** to remove everything. If the list
contains only one kind of entry, **Clear History** removes the entire list.
These actions leave the current input and result intact.

While paused in a .NET frame, click **Open in Quick Evaluate** (Σ) beside
a variable or saved watch, or focus the row and press **Alt+F8** (**⌥F8**
on macOS). You can also choose a child in Quick Evaluate to replace the
current expression. Variable rows need an expression from the debugger.
Opening the dialog fills in the expression without running it or changing
the watch’s enabled state. Press **Enter** or **Evaluate** when ready.

When the debugger provides a watch expression, use **+** beside the row in
Variables, an expanded watch or Quick Evaluate. The tooltip shows the exact
expression, such as `customer.Address.City` or `items[0]`. The new watch
uses the current value without running the expression again. It evaluates
automatically on later stops and frame changes.

For manual evaluation, open the arrow beside **+** on that row and choose
**Add Disabled Watch**. The watch starts without a value. Click **Refresh**
to evaluate it once. The original row and its expanded children stay intact.
If the expression is already saved, the eye button focuses that watch and
preserves its enabled state.

Use **Copy Value** beside a variable, parameter, property or array element
in Variables, Watches or Quick Evaluate. You can also focus the row and
press **Ctrl+C** (**⌘C** on macOS). This copies the full value the debugger
already returned, including line breaks, without expanding the row or
running the expression again.

Choose **Copy Expression** (`<>`) or focus the row and press **Ctrl+Shift+C**
(**⌘⇧C** on macOS) to copy the full expression, such as `customer.Address.City`
or `items[0]`. Variable rows offer this action when the debugger supplies an
expression. You can also copy the expression from a Quick Evaluate tree root
or a saved watch, even when the watch is disabled or its evaluation failed.
Copying never runs the expression.

Expanding a row requests its children without evaluating the original
expression again. Explicit evaluations and property getters can run code.
Evaluate again to refresh the result. Changing frames, resuming or closing
Quick Evaluate clears its result. Choose **Add to Watches** to save the
expression in the field. If it already has a result, the watch reuses it
for this stop.

Choose **Add as Disabled Watch** to save the expression without running it
or enabling automatic evaluation. You can do this before you press **Evaluate**
or after inspecting a result. The dialog keeps the current result visible.
Use **Refresh** in Watches to evaluate the saved expression on demand.

When the expression is already saved, choose **Focus Existing Watch** in the
C# editor menu or Quick Evaluate to open the Debugger panel and jump to that
watch. This closes Quick Evaluate and leaves the watch’s value, expanded
children and automatic evaluation setting unchanged.

#### Inspect saved watches

In a C# file, select an expression or right-click a word and choose **Add to
Watches**. This opens the Debugger panel. You can prepare watches before
launching a session or type them directly in the **Watches** panel.

Click **+** or press **Enter** to add a watch that evaluates automatically.
The arrow beside **+** offers **Add Enabled Watch** and **Add Disabled Watch**.
Choose **Add Disabled Watch** or press **Shift+Enter** to save an expression
without running it. Both shortcuts also work with the numeric keypad.

If the expression is already saved, the panel shows **Already in Watches**.
Choose **Focus watch** or press **Enter** to jump to the existing watch
without evaluating it or changing its settings. Press **Escape** to clear the
input instead. Matching is case-sensitive and ignores surrounding whitespace.

For an expensive expression or a getter that can run code, choose **Add as
Disabled Watch** in the C# editor menu. This saves the expression without
evaluating it, even while paused. Click **Refresh** to evaluate it once or
select its checkbox to turn on automatic evaluation.

While paused, expand a watch to inspect properties and elements. Click a row
or use the right and left arrow keys. You can retry a failed expansion by
opening the row again.

Enabled watches evaluate at each stop and when you switch frames. Each watch
starts collapsed in a new frame. Expressions and property getters can run code.

Clear the checkbox beside a watch to skip automatic evaluation and hide its
value and children. An evaluation already in progress may finish, but its
result is discarded. Check the box again to evaluate just that watch in the
paused frame or at the next stop. The project saves each expression and its
enabled state. Use the close button to remove a watch.

While paused, click **Refresh** beside a watch to evaluate just that expression
once. This also works when its checkbox is clear. You can inspect the result
and expand its children until you resume or switch frames. Refresh leaves
the checkbox unchanged and starts a fresh, collapsed tree.

Click **Copy Watch Value** or focus the watch and press **Ctrl+C** (**⌘C** on
macOS) to copy the full result returned by the debugger, including line breaks.
This works for manually refreshed disabled watches too. Copying never runs
the expression again. Only successful results can be copied.

Double-click a watch, click its pencil icon or focus the row and press **F2**
to edit it. Press **Enter** to save or **Escape** to cancel. A saved edit
keeps the watch in place and refreshes its value if enabled and paused.
Blank expressions and duplicates are rejected.

Drag a watch by the handle on its left, or focus the row and press
**Alt+Up** or **Alt+Down** to move it one position. Expanded children move
with their watch. Reordering preserves the current values and saves the
order for this project.

#### Run C# from the editor

Choose **Sync .NET** for a trusted workspace and save the C# file. Click the
play icon beside `Main` or the first top-level statement to run the owning
project. Right-click the icon or focus it and press **Shift+Enter** for
**Run** and **Debug**. Editor debugging builds the selected target first.
If a linked file, framework or launch configuration gives you several
choices, pick one from the menu. The toolbar selection stays unchanged.

In a test project, click a method's icon to run that test or the class icon
to run its tests. The same menu offers debugging. JetaProg recognizes common
xUnit, NUnit and MSTest attributes. The first click can build the test
project and discover tests. The editor uses the adapter's test IDs and
includes the data rows belonging to the selected method. The icon shows the
last result and remains clickable. Test Explorer shows details.

If the adapter reports only display names or omits IDs, use Test Explorer
to choose a test. Some Microsoft.Testing.Platform projects need a full run
there to supply class names and IDs. An unresolved editor selection never
runs the entire project. Merely opening a source file starts no test run or
discovery.

#### .NET Test Explorer

Open **View → Test Explorer** in a .NET workspace and use **Sync .NET** for a
trusted project. Save your changes before testing. **Discover tests** builds
the selected projects and lists their tests. **Run all tests** runs every test
in the chosen project and framework, or all targets by default. Filtering the
list only changes what you see.

Choose the play icon on a row to run that test, or **Rerun failed tests** to
retry failures. Select a row for timings, output and stack traces. **Open
failure location** jumps to a reported source line when it belongs to the test
project. VSTest adapters can group parameterized cases by method. Rerunning
that row runs its data cases together.

Set a breakpoint in the editor and choose the bug icon beside a test to
debug it. The debugger opens when the test host attaches. Inspect locals,
step or resume there. Stop from either panel to end the run. Configure
**netcoredbg** in the .NET toolchain settings if it isn't on your PATH.

The explorer uses the selected SDK and the project's xUnit, NUnit or MSTest
adapter. Microsoft.Testing.Platform projects selected by `global.json` need
TRX reporting enabled. With the .NET 10 SDK, run the target once to obtain
individual test IDs. Existing Run Configurations and the Gradle **Tests** tab
remain available.

To exercise the adapters with both SDKs installed and NuGet packages available,
set `JETAPROG_DOTNET_TESTS=1` and run
`./gradlew :build-system:dotnet:jvmTest --tests '*DotNetTestClientTest'`.

To check breakpoints, local variables and stepping with both SDKs, set
`JETAPROG_NETCOREDBG` to the debugger executable path and run
`./gradlew :app:desktop:jvmTest --tests '*DotNetTestDebugTest' --tests '*DotNetBreakpointTest'`.

### AI integration
- Embedded **Model Context Protocol (MCP)** server exposing IDE tools, resources,
  and prompts to external AI agents (e.g. Claude)

- ACP agent workspace with session history, recovery, approvals, queues, checkpoints,
  Git worktrees, and change review
- Select **Claude**, **Codex**, **Kimi** or **Grok**, open **History**, then
  choose the tab with the agent's name. It lists conversations the agent exposes
  for this checkout. Kimi also checks its terminal history. Search filters the
  titles loaded so far. Use **Load more** for older sessions or refresh after
  changes in the terminal. **Resume** saves a local transcript and continues the
  original session. **New chat** opens a separate conversation.
  Removing a task from **Recent** or **Archived** affects only JetaProg.
  Provider deletion requires confirmation and can permanently remove the
  agent's copy. The local transcript remains. Agents without deletion support,
  including Grok 2.0.25, offer local removal only.
- Java agent edits use the target source set’s build level. Full-file approval prompts
  flag unsupported syntax and platform APIs. In approvals and `/review`, use the
  arrows beside the finding count to browse five findings at a time. Pages are
  independent for each file. Click a finding to jump to its line and column,
  including when no fix is available. The editor highlights the expression or
  feature token and shows the required Java version, including applicable preview
  options. For platform APIs it shows which target lacks the symbol. Press **Esc**
  or move the caret to clear the hint. Pending approvals open a separate **Proposed**
  editor tab. Edits there do not change the proposal or grant permission.
  After the agent finishes, links in `/review` open the matching project file.
  Changing pages closes that file's fix preview without
  writing or answering an approval. Choose **Preview fix** to compare
  the affected lines and see any remaining findings. For multiple findings,
  choose **Preview fixes together** and select locations from the displayed
  findings (up to five). JetaProg checks each change against the updated draft,
  skips overlapping or unverified edits, and shows the number of fixes included.
  **Write with fix** saves one correction. **Write with 2 fixes**, for example,
  saves both corrections in one write. **Write original** keeps the agent’s
  proposal and **Deny** rejects the write. **Close preview**
  leaves the request pending. External tools that only ask for permission can
  show a preview, but approving them authorizes their original request.
- Once the agent finishes, open `/review` and select **Agent changes**. Choose
  **Preview fix** for one Java finding or **Preview fixes together** for several
  in the same file. Use the location checkboxes to adjust the preview and review
  any remaining findings. **Apply 2 fixes**, for example, writes both corrections
  at once and rechecks the file. The file stays pending for Keep or Revert.
  **Cancel** leaves it unchanged. Use **Add to feedback** to
  request a revision, including when a fix cannot be verified or the affected
  lines exceed 8,192 characters. MCP clients can call `validate_java`
  with `path` and full `content` before writing. Checks cover selected syntax features
  and standard library symbols resolvable by the IDE's JDK. They may include existing
  issues. They do not run the project build or load project dependencies.
- ACP Stop cancels pending approvals/questions immediately and pauses queued work;
  steering redirects after the current tool, with bounded cancellation and visible delivery progress
- Agent-reported session titles, context usage/cost, notices, and compaction details;
  negotiated capabilities and payload-free diagnostics in the context inspector
- Structured agent forms with editable answers and explicit send/decline/cancel controls
- File and line-range review comments collected into an editable revision request;
  collected comments persist with the conversation draft
- [Configure MCP connections and tools](docs/how-to/mcp.md) in Settings → Tools.
  Choose which IDE tools and resources clients can use, review external servers
  for agent sessions, follow definitions and references, and track Gradle results by run ID.

### Java compatibility fixes over MCP

1. Call `validate_java` with the project-relative `path`, full proposed `content`
   and `"format": "json"`. Omit `format` for the original plain-text summary.
2. For one finding, call `java_quick_fix` with the same draft and its one-based
   integer `line` and `column`. For several findings, pass the report's `page`
   and its nonempty `fixLocations` array as `locations` to `java_quick_fix_batch`
   with the same draft. Columns count UTF-16 code units.
3. For an `available` result, match `sourceSha256` to the UTF-8 draft. Apply each
   item in `edits` in the listed order, replacing the zero-based UTF-16 range
   `[startOffset, endOffset)` with `newText`. Run `validate_java` again before
   using `write_file`. All three inspection tools leave files unchanged.

The JSON response arrives as MCP text and `structuredContent`. It includes the original `summary`, the
file's build `level` when known, and `sourceSha256` for drafts within the size
limit. Check `status` before using the results.

| Status | Meaning |
|---|---|
| `incompatible` | At least one unsupported feature or platform API was found. |
| `no_findings` | The checks that ran found no incompatibilities. |
| `unchecked` | Validation could not run. See `uncheckedReason`, for example `stale_model`. |

Check `platformApisChecked` separately. Syntax checks can run even when
`platformApiUncheckedReason` explains why API comparison was skipped.
`diagnostics` lists up to five findings in source order. `totalFindings`
counts all findings in the file. Each entry gives a `kind` (`syntax` or `platform_api`),
a feature or symbol, a message, line and column, and zero-based UTF-16 offsets
with an exclusive end. `canRequestFix` identifies candidates for verification.
Some candidates may have no safe replacement.

Both text and JSON validation accept a one-based `page` (default 1). JSON
includes `page`, `pageSize` and, when more findings exist, `nextPage`. For
example, if `nextPage` is 2, repeat `validate_java` with `"page": 2` and the
same path and content to inspect findings 6 through 10. Follow `nextPage` even
when `fixLocations` is empty. Restart at page 1 if the draft or build level
changes. Positions always refer to the full file.

For example, on a Java 8 source set, these arguments to `java_quick_fix_batch`
preview two local variable type replacements.

```json
{
  "path": "src/main/java/C.java",
  "content": "class C { void f() {\nvar n = 1;\nvar m = 2L;\n} }",
  "locations": [{"line": 2, "column": 1}, {"line": 3, "column": 1}]
}
```

Both fix tools return JSON as MCP text and `structuredContent`. A batch includes `before` and `after`
validation summaries and one entry in `results` per location, in request order.
Check each status. An `available` batch may skip overlapping or unverified fixes,
marked `no_fix`. Apply the single combined `edits` array once. A top-level
`no_fix` result has no edits.

The batch's `afterValidation` object has the same fields as `validate_java` in
JSON mode. It describes the draft after all returned edits. For another preview,
match the edited draft's UTF-8 hash to `afterValidation.sourceSha256`, then use
that draft and the new `afterValidation.fixLocations`. Earlier edits can shift
the remaining positions, so a batch with edits returns page 1 of the updated
draft. If you changed the draft separately, revalidate it first. A `no_fix`
batch keeps the requested page. Skip those locations and use `nextPage` if
present to check later findings.

A verified edit reduces compiler errors at the target release without adding
new ones in the isolated file check. The project build may still report other
issues.

### Project permissions and agent data
- Gradle discovery, sync and tasks share an approval prompt each time you open a Gradle project.
  Deny to keep editing without Gradle. Reopen to reconsider. This controls the IDE's Gradle
  integration, not commands you run in a terminal.
- Agent permissions, conversation history and checkpoints live under the IDE user directory
  in `config/projects/<SHA-256 of canonical project path>/`. Existing valid history records move
  there on first load. Review older checkout files if migration conflicts or fails.
- Each open project gets a fresh MCP credential. External clients can use the generated
  `mcp.json` in that private directory while the project is open. The IDE leaves the checkout's
  `.mcp.json` untouched. Remove stale JetaProg entries from older clients and reconfigure them
  to load the private file when connecting.

### Database tools
- PostgreSQL and StarRocks connection profiles, schema browsing, SQL execution,
  cancellation, and query results
- Passwords are supplied separately and are not persisted in connection profiles

### Workspace persistence
- Restores open tabs and their cursors, active tab, panel layout, tree expansion,
  recent files, and search/replace histories
- Unsaved document contents are not persisted as workspace state

### Extensibility
- VS Code-style plugin system with lazy activation and a typed plugin API
- Extension points and an application-wide message bus

---

## Tech stack

| Area | Technology |
|------|------------|
| Language | Kotlin 2.5.0 (JVM target 25) |
| UI | Compose Multiplatform 1.13.0 (Desktop) |
| Async | Kotlin Coroutines 1.11.0 |
| DI | Manual constructor injection |
| Serialization | kotlinx.serialization 1.13.0 (JSON settings/storage) |
| HTTP / WebSocket | Ktor 3.6.3 |
| Build | Gradle 9.9 (Kotlin DSL, version catalog, convention plugins) |
| Quality | ktlint, detekt, explicit API mode, all warnings as errors |

---

## Project structure

The codebase is a multi-module Gradle build organized by concern:

```
core/          common utilities, platform abstractions, project model,
               settings, lint, run configuration, database tools
editor/        text editing models, syntax highlighting, Tree-sitter abstractions
lsp/           Language Server Protocol — protocol types, client, embedded server
dap/           Debug Adapter Protocol — protocol, client, service
mcp/           embedded MCP server (desktop tools are registered by app/desktop)
plugins/       plugin API, runtime, support, and bundled language plugins
build-system/  Gradle, CMake, Cargo, .NET, Meson, Python, and server runners
app/desktop    Compose Desktop application (UI shell, editor, dialogs)
docs/          public tutorials, how-to guides, reference and explanations
```

---

## Getting started

### Prerequisites
- **JDK 25 LTS** (the configured Gradle/Foojay toolchain provisions it automatically when needed)
- No separate Gradle install needed — use the included wrapper (`./gradlew`)

### Build & run

```bash
# Build the entire project
./gradlew build

# Run the desktop application
./gradlew :app:desktop:run

# Create a native distribution for the current OS (DMG / MSI / DEB)
./gradlew :app:desktop:packageDistributionForCurrentOS
```

### Testing & quality gates

```bash
# Run all tests
./gradlew test

# Run rendered Compose interaction tests and capture UI review artifacts
./gradlew :app:desktop:uiTest

# Lint and static analysis (both must pass — warnings are treated as errors)
./gradlew ktlintCheck detekt

# Auto-format
./gradlew ktlintFormat
```

The optional Python integration tests use absolute executable paths in
`JETAPROG_TEST_RUFF`, `JETAPROG_TEST_PYTHON` (with pytest and debugpy) and
`JETAPROG_TEST_PYRIGHT` (the `pyright-langserver` executable).

---

## Architecture

- **MVI** (Model-View-Intent) for all UI state: immutable state, sealed intents/effects,
  and `StateFlow`-based view models.
- **Plugin system** modeled on VS Code: plugins implement an `activate` / `deactivate`
  lifecycle and register language features, commands, and build providers through a
  typed `PluginContext`.
- **Hybrid language services**: UI-centric features can run in-process for low latency
  while heavier analysis is delegated to an LSP server.
- **Desktop editor storage** currently uses whole strings and snapshot-based undo.
  Piece-table utilities exist in `editor/core` but are not used by the desktop editor.
  Highlighting is disabled for documents over 1,000,000 characters; large-file editing
  performance is not guaranteed.

---

## Feature limits

- Tree-sitter interfaces and lexer adapters exist, but no native parser is connected
  to the desktop editor. Highlighting currently uses the lexers described above.
- Docker configurations are retained for compatibility but cannot be run or debugged.
- Plugin marketplace, third-party installation, and update delivery are not implemented.
  Update-policy controls are disabled; bundled plugins can be enabled or disabled.
- Symbol-aware rename is available for Kotlin. Extract/move/inline refactorings and
  super-symbol navigation are not implemented. External LSP call/type hierarchy
  fallback is not connected.
- Non-JVM debuggers and external language servers require separate installations.
  Availability of a plugin does not guarantee identical capabilities across languages.
- Remote development and multiple application windows are not implemented.
- ACP remains on protocol v1. URL elicitation, pattern-constrained forms, and draft v2
  lifecycle support are unavailable. Forms support flat primitive and enum fields.
  Oversized frames or notification backlogs disconnect explicitly; accepted text is
  batched for display without truncating the saved transcript.

Normal verification includes Compose UI tests, but excludes real-provider agent recovery.
Use `./gradlew :app:desktop:liveAgentRecoveryTest` explicitly for that integration test;
external database/server/toolchain and cross-platform compatibility need separate validation.

## Roadmap

- [x] Full debugger UI on top of the DAP foundation
- [x] Version control (status, diff, stage, commit) integration
- [x] IDE test runner with a results tree
- [x] Additional language plugins (Go, TypeScript, C/C++)
- [ ] Symbol-aware refactorings beyond Kotlin rename (extract, move, inline)
- [ ] Plugin marketplace and third-party plugin installation
- [ ] Remote development and multi-window support

---

## License

Released under the [MIT License](LICENSE).

Copyright (c) 2026 Aleksandr Pavlov &lt;ckidoz@gmail.com&gt;
