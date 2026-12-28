# Write and debug DotProlog

## Create a console application

Choose **New Project → DotProlog**, enter a project name and root namespace,
then choose `net10.0` or `net11.0`. JetaProg writes a console project and
`main.pl`. Creating the files requires no template installation. To build,
install a compatible .NET SDK and allow NuGet to restore the project's
pinned DotProlog packages. See [DotProlog's SDK requirements](https://github.com/kidoz/dotprolog#net-versions).

Open an existing `.dplproj`, a solution or a folder to work with an existing
project. Search for **DotProlog** in the command palette. **List Projects**
shows the detected projects. **Restore Project**, **Build Project**,
**Run Project**, **Test Project** and **Publish Project** use the .NET CLI.
Select the startup project in a solution with multiple applications.

## Choose between Prolog and Perl

JetaProg checks the interpreter line and the first 8,192 characters of a `.pl`
file for Prolog or Perl statements. Ambiguous files default to DotProlog.
Use `.pro` for Prolog or `.pm` for a Perl module. Perl support includes
syntax highlighting and line comments.

Click **DotProlog** or **Perl** in the status bar of a `.pl` file to choose
the language for that tab. The choice survives edits and reloads. Select
**Auto-detect** to check the current buffer again. Closing the tab or saving
under a new name also resets the choice.

## Set up the language server

Highlighting, comments, snippets and symbol lookup work offline for Prolog `.pl` and `.pro` files,
`.dpli` contracts and `.dplmap` shared mappings. For example, type `clr_`
in a mapping file to complete a record declaration. The MSBuild editor
recognizes `.dplproj` and completes Prolog items and language modes.

For live diagnostics, completion, hover, navigation, rename, a REPL and source
debugging, use [DotProlog's language server](https://github.com/kidoz/dotprolog/blob/main/docs/how-to/install-language-server.md).
From a checkout of DotProlog, build it once.

```sh
dotnet build src/DotProlog.LanguageServer
```

In **Settings → Languages & Frameworks → .NET**, set **DotProlog language
server** to the absolute path of
`src/DotProlog.LanguageServer/bin/Debug/net10.0/dotprolog-lsp.dll` or a native
`dotprolog-lsp` executable. With the path blank, JetaProg looks for an absolute
path in `DOTPROLOG_LSP` and then for `dotprolog-lsp` on the host search path.
The managed DLL requires the .NET 10 runtime. Use **.NET CLI** to select the
host for the DLL and MSBuild.

Open a Prolog file and trust the workspace to start analysis. One server handles
all Prolog buffers in the window. It uses the DotProlog startup project or the
only DotProlog project in scope. To work on one of several libraries, open its
`.dplproj` directly. Project analysis uses the Debug configuration and the
project's language mode, flags and source items. If no project is selected
or evaluation fails, loose-file analysis uses Modern mode by default.
Enable **Use strict ISO mode for loose Prolog files** to change it.
After repairing a missing SDK or package, choose **Restart Language Server**.

## Run, query and debug

| DotProlog command | Behavior |
| --- | --- |
| Run Current File | Runs the active `.pl` in a terminal, including initialization goals. Falls back to `dotnet prolog run` if the language server is absent and DotProlog.Tool is installed. |
| Open REPL | Opens an empty interactive prompt. |
| Consult Current File | Loads the active `.pl` and its includes in a REPL without executing initialization goals. Enter `main.` to call the example. Use `:reload` after saving or `:quit` to exit. |
| Debug Current File | Starts the source adapter on the active `.pl` using the loose-file mode. |
| Debug Project Sources | Starts the source adapter with the selected project's evaluated sources. |

Set a breakpoint on a clause or goal, start source debugging, then inspect
the call stack and variables or step through the goals. Use **Run Project**
for the compiled application with generated CLR bindings. The ordinary
**.NET Debug** configuration still targets the compiled assembly.

## Run predicate tests

For a project created with `dotnet new prolog-test`, keep the template's
`global.json` setting for `Microsoft.Testing.Platform` at the solution root.
Choose **Sync .NET**, then open **Tests** to discover `test_*` predicates of
arity zero. Run the entire target, select one predicate or rerun failures.
JetaProg reads the platform's detailed English output for these projects.
The default DotProlog test project does not include a TRX reporter.
