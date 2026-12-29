# Change keyboard shortcuts

1. Open **File → Settings → Keymap**. Choose **User** for all projects or
   **Workspace** for the current project.
2. Select **IntelliJ IDEA** (default), **VS Code**, **JetaProg Classic** or a named
   preset. The list previews your changes immediately. Classic uses JetaProg's previous layout.
3. Filter by action or shortcut. Select **Add** to keep the current shortcuts, or
   **Modify** beside the one you want to replace. Press a key combination or function key.
   For a sequence, check **Two steps** before pressing either combination.
4. If a shortcut is already taken, review the affected actions and choose
   **Reassign** to move it. You can also record a different shortcut or press
   **Esc** to cancel without changing any bindings.
5. Choose **Apply** to try your changes or **OK** to save and close Settings.

The first shortcut appears in menus. **Remove** deletes the selected shortcut.
Removing the first promotes the next one. Removing the last leaves the action
**Unassigned**, including after you save and reopen Settings. Choose **Modify**
to assign a new shortcut or **Reset** to restore the preset or inherited bindings.

The three built-in layouts share your overrides. Switching to a named preset
uses its own shortcuts. If a custom shortcut takes a key from a new layout,
filter for **Unassigned** to find the action that needs a new key.

## Undo and redo pending changes

Use the **Undo keymap change** and **Redo keymap change** arrows beside the
preset selector. While the Keymap panel has focus, press **⌘Z** and **⇧⌘Z**
on macOS or **Ctrl+Z** and **Ctrl+Shift+Z** on Windows and Linux. Text fields
keep their own editing shortcuts. The recorder and **Find by Shortcut** still
accept these combinations as input.

Each reassignment or **Reset All** counts as one edit. You can also undo preset
changes, including deleting a named preset. Other Settings panels keep their
pending changes. A new keymap edit clears redo.

History holds the last 100 edits in the current scope. Applying changes,
closing Settings or switching scopes clears it. Undo does not change files
you exported.

## Compare presets

Choose **Compare…** to see two presets side by side without switching your
active preset. The left column starts with the current layout, including
pending edits. For a named preset, the right column starts with its base
layout. Use either selector to choose another preset or the arrows to swap
the columns.

The comparison uses the shortcuts available in the current scope. It includes
shared built-in overrides, inherited bindings and any action that loses a
shortcut to a conflict. The order of alternative shortcuts matters because
the first one appears in menus.

- **Differences only** starts checked. Clear it to see matching actions too.
- Search by action name or shortcut in either column. **Unassigned** finds
  actions with no active shortcut on at least one side.
- Choose **Back to Keymap** or press **Esc** to return to your original filter.
  Browsing and swapping presets leave your pending changes intact.

### Copy shortcuts between presets

For one action, click the arrow pointing **toward the destination**. If the
source has alternatives, choose one shortcut or **All shortcuts** in the preview.

For several actions, check the rows you want or use the header checkbox to
select all differences matching the current filter. Changing the filter keeps
your selection. The count shows how many selected actions are hidden. **Clear**
removes the entire selection, as does changing or swapping presets. Choose
**Copy left** or **Copy right** to preview all selected actions, including
hidden ones and their alternative shortcuts.

In **Auto-resolve**, choose how to handle conflicts and check **After copy**.

| Preference | Result |
| --- | --- |
| **Manual** (default) | Replace each destination list with the selected source shortcuts. An unassigned source clears the destination. Check **Keep existing shortcuts** to append alternatives and skip removals instead. |
| **Prefer destination** | Keep existing shortcuts, append compatible alternatives and skip removals. For example, if **F4** is already bound, JetaProg omits **F4, X** and can still add a free **F7**. |
| **Prefer source** | Put source shortcuts first, reassign conflicts and retain compatible destination alternatives. An unassigned source clears the destination. |

You can adjust individual rows with **Replace**, **Keep both**, **Source first**
or **Skip**. In a batch, uncheck any alternatives you want to leave out.
Both automatic preferences respect explicitly skipped rows and excluded
shortcuts. Switching back to **Manual** restores your earlier choices. Editing
a row in an automatic preview switches to **Manual** with that proposal as
the starting point. **Reset choices** restores the original selection.

Review other actions that would lose or regain a shortcut. Resolve any rows
marked **Conflict** before confirming. Choose **Copy shortcuts** to confirm,
**Reassign and copy** to move conflicting shortcuts, or **Unassign** to clear
shortcuts. **Esc** or **Cancel** returns to the selection without making changes.
**Undo keymap change** reverses the entire batch in one step, including
reassignments and any new preset. **Redo keymap change** restores it.
Choose **Apply** or **OK** to save.

A local named destination is updated in place. For a built-in or inherited
destination, the preview shows the name of the single local preset created
for the batch. This keeps shared overrides and the parent preset intact.
The new preset appears in the destination column. To activate it, return
to **Keymap** and select it from the preset list.

### Export selected differences

1. In **Compare…**, check the actions to share. The header checkbox selects
   all differences matching the current filter. Selections hidden by a later
   search are included too.
2. Choose **Export…**. Under **Export from**, choose the left or right preset.
   The preview shows each selected action's shortcuts in both file formats.
   **Unassigned** clears inherited shortcuts for that action. **Skipped** means
   the action will be omitted from XML.
3. Choose **Export JSON…** to keep the source's built-in base or **Export XML…**
   to use the platform's IntelliJ IDEA base. XML is unavailable if none of the
   selected actions have an IntelliJ equivalent.

The file contains only the selected overrides, including alternatives and
two-step shortcuts. Import it as a new preset or [merge selected actions](#merge-shortcuts-from-a-file)
into an existing one. To copy between two presets already in JetaProg, use
**Copy left** or **Copy right**.

Export writes the file immediately and leaves pending settings unchanged.
**Back to Compare** returns to the same selection and search.

## Reset all shortcuts

Choose **Reset All Shortcuts…** beside the preset selector to compare the
current shortcuts with the bindings that would replace them. The preview
includes actions hidden by filters and actions that regain a shortcut when
a conflict clears. The button is disabled if the selected layout has no
overrides at this scope.

- For a local named preset, reset clears only that preset’s overrides and keeps
  its name and base layout.
- For a built-in layout, reset clears the overrides shared by IntelliJ IDEA,
  VS Code and JetaProg Classic at the current scope.
- For an inherited preset, reset removes the local overrides shared with the
  built-in layouts. The parent preset stays unchanged.

Choose **Cancel** or press **Esc** to leave the preview without changes.
Choose **Reset All** to review the result in Settings, then **Apply** or **OK**
to save. Cancelling Settings discards the reset along with other pending edits.

## Filter actions by shortcut status

Open **All actions** beside the search field to narrow the list.

- **Customized** shows overridden actions, including inherited changes and
  actions you explicitly disabled. Only local overrides have a **Reset** button.
- **Unassigned** shows actions with no active shortcuts. Choose **Modify** to
  assign a shortcut.
- **Conflicting** shows both the action that owns a shortcut and the action it
  blocks. An action can lose one shortcut and still have another. Two-step
  shortcuts with different second keys can share a first key without conflict.

For example, if **Go to File** takes **F5** in the VS Code preset, **Conflicting**
shows both **Go to File** and **Start debugging**. **Unassigned** shows
**Start debugging** if it has no other shortcuts. Reset the override or change
one of the bindings to resolve the conflict.

You can combine any status with text search or **Find by Shortcut**. A shortcut
search in **Conflicting** also matches blocked keys. The list updates as you
edit or switch presets. Choose **All actions** to remove the status filter.

## Find an action by pressing its shortcut

Choose **Find by Shortcut** beside the text filter and press a key combination
or double-tap Shift. The list shows the action that owns that exact shortcut,
including alternatives, inherited bindings and pending edits. Looking up a
shortcut leaves the bindings unchanged and does not run the action.

For a two-step shortcut, press the first combination to see every action that
uses that prefix. Press the second combination to narrow the results. After a
complete shortcut, you can press another one to search again. **Esc** returns
to the previous text filter. **Clear** removes the search and keeps the selected status filter.

## Resolve shortcut conflicts

**Reassign** moves only the conflicting shortcuts. If you take an action's
primary shortcut, its next alternative becomes the primary. An action with no
remaining shortcuts appears as **Unassigned**. Choose **Undo keymap change** to reverse
the entire reassignment before applying. Workspace changes leave your user preset intact.

If you reset the new owner, a displaced built-in shortcut becomes available again.
For a previous owner with custom bindings, **Reset** restores its inherited
bindings. To restore a specific custom shortcut after applying, record it again.

## Manage named presets

- Choose **New**, enter a unique name and choose the built-in layout to start
  from. Select **Create** for a clean copy of that layout.
- Choose **Duplicate** to copy the current layout, including unsaved edits,
  alternative shortcuts and two-step shortcuts. Give the copy a name and select
  **Create**. You can edit either preset independently.
- To change a custom preset’s name, select it in the scope where you created
  it and choose **Rename…**. Enter a unique name, then press **Enter** or
  choose **Rename**. Press **Esc** to cancel. You can change capitalization
  alone. The preset keeps its shortcuts and position in the list.
- To change the defaults for a custom preset, select it in its own scope
  and choose **IntelliJ IDEA**, **VS Code** or **JetaProg Classic** under
  **Base layout**. Actions without overrides update immediately in the preview.
  Custom shortcuts, alternatives, two-step shortcuts and unassigned actions
  stay as you set them. If a custom shortcut takes priority over a new default,
  use the **Review** button beside the layout to clear the search and show
  conflicting actions. **Undo keymap change** reverses the switch.
- **Reset** on a named preset restores that action's shortcuts from its current base layout.
  **Delete…** removes the selected local preset after confirmation.
- Choose **Apply** or **OK** to save changes. Cancelling Settings discards
  changes made since the last Apply.

Presets belong to the scope in which you create them. To start from the active
user preset in a workspace, choose **Inherit**. Workspace edits replace the
shortcut list for that action locally. **Duplicate** creates a separate workspace
preset that no longer follows changes to the user preset.

## Share a keymap

Choose **Import…** and select a JetaProg JSON or IntelliJ IDEA XML file up to
1 MiB. Review the suggested name, base layout and any skipped items. To create
a new preset, select **Import**, then **Apply**. Existing names get a numbered
suggestion to preserve the original. Conflicting custom shortcuts within the
file must be resolved in the source file.

Both export buttons write the displayed preset immediately, including pending edits.

- **Export JSON…** saves the name, built-in layout and all overrides, including
  JetaProg-specific actions. Use this format to transfer a preset between JetaProg
  installations. The base layout adapts to the operating system and custom
  shortcuts retain their physical modifiers.
- **Export XML…** writes IntelliJ IDEA keymap changes relative to the current
  platform’s IntelliJ layout. VS Code and Classic bindings are converted to
  changes against that same layout. Copy the file to the `keymaps` directory in
  the [IntelliJ IDEA configuration directory](https://www.jetbrains.com/help/idea/configuring-keyboard-and-mouse-shortcuts.html)
  and select the preset in **Settings → Keymap**.

XML supports 60 shared actions, multiple shortcuts per action, two-step shortcuts
and Double Shift for Search Everywhere. An empty action removes all its inherited
shortcuts. Use **Reset** to restore them. JetaProg skips unknown actions, mouse
gestures and unsupported keys during import, and reports skipped items in the
preview. If every shortcut on an action is unsupported, the inherited keys stay
in place. Unknown parent layouts fall back to IntelliJ IDEA. XML export reports
omitted JetaProg-only overrides.

### Merge shortcuts from a file

1. In **Settings → Keymap**, choose **Import…**, open a JSON or XML keymap and
   choose **Merge into preset…**. This option is available when the file contains
   at least one supported action override.
2. Choose a **Destination preset**. A local named preset is updated in place.
   If the current layout is built-in or inherited, you can create a local copy
   of it. Switching destinations clears the selection.
3. Check individual actions or use the header checkbox to select all filtered
   differences. Search by action or shortcut in either column. Selected actions
   stay checked across searches. Matching bindings are disabled. The list
   includes only entries saved in the file, regardless of its base layout.
4. Choose **Review merge…** to see all changes, including other actions that
   would lose or regain shortcuts. Use **Auto-resolve** to [preview a conflict
   preference](#resolve-merge-conflicts-automatically) or [choose how to merge
   each action](#choose-how-to-merge-each-action).
5. Choose **Merge shortcuts**, **Reassign and merge** or **Unassign** to confirm.
   **Cancel** returns to the selection. **Back to Import** returns to the full
   import form without rereading the file.

The active preset stays selected. Choose the destination in the preset list
to activate it. **Undo keymap change** reverses the entire merge before you
save with **Apply** or **OK**.

#### Resolve merge conflicts automatically

**Auto-resolve** starts at **Manual** for each review. Switch between the two
preferences to compare the proposed bindings in **After merge**.

- **Prefer existing** keeps the current shortcuts and appends compatible
  alternatives. It leaves out incoming shortcuts that conflict with an existing
  binding and skips removals. For example, if **F4** already opens a file, an
  incoming **F4, X** shortcut is omitted while a free **F7** is added.
- **Prefer imported** puts file shortcuts first, reassigns conflicting bindings
  and retains compatible existing alternatives. An explicit **Unassigned**
  entry clears the destination's shortcuts. Review any affected actions outside
  your selection before confirming.

Both preferences respect actions you explicitly skipped and shortcuts you
unchecked. Switching back to **Manual** restores your previous choices. Editing
a row in an automatic preview switches to **Manual** with that proposal as
the starting point. **Reset choices** restores the original file selection.

#### Choose how to merge each action

| Choice | Result |
| --- | --- |
| **Replace** (default) | Use the incoming shortcuts in file order. **Unassigned** clears the destination's shortcuts. |
| **Keep both** | Keep the current primary shortcut and append new alternatives without duplicates. Available when both sides have shortcuts. |
| **File first** | Put incoming shortcuts first, then keep compatible current alternatives. |
| **Skip** | Ignore this file entry and protect the action's existing shortcuts. |

Use **Keep existing shortcuts** to set the batch preference before adjusting
individual rows. Changing it reapplies the preference to all rows except those
you explicitly skipped. **Reset choices** restores the original proposal.

When an action has multiple incoming shortcuts, uncheck individual alternatives
to leave them out. Keep at least one checked, or choose **Skip** for the whole
action.

If a row shows **Conflict**, change a choice or omit the conflicting shortcut.
For example, if you skip **Go to File** to preserve **F4**, another action
cannot take **F4** or use it to start a two-step shortcut. Confirmation stays
disabled until all conflicts are resolved and at least one change remains.

## Two-step shortcuts

For example, to add **Ctrl+K, Ctrl+C** to **Toggle Line Comment** on Windows or Linux,
choose **Add**, check **Two steps**, press **Ctrl+K**, release K and press
**Ctrl+C**. Choose **Reassign** to take **Ctrl+K** from **Commit…**. The original
comment shortcut still works. If you later assign **Ctrl+K** as a single shortcut,
the preview lists every two-step shortcut that would be removed.

Several sequences can start with the same combination. A single-step action cannot
use that combination at the same time. During use, a prompt appears after the first
step. Complete the shortcut within two seconds, or press **Esc** to cancel. An
unrecognized second step cancels the sequence without running another command.

## IntelliJ IDEA defaults

| Action | Windows and Linux | macOS |
| --- | --- | --- |
| Settings | Ctrl+Alt+S | ⌘, |
| Search Everywhere | Double Shift | Double Shift |
| Go to Class | Ctrl+N | ⌘O |
| Go to File | Ctrl+Shift+N | ⇧⌘O |
| Go to Super Method / Class | Ctrl+U | ⌘U |
| Type Hierarchy | Ctrl+H | ⌃H |
| Call Hierarchy | Ctrl+Alt+H | ⌃⌥H |
| Select In… | Alt+F1 | ⌥F1 |
| Jump to Navigation Bar | Alt+Home | ⌥Home |
| Command Palette | Ctrl+Shift+A | ⇧⌘A |
| Find in Files | Ctrl+Shift+F | ⇧⌘F |
| Rename | Shift+F6 | ⇧F6 |
| Run | Shift+F10 | ⌃R |
| Start debugging | Shift+F9 | ⌃D |
| Toggle Line Breakpoint | Ctrl+F8 | ⌘F8 |

On macOS, ⌃ means Control, ⌘ means Command, ⌥ means Option and ⇧ means Shift.
For example, ⌃D starts debugging and ⌘D duplicates the current line.

The presets map supported JetaProg actions to shortcuts from the
[JetBrains reference card](https://resources.jetbrains.com/storage/products/intellij-idea/docs/IntelliJIDEA_ReferenceCard.pdf)
and [VS Code reference](https://code.visualstudio.com/docs/reference/default-keybindings).
JetaProg-specific actions keep their own bindings. If the operating system intercepts
a shortcut, choose another combination in Keymap.

## Navigate from the editor

All five actions are available from **Navigate** and can be rebound in **Settings → Keymap**.

- Use **Select In…** to reveal the active file in **Project**, focus the **Navigation Bar**
  or open **File Structure**. Revealing a file clears the Project tree filter.
- **Jump to Navigation Bar** focuses the last breadcrumb. Use Left and Right to
  move, Enter or Down to open a segment, and Esc to return to the editor.
- Put the caret on a class or method name for **Go to Super Method / Class**.
  Choose a result if several parent declarations match.
- **Type Hierarchy** shows direct parents and subtypes. **Call Hierarchy** starts
  with callers. Choose **Show callees** to see what the current symbol calls.
  Use Up and Down to select a result, Right to explore it, Left to go back,
  Enter to open the source and Esc to close the popup.

If **Choose a symbol** appears, select the starting declaration and press
Enter. A call count groups sites between the same two symbols. Select the
row and choose **Sites** to open a particular call in the caller's file
when the provider supplies positions. Use **Back** to return to the list.

Choose **Impact** to follow several levels in the current direction. Each
row shows the depth and the two ends of a relationship. Use **Languages**,
**Relations** or **Evidence** to narrow the results when multiple values
are available. **Partial graph** means the IDE reached a limit or could
not expand a branch. Choose **Explore** on a result to continue from it.

In Python, JavaScript and TypeScript files, choose **Modules** to see
project files that depend on the current file. Choose **Show imports** to
reverse direction. Local **syntax matches** can miss dynamic calls,
package aliases and indirect relationships.

Kotlin analysis can find parents, subtypes and overrides in a limited set
of project files. Call hierarchy in Kotlin requires a provider. Other
languages depend on the configured provider's capabilities. An
**Implementation** result can identify a matching interface implementation
without establishing a direct inheritance relationship.
