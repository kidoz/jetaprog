# Save scratches, notes and snippets

Open a project and choose **View → Scratches & Notes**. In the bottom panel,
use **New** beside the scope you want.

| Scope | Where you can find the item |
| --- | --- |
| **This Project** | Whenever you open this same project, including after a restart |
| **All Projects** | In every project using this local JetaProg profile |

Use **View → Quick Note** to start typing immediately in a project note.
The first nonblank line appears as the title until you type one in the title
field. Changes save automatically. Check the **Saved** indicator at the bottom
of the panel. If a save fails, keep the window open and choose **Retry Save**
or copy the text.

## Choose what to save

- **Note** supports Markdown. Choose **Preview** to read the rendered note,
  or use the language menu at the bottom to switch to plain text.
- **Scratch** holds an experiment, sample data or a command. Choose a language
  for highlighting. Text over 100,000 characters stays editable without
  highlighting. The panel does not run code or commands.
- **Snippet** lets you insert reusable text into the active editor.
  Place the caret or select text to replace, right-click and choose
  **Insert Snippet…**. Pick a matching snippet and click **Insert**.
  Plain Text snippets work in every language. Dollar signs and placeholders
  are copied literally. One Undo reverses the insertion.

To keep existing code, select it in the source editor, right-click and choose
**Save Selection As…**. Choose the scope and kind. The original code stays in
place. Project notes captured from project files include a link to the original
file and line. The line number stays fixed when the file changes.

## Find, move or export

Search titles and contents with **Search title or text**. Use **Filter** to
narrow the list by kind or language. Star frequent items to keep them above
recently edited items in their group.

- Use **More → Move to All Projects** or **Move to This Project** to change
  visibility. Moving a linked project note to All Projects removes its link
  after confirmation. Review the text for project details before moving it.
- Use **More → Export Copy to Project…** and enter a new file path relative
  to the project root, such as `docs/release.md`. The folder must exist.
  The original stays in the library and existing files are never overwritten.
- Use **More → Delete** to remove an item. **Undo Delete** restores the last
  deletion until you dismiss the notice, delete another item or close the project.

## Storage and privacy

Both scopes use local JSON files outside the checkout. The library editor
stays separate from source tabs, project search, automatic agent context and
the MCP active document. Inserting or exporting text puts that copy into the
project where normal project access applies. These files are not encrypted
secret storage.

Under the IDE user directory, global entries use `config/library/`. Project
entries use `config/projects/<project key>/library/`. The key is based on
the canonical project path, so a moved checkout or a separate worktree gets
its own group. All Projects does not sync across machines or share with
teammates. If two windows save conflicting changes, look for a recovered
copy under This Project.
