# Use C# and the .NET ecosystem

JetaProg bundles a .NET plugin with Roslyn LSP, `dotnet` CLI integration, netcoredbg debugging,
Solution Explorer, test runner and an .NET bottom workbench. This guide covers toolchain setup,
editing, debugging, NuGet and EF Core tools, coverage, watch and endpoints.

## Set up Roslyn, debugger, formatter and decompiler

Open **Settings → Languages & Frameworks → .NET** (User scope):

- Leave **.NET CLI**, **Roslyn language server** or **.NET debugger** blank for automatic detection,
  or enter an absolute path. Click **Check tools** to probe `dotnet --list-sdks`.
- Click **Install Roslyn** to install the official `roslyn-language-server` tool into JetaProg's
  managed tools directory (`~/.jetaprog/tools/roslyn`) without changing global tools. Roslyn requires
  **.NET SDK 10 or later** and a .NET 10 or later runtime. JetaProg downloads version `5.13.0-1.26514.10`
  and its platform package from NuGet.org, checks both SHA-256 hashes, and installs from an
  isolated local feed. It checks the installed files before selecting the executable. Repeating
  the install verifies that version again. If verification fails, the IDE leaves existing files
  in place. Check `~/.jetaprog/logs/jetaprog.log` for timestamped `Roslyn installation` events.
  Roslyn starts with telemetry disabled (`--telemetryLevel off`) and logs written to a temporary log directory; adjust
  **Roslyn log level** (default `Warning`) if you need more detail.
- Click **Download netcoredbg** to fetch the official `netcoredbg` release archive from GitHub into
  `~/.jetaprog/tools/netcoredbg`. You can also unpack netcoredbg yourself and point to its executable.
- **CSharpier formatter** defaults to `dotnet-csharpier` found in `~/.dotnet/tools` or `PATH`.
  **ILSpy decompiler (`ilspycmd`)** defaults to `ilspycmd` in the same locations.
- Enable **Show inline type and parameter hints** to request Roslyn inlay hints (JetaProg passes the
  `inlay_hints.*` configuration options that enable type and parameter hints in Roslyn). Enable
  **Format C# on save** to format C# files with CSharpier (falling back to Roslyn) before writing.

If Roslyn is not installed, **Solution Explorer** shows a warning banner with a button that opens
these settings.

## Language features and Razor

Run **Sync .NET** and approve trust for the solution to evaluate MSBuild and start Roslyn for open C#
files (`.cs`). Files in a synced project that failed MSBuild evaluation still fall back to
project-directory ownership so Roslyn can try loading them, and `.csx` scripts inside the solution
root are routed when a solution is synced. Without trust/sync, Roslyn stays idle and offline lexers
and MSBuild validation keep working.

- **C#**: completion, hover, signature help, Go to Definition, Find References, pull diagnostics,
  reviewed **Shift+F6** rename, quick fixes and refactorings, document formatting, inlay hints and
  semantic tokens (merged over base syntax highlighting).
- **Razor** (`.razor`, `.cshtml`): opens as the `razor` language with Razor syntax highlighting
  (directives, tags, Razor comments, `@code` and `@{ }` C# blocks). With a synced solution containing
  the owning Razor/ASP.NET Core project, Roslyn serves Razor document symbols and C# LSP features.
  Razor directive and common tag completions are also offered locally.
- **Code actions**: **Alt+Enter** merges Roslyn code actions and local assists. Roslyn's **Sort Usings**
  and **Remove unnecessary usings** edits are resolved on demand. Local assists add a missing
  `using` directive for common .NET types (`Add using System.Collections.Generic`, etc.) when the type
  is not already imported or declared in the file. Client-only VS Code extension commands (such as
  `roslyn.client.*` Fix All wrappers) are filtered out of the menu.
- **.csproj / Directory.Packages.props**: `<PackageReference ... Version="...">` (and `PackageVersion`)
  completes package versions from the NuGet v3 flat container API. Other tag, attribute and TFM
  completions continue to come from the MSBuild completer.
- **.editorconfig**: `indent_style`, `indent_size`/`tab_width`, `trim_trailing_whitespace` and
  `insert_final_newline` are read from closest-to-root `.editorconfig` files and applied to Format
  Document options and save-time whitespace handling. Format C# and Razor documents via CSharpier or
  Roslyn first; other languages keep their existing formatters.

## Complete C# code from your solution

After **Sync .NET**, open a C# file in an evaluated project. Type a prefix or press **Ctrl+Space**
for ordinary completion. If two types have the same name, check the namespace beside each entry.
Choosing an unimported type applies the `using` edit supplied by Roslyn.

With the IntelliJ keymap, press **Ctrl+Shift+Space** for **Smart Completion**. For example, if
`customerName` is a string and `customerId` is an integer, type `string title = cust` and invoke
Smart Completion. The list narrows to compatible suggestions such as `customerName`. Automatic
completion moves compatible entries up while keeping the other suggestions available.

The editor checks values and method return types against the expected type in declarations,
assignments, arguments and returns. This includes referenced C# projects and unsaved editor changes.
On first use, JetaProg builds a temporary local helper using the .NET SDK's Roslyn workspace tools.
The project files and package references stay unchanged. Ordinary completion remains available
while the helper loads, when SDK tools are missing or when the compiler cannot identify a match.

## Open a C# definition in a library

Place the caret on a type or method and use **Go to Declaration**. A symbol in your solution opens
in its source file. For framework and NuGet symbols, JetaProg asks Roslyn for original source
through Source Link or embedded sources when available. Roslyn can also supply generated or
decompiled C# in a read-only tab. Use **Go to Declaration** again inside that tab to follow another
symbol while the same Roslyn session is active.

If Roslyn supplies no location for a type, JetaProg can use `ilspycmd` to search referenced NuGet,
output and runtime assemblies. The resulting read-only snapshot supports viewing the type.
The `dotnet.decompileType` command also accepts a type name or uses the word at the caret.

## Debug ASP.NET Core and attach to a running process

In **Run Configurations** for a **.NET Debug** configuration:

- **Launch profile** names a profile from `Properties/launchSettings.json`. Its
  `environmentVariables` and `applicationUrl` (mapped to `ASPNETCORE_URLS` unless set explicitly) are
  merged into the debug environment, and `commandLineArgs` are used when Program arguments are empty.
- **Build missing output before debugging** (default on) builds the project when the target DLL does
  not exist yet; temporary gutter configs still build first. Program arguments and environment from
  the configuration override profile values.
- **Attach to PID** attaches netcoredbg to an already running process ID instead of launching.
  Stopping an attached session disconnects without terminating the debuggee.
- **Console** selects `internalConsole` (default), `integratedTerminal` or `externalTerminal`.

Only `"commandName": "Project"` launch profiles are used for `dotnet run --launch-profile`. IIS Express
and Docker profiles are not started by `dotnet run`; use a Project profile or your own container/CLI
run configuration.

## .NET bottom workbench

Open the **.NET** tab in the bottom panel (or **View → .NET**) and pick a sub-tab:

- **NuGet & Tools**: scan outdated and vulnerable packages (top-level and transitive) from configured
  feeds, upgrade top-level outdated packages to the latest version, inspect NuGet sources
  (`NuGet.Config` add/update, enable/disable, remove), load a transitive graph node summary from
  `obj/project.assets.json`, restore and list local tools from `.config/dotnet-tools.json`
  (**Restore local tools**), and list/install/update/uninstall global `dotnet` tools.
- **EF Core**: choose a `.csproj`, list DbContexts and migrations, add/remove migrations (by name),
  update the database, generate an idempotent SQL migration script into the preview pane, and run
  `dbcontext scaffold` from a connection string and provider package into `Models/`. Commands run
  `dotnet ef`, which resolves a local tool manifest first — pin `dotnet-ef` in `.config/dotnet-tools.json`
  matching your project's `Microsoft.EntityFrameworkCore` version (for example via **Restore local tools**
  after adding the pin) to avoid a major-version mismatch with a global `dotnet-ef`.
- **Coverage**: run tests with the XPlat Coverlet collector (`--collect:XPlat Code Coverage`), view
  aggregate and per-file line coverage plus uncovered line numbers, and click a file row to open it at
  its first uncovered line (or use **Next uncovered**). Reference `coverlet.collector` in the test
  project and keep production types in a referenced library assembly (the .NET SDK excludes test
  assemblies themselves from coverage).
- **Watch**: start `dotnet watch run` or `dotnet watch test` on the selected C# project, watch streaming
  output in the panel, and stop the watch host and its child processes cleanly.
- **Endpoints**: scan C# sources for minimal API mappings (`MapGet`, `MapPost`, `MapPut`, `MapDelete`,
  `MapPatch`, including `MapGroup` prefixes) and MVC `[Route]`/`[Http*]` attributes. Set **Base URL**
  (or use launch profile ports), open the source line, open the request in HTTP Client, or send it.
- **HTTP Client**: pure-JVM HTTP runner (no Python interpreter needed). Load the first request block
  from an `.http` file (supports `###` request separators, `@variable = value` definitions and `{{var}}`
  substitution), edit method, URL, headers, body and optional Bearer token, and inspect response
  status, headers and body.

## Visual Basic and F#

- `.vb` files open with Visual Basic syntax highlighting, and `.vbproj` targets are recognized for
  run and test project execution via the `dotnet` CLI. The standalone `roslyn-language-server` tool
  does not load VB source compilations into its LSP workspace projects, so VB IntelliSense/navigation
  via that server is not routed (only C# and Razor documents are routed to Roslyn).
- `.fs`, `.fsx` and `.fsi` files open with F# syntax highlighting, and `.fsproj` targets are
  recognized for run and test execution via `dotnet`. F# Language Server (`fsautomation`) is not
  bundled; F# code assistance beyond highlighting/MSBuild/run is not provided out of the box.

## Shortcut reminders

Shortcuts depend on your keymap preset (IntelliJ is the default). Use action IDs and resolved keymap
bindings in **Settings → Keymap** for Format Document, Quick Fixes (`Alt+Enter` on the IntelliJ preset),
Rename (`Shift+F6` on the IntelliJ preset) and Run/Debug actions.
