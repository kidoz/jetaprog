# Change keyboard shortcuts

1. Open **File → Settings → Keymap**. Choose **User** for all projects or
   **Workspace** for the current project.
2. Select **IntelliJ IDEA** (default), **VS Code**, **JetaProg Classic** or a named
   preset. The list previews your changes immediately. Classic uses JetaProg's previous layout.
3. Filter by action or shortcut. Select **Add** to keep the current shortcuts, or
   **Modify** beside the one you want to replace. Press a key combination or function key.
   For a sequence, check **Two steps** before pressing either combination.
4. If a shortcut conflicts with an existing binding, press **Esc** and rebind the
   conflicting action, or record a different shortcut.
5. Choose **Apply** to try your changes or **OK** to save and close Settings.

The first shortcut appears in menus. **Remove** deletes one of several shortcuts.
Removing the first promotes the next one. **Reset** restores all inherited or preset
shortcuts for that action.

The three built-in layouts share your overrides. Switching to a named preset
uses its own shortcuts. If a custom shortcut takes a key from a new layout,
filter for **Unassigned** to find the action that needs a new key.

## Manage named presets

- Choose **New**, enter a unique name and choose the built-in layout to start
  from. Select **Create** for a clean copy of that layout.
- Choose **Duplicate** to copy the current layout, including unsaved edits,
  alternative shortcuts and two-step shortcuts. Give the copy a name and select
  **Create**. You can edit either preset independently.
- **Reset** on a named preset restores that action's built-in shortcuts.
  **Delete…** removes the selected local preset after confirmation.
- Choose **Apply** or **OK** to save changes. Cancelling Settings discards
  changes made since the last Apply.

Presets belong to the scope in which you create them. To start from the active
user preset in a workspace, choose **Inherit**. Workspace edits replace the
shortcut list for that action locally. **Duplicate** creates a separate workspace
preset that no longer follows changes to the user preset.

## Share a keymap

Choose **Import…** and select a JetaProg JSON or IntelliJ IDEA XML file up to
1 MiB. Review the suggested name, base layout and any skipped items. Select
**Import**, then **Apply**. Existing names get a numbered suggestion to preserve
the original. Conflicting custom shortcuts must be resolved in the source file.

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

## Two-step shortcuts

For example, to add **Ctrl+K, Ctrl+C** to **Toggle Line Comment** on Windows or Linux,
first rebind **Commit…** from **Ctrl+K**. Then choose **Add**, check **Two steps**,
press **Ctrl+K**, release K and press **Ctrl+C**. Your original shortcut still works.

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

The hierarchy actions and Go to Super require a language server that supplies
the relevant hierarchy. Method lookup also uses the server's document symbols.
The built-in Kotlin index alone does not provide these results.
