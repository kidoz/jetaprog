# Refresh code navigation and search results

JetaProg normally picks up saved edits, file moves and branch changes
automatically. If Go to Symbol still points to an old declaration or Go to
File misses a moved folder, refresh the active project.

1. Choose **Build → Rebuild Project Indexes** or run **Rebuild Project
   Indexes** from the command palette.
2. Wait for **Project indexes refreshed**.
3. Run the search again. The first file or text search may take longer
   while JetaProg rebuilds its in-memory data.

This refreshes the local symbol indexes you have used and clears cached
file lists, text filters and saved Python, JavaScript and TypeScript syntax
data. It also removes saved navigation links for these languages and Kotlin.
It leaves unsaved edits, search history and other projects alone.
It does not run the build or restart language servers.

## If a result is still missing

- **Unsaved text** — Local symbol navigation can see edits in open tabs.
  **Find in Files** reads saved files. Save the document and search again
  to find the same text on disk. See [automatic saving](autosave.md).
- **File scope** — Find in Files skips files over 2 MiB and directories
  such as module build output and `node_modules`. A package named `build`
  under `src/main/kotlin` or `src/main/java` remains searchable.
- **Symbol support** — A file can contain a name without declaring it.
  Try Find in Files for references, comments, strings and languages without
  a symbol extractor or an active language provider.
