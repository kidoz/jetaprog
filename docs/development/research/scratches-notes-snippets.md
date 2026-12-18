# Scratches, notes and snippets across projects

Research and original proposal for JetaProg · 18 December 2026

See the [user guide](../../how-to/scratches-notes-snippets.md) for what shipped in the desktop app.

Give developers one **Scratches & Notes** tool window. Let them choose what to
save and where it appears independently. A SQL query might be useful in every
project, while a query that references one customer's schema should stay with
that project. Both should survive closing the editor.

## What other IDEs do

| Workflow | Evidence | Lesson for JetaProg |
| --- | --- | --- |
| Experiment with code or data | [IntelliJ IDEA scratch files](https://www.jetbrains.com/help/idea/scratches.html) live in the IDE configuration directory and appear across projects. Users can start from a selection, change language, run supported code and move a draft into the project. | Keep capture fast. Make project visibility a separate choice from language. |
| Jot something down | [IDEA scratch buffers](https://www.jetbrains.com/help/idea/scratches.html) cycle through five plain-text slots and offer to clear a reused slot. Renaming a buffer protects it from reuse. | Keep the one-action entry point. Never recycle a saved note. |
| Reuse code | IDEA can [turn a selection into a live template](https://www.jetbrains.com/help/idea/creating-and-editing-live-templates.html). [Live templates](https://www.jetbrains.com/help/idea/using-live-templates.html) support abbreviations, variables and Tab navigation. [Sharing](https://www.jetbrains.com/help/idea/sharing-live-templates.html) uses IDE settings, sync or export. | Start with exact insertion. Make template syntax opt-in. |
| Remember why a line matters | [IDEA bookmarks](https://www.jetbrains.com/help/idea/bookmarks.html) accept short descriptions. The third-party [Agent Code Notes plugin](https://plugins.jetbrains.com/plugin/17501-agent-code-notes/versions/stable/1236761) supports project notes with relative links to code. | A note can point back to source without adding a comment to the file. |
| Share a snippet with a team | [VS Code snippets](https://code.visualstudio.com/docs/editing/userdefinedsnippets#_project-snippet-scope) can be personal or stored under a project's `.vscode` directory. Language filtering works in either case. | Treat putting content in a checkout as a separate, explicit export. |

## Proposed first release

Show **This Project** and **All Projects** as two groups. Each group can hold
all three kinds of item. Display the scope in the editor and search results.

| Kind | This Project | All Projects | Main action |
| --- | --- | --- | --- |
| Scratch | An API response for a failing test | A sample JSON document for testing parsers | Edit with syntax highlighting and change the language |
| Note | Steps to reproduce a bug, with a file and line link | A release checklist or useful commands | Write plain text or Markdown and find it later |
| Snippet | A test fixture using this project's helpers | A reusable logging statement | Preview, copy or insert at the caret |

**This Project** is the default when a project is open. **All Projects** means
the same user's local IDE profile. Neither scope writes into the repository,
syncs to other machines or shares content with teammates.

1. **Capture.** Run **Quick Note** and type immediately. Use the first nonblank
   line as the initial title. From selected code, choose **Save Selection As**
   and pick a kind and scope. Suggest the source language for code. Leave the
   original selection intact.
2. **Find and reuse.** Search titles and contents across both visible groups.
   Filter by kind or language, pin frequent items and sort the rest by recent
   edits. **Insert Snippet** shows language matches and unrestricted snippets,
   with project entries first. Show both results when names collide.
3. **Keep or move.** Autosave, show failed saves and retain unsaved edits for
   retry. Support rename, undo delete and **Move to All Projects** or **Move to
   This Project**. Preview any project links before broadening visibility.
   **Export Copy to Project** writes an ordinary file at a chosen path and
   leaves the personal item intact.

For example, save a failing response as a project JSON scratch. Remove customer
data, select the reusable fragment and save it as an **All Projects** snippet.
In a second project the fragment is available for insertion. The original
response stays in the first project.

## Where this fits in JetaProg

- **Storage.** Follow [ProjectUserData.kt][data] for the private directory and
  canonical project key. Proposed paths under the IDE user directory are
  `config/library/` and `config/projects/<key>/library/`. Use stable IDs so
  renaming a title preserves links. A moved checkout or a separate worktree
  gets a different key. Offer explicit reassociation for moved projects.
- **Sessions.** Share one application-level store across windows and bind the
  project store to [ProjectSession][session]. Its current workspace save path
  records file tabs and recent paths in the checkout. Keep private tab IDs,
  search history and restore state in user storage. Detect concurrent changes
  before replacing a newer edit in another window.
- **Editor privacy.** [IDE MCP resources][mcp] expose open tab names and the
  active document's content. [Agent editor context][agent] accepts external
  file paths. Filter private items from both, including unsaved edits. Keep
  them out of workspace search, indexing and language servers by default.
  Inserting text into a source file makes that copy ordinary project content.
- **Snippet fidelity.** [EditorViewModel][editor] uses [SnippetExpander][expander]
  for completion items. It discards placeholder defaults and resolves a single
  caret. Insert saved text literally in one undo step, preserving strings like
  `$1` and `${1:name}`. Add editable template fields separately.

Defer running scratches, template abbreviations, device sync and team libraries
until capture, recovery and scope isolation work reliably.

## Acceptance checks for a future implementation

- Save six notes, close all tabs and restart. All six remain searchable.
- Open projects A and B together. A private entry from A never appears in B's
  search, recents, snippet picker or restored tabs. A global edit appears in
  both windows. Conflicting edits preserve both versions.
- Move a global item into A. Check that B drops its cached result and open view.
  Simulate a failed move and verify that the source survives.
- Open a private note. Check MCP responses, agent context and workspace state
  for its title, path and text. Verify that only explicit export creates a
  project file.
- Insert a multiline snippet containing dollar signs. Verify exact text and
  undo the entire insertion once.

[data]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/agent/ProjectUserData.kt
[session]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt
[mcp]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/mcp/IdeMcpTools.kt
[agent]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/AgentEditorContext.kt
[editor]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/EditorViewModel.kt
[expander]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/completion/SnippetExpander.kt
