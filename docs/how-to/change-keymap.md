# Change keyboard shortcuts

1. Open **File → Settings → Keymap**. Choose **User** for all projects or
   **Workspace** for the current project.
2. Select **IntelliJ IDEA** (default), **VS Code** or **JetaProg Classic**.
   The list previews your changes immediately. Classic uses JetaProg's previous layout.
3. Filter by action name or shortcut. Select **Modify**, then press a key combination
   or a function key. If another action uses that shortcut, choose a different one
   or press **Esc** and rebind the other action first.
4. Choose **Apply** to try your changes or **OK** to save and close Settings.

Custom shortcuts carry across presets. **Reset** removes an individual override at the
selected scope. **Inherit** uses the parent scope's preset and retains your overrides.
Workspace settings take precedence over user settings. If a custom shortcut takes a
key from a new preset, filter for **Unassigned** to find the action that needs a new key.

## IntelliJ IDEA defaults

| Action | Windows and Linux | macOS |
| --- | --- | --- |
| Settings | Ctrl+Alt+S | ⌘, |
| Search Everywhere | Double Shift | Double Shift |
| Go to Class | Ctrl+N | ⌘O |
| Go to File | Ctrl+Shift+N | ⇧⌘O |
| Command Palette | Ctrl+Shift+A | ⇧⌘A |
| Find in Files | Ctrl+Shift+F | ⇧⌘F |
| Rename | Shift+F6 | ⇧F6 |
| Run | Shift+F10 | ⌃R |
| Start debugging | Shift+F9 | ⌃D |
| Toggle Line Breakpoint | Ctrl+F8 | ⌘F8 |

On macOS, ⌃ means Control, ⌘ means Command and ⇧ means Shift.
For example, ⌃D starts debugging and ⌘D duplicates the current line.

The presets map supported JetaProg actions to shortcuts from the
[JetBrains reference card](https://resources.jetbrains.com/storage/products/intellij-idea/docs/IntelliJIDEA_ReferenceCard.pdf)
and [VS Code reference](https://code.visualstudio.com/docs/reference/default-keybindings).
JetaProg-specific actions keep their own bindings. If the operating system intercepts
a shortcut, choose another combination in Keymap.
