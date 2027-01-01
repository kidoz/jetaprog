# Changelog

## Unreleased

### Added

- [Check symbol impact and related tests](docs/how-to/mcp.md#check-symbol-impact-and-related-tests)
  through three compact MCP queries.
- Discover Java and Kotlin callers for reviewed edits, extract an interface,
  introduce a parameter or move a supported function between saved files.

- Use `language_batch` with `auto` to gather bounded context from related
  files. [Compare automatic and explicit queries](docs/how-to/mcp.md#combine-language-queries).
- [Review compiler-checked Java and Kotlin edits](docs/how-to/mcp.md#compile-a-java-or-kotlin-refactoring)
  with optional caller files and overload resolution.
- Request semantic token deltas from supporting language servers and reuse
  diagnostic result IDs across document revisions.

- Poll MCP file diagnostics, unused-symbol findings and semantic tokens for
  [changes since a revision](docs/how-to/mcp.md#track-changes-in-language-reports).
  Compact discovery suggests queries for the active selection and caret.
- Preview typed and localized refactorings through MCP. For simple Java and Kotlin
  integer functions, JetaProg can also offer local edits when the language server
  has no matching edit. See [review and apply language edits](docs/how-to/mcp.md#review-and-apply-language-edits).
- Connect to Claude Code and Codex through built-in Kotlin ACP adapters
  with streaming, tool approvals, model selection and session recovery.
  See [adapter setup](docs/how-to/acp-adapters.md).
- Edit .NET projects, shared props, classic and XML solutions, and solution filters with
  syntax highlighting, inline checks, completion, hover help and navigation to referenced
  files. Review SDK diagnostics after .NET sync or build.
- Open an Arch Linux `PKGBUILD` to see syntax highlighting and inline errors for
  package metadata, missing packaging functions, and invalid checksum arrays.
- In Version Control, right-click a selected file or use its revert icon to
  review and revert all selected files together. Staging checkboxes are separate
  from the selection.
- In the Project tree, Ctrl-click or Command-click to toggle files and folders.
  Shift-click or use Shift with the arrow keys to select a range. Press Delete
  or Command-Backspace to review the selection before permanently deleting it.
- Choose **File → Recent Projects** to reopen a project in the current window or
  a new one. **File → New Window** opens another Welcome Hub. Selecting a project
  that is already open brings its window forward.
- Search recent projects in the Welcome Hub. Use the arrow keys to select a project
  and Enter to open it.
- The editor supports syntax highlighting, code completion, inline diagnostics,
  symbol navigation, and Kotlin rename. Bundled language plugins can also connect
  to external language servers.
- Run builds and tests from the IDE, inspect results in a test tree, and debug
  JVM applications with breakpoints, watches, and inline values.
- Review diffs, stage files, commit changes, switch branches, and browse Git history
  from the workspace.
- Browse PostgreSQL and StarRocks schemas and run queries in SQL consoles with
  schema-aware completion.
- Connect external AI agents through the embedded Model Context Protocol (MCP)
  server to inspect project files, search code, and check diagnostics.
- In the agent panel, queue prompts, steer a running task, and review changes
  one hunk at a time. Collect line comments into a single revision request.

### Changed

- JetaProg has moved from MIT to the [Apache License, Version 2.0](LICENSE).
  Versions already released under MIT remain available under those terms.
- The desktop app now uses Compose Multiplatform and Material 3 version 1.13.0.
- JetaProg now builds and runs on JDK 25 LTS. Desktop packages bundle the Java 25 runtime.
- Find in Files groups matches by file, shows surrounding text, and reports both
  the match count and the number of files.
- Build and run output now appear in separate panels. The Problems view combines
  build and compiler diagnostics.
- Prompt starters now fill the agent draft so you can edit them before sending.

### Fixed

- The agent menu now finds Claude Code and other tools installed in `~/.local/bin`
  even when the desktop launcher omits that directory from `PATH`.
- The new project wizard validates settings before creating folders.
- Settings now ask for confirmation before discarding unsaved edits.
- Saving through a symbolic link preserves the link and updates its target.
- The terminal keeps your scroll position when new output arrives while you
  are reading earlier lines.

### Security

- JetaProg asks for approval before Gradle discovery, sync, or task execution
  each time you open a project. You can decline and continue editing.
- Agent permissions, history, and checkpoints now live in the IDE user directory.
  Valid history records migrate on first load.
- Each open project gets a fresh MCP credential. If your client uses the
  checkout's `.mcp.json`, switch it to the private `mcp.json` described in
  [Project permissions and agent data](docs/reference/ide.md#project-permissions-and-agent-data).
