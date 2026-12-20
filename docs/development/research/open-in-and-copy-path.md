# Open In and Copy Path in the project tree, Version Control and editor tabs

**Put the file manager first in Open In.** From the project tree, a changed
file or an editor tab, reveal the selected item in the desktop file manager.
Offer **Copy Path…** alongside it with a preview of each clipboard format.
Keep **Open File** for the editor and **Copy Commit Hash** for revisions.

This is a proposal for JetaProg. The comparison uses IntelliJ IDEA Help and
IntelliJ Platform source from 20 December 2026. It covers the base menu
registrations. Plugins and the current selection can change the visible rows.
The menus were not tested in a running IntelliJ IDEA instance.

## What JetBrains offers

| Selection | Evidence | Implication for JetaProg |
| --- | --- | --- |
| Project file or directory | The [Project tool window][project] offers **Copy Path/Reference…** and **Open in**. Opening in a split is separate. | Put both actions on files, folders and the project root. |
| Editor tab | [Editor basics][editor] describes the copy chooser. [Terminal help][terminal] covers tabs and the tree. The [path provider][provider] reads the targeted tab. | Right-clicking an inactive tab must use that tab’s path without switching documents. |
| Local Changes | The [standard changes menu][changes] includes the copy chooser next to Edit Source. The [Git staging tree][stage] defines a separate menu. Neither definition includes the general Open In group. | Offering both actions on staged and unstaged files would extend the base menus. |
| Log and history | The [log menu definitions][log] separate revision copying from the [changed-file menu][revision], which includes working-copy and repository-version actions. | Keep revision actions on commits. Put path actions on the files within a revision. |

**Copy Path/Reference…** opens a [chooser with previews and shortcuts][chooser].
The [providers][provider] supply the file name, absolute path and paths
relative to content and source roots. The line variant needs an editor and
uses a one-based line number. Multiple results are joined with newlines.
[Git integration][git] contributes repository paths and [hosting links][hosting].
A symbol reference and a Toolbox link serve different purposes from
filesystem paths.

**Open In** uses a [destination group][destinations] that includes the system
file manager and associated application. The [terminal action][terminal]
starts a new IDE terminal session in the file’s directory. [Hosting
integrations][hosting] can add browser destinations. Availability depends
on the selected file and installed integrations.

## First priority for Open In

The first destination should always be the system file manager. Show just
the entry for the current desktop. Add Terminal below it in a later step.

| Desktop | First entry | How to reveal the item |
| --- | --- | --- |
| macOS | **Open In → [Finder][finder]** | Select the item in its parent folder. Finder supports reveal via `open -R`. |
| Windows | **Open In → [File Explorer][explorer]** | Use shell selection so the user sees the file highlighted in its folder. |
| Linux with GNOME Files | **Open In → [Files (Nautilus)][nautilus]** | Request selection with [FileManager1.ShowItems][freedesktop] and a file URI. |
| Other Linux desktops | **Open In → File Manager** | Show the configured manager’s name when known. Use the same desktop interface where supported. |

Follow [JetBrains’ reveal behavior][reveal] for both files and folders.
For example, choosing a folder highlights that folder in its parent.
Open a filesystem root directly. Where selection is unavailable, open the
containing directory. Never pass a source file to a generic open command,
which could launch its associated application.

JetaProg already calls [Desktop.browseFileDirectory][desktop] for recent
projects in [MainScreen][main]. Reuse it where supported. Its current
fallback opens the supplied path directly, which works for project folders.
For a file, pass only its parent directory to that fallback.

## Proposed Copy Path chooser

For a project opened at `/work/shop`, with a nested repository at
`/work/shop/api`, right-clicking `Main.kt` in the tree, a tab or local
changes should offer identical clipboard values.

| Copy Path… | Preview for the selected file |
| --- | --- |
| Absolute Path | `/work/shop/api/src/main/kotlin/shop/Main.kt` |
| File Name | `Main.kt` |
| Path from Project Root | `api/src/main/kotlin/shop/Main.kt` |
| Path from Repository Root | `src/main/kotlin/shop/Main.kt` |

Use native absolute paths and forward slashes for portable relative paths.
Show a relative format only when its root contains the target. Use `.` for
a root itself. An enclosing repository can contain files outside the open
project. A project folder alone does not establish a repository.

## Selection rules for both actions

- **Multiple selection** copies one item per line in visible order. Keep
  explicitly selected children. Deduplicate identical staged and unstaged
  paths within a repository. Offer formats valid for the entire selection.
  Limit Open In to one target.
- **History and deletions** retain the recorded name and repository path.
  For renames, default to the new path and offer the original path when
  supplied. On historical rows, label local destinations **Open Working
  Copy In** and require a current counterpart. A matching path may now
  contain different content. Never check out a revision to reveal a file.
- **Unsaved and missing files** differ. A never-saved tab has no path.
  A dirty, saved tab retains its path. A missing file still has a copyable
  path, with local destinations unavailable.

Later, use [module metadata][modules] for content and source roots.
With a confirmed source root at `api/src/main/kotlin`, the example becomes
`shop/Main.kt`. Add a line variant only for the target’s own text caret.
Reserve **Copy Path/Reference…** for actual symbol support. Associated
applications and revision-specific hosting links can follow independently.

## Where JetaProg needs changes

1. **Share selection and menu handling.** [ProjectPanel][tree] currently
   returns only Delete for a non-root multi-selection and gates the menu on
   file operations. Keep read-only actions independent. [Editor tabs][tabs]
   already copy an absolute path in one click. A chooser adds a step, so
   offer direct **Copy Absolute Path** as a bindable action. [CommandPopup][menu]
   already handles submenus. Pass that support through the context-menu
   wrappers for Open In and use a separate chooser for copy previews.
2. **Capture the target when the menu opens.** A click inside a selection
   keeps it. A click outside targets that row alone. Use the owning
   [repository root][roots] and [recorded paths][models] for [Git rows][panel],
   [Mercurial rows][hg], [history files][history] and the [diff header][diff].
   Git’s existing Open File action skips deletions. Mercurial and history
   currently use row clicks to open or preview, so add context menus there.
   For tree and tabs use the deepest known enclosing repository. Avoid
   starting VCS tools just to build a menu.
3. **Share the desktop actions.** Reuse the clipboard writer in [MainScreen][main].
   Recheck availability off the UI thread and report failures without
   changing selection or clipboard. When adding Terminal, dispatch
   [CreateTerminal with a working directory][term] for the selected folder
   or the file’s parent. Focus the new session and leave existing shells alone.

## Checks before shipping

- Verify that the file manager comes first and selects the same item from
  all three surfaces. Test Nautilus and a Linux desktop without selection
  support. A failed reveal must never launch a document or terminal.
- Compare clipboard outputs for the same file across all three surfaces. Include
  nested roots, duplicate basenames, spaces, Unicode and Windows paths.
- Test inactive tabs, images, unsaved documents, renamed and deleted files,
  and a repository switch while the menu is open. No command should act
  on a different file, stage a change or replace the current diff.
- Use the keyboard to open both menus, inspect long previews, cancel and
  return focus. Check both themes and [custom or removed bindings][keymap].
  Verify reveal and terminal working directories on macOS, Windows and Linux.

[project]: https://www.jetbrains.com/help/idea/project-tool-window.html
[editor]: https://www.jetbrains.com/help/idea/using-code-editor.html
[terminal]: https://www.jetbrains.com/help/idea/terminal-emulator.html
[finder]: https://support.apple.com/guide/mac-help/organize-your-files-in-the-finder-mchlp2605/mac
[explorer]: https://support.microsoft.com/en-us/windows/experience/fileexplorer/file-explorer-in-windows
[nautilus]: https://apps.gnome.org/Nautilus/
[freedesktop]: https://wiki.freedesktop.org/Specifications/file-manager-interface/
[desktop]: https://docs.oracle.com/en/java/javase/26/docs/api/java.desktop/java/awt/Desktop.html#browseFileDirectory(java.io.File)
[reveal]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/platform-impl/src/com/intellij/ide/actions/RevealFileAction.java#L165-L255
[provider]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/lang-impl/src/com/intellij/ide/actions/CopyPathProvider.kt#L82-L153
[chooser]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/lang-impl/src/com/intellij/ide/actions/CopyReferencePopup.java#L41-L114
[destinations]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/platform-impl/resources/intellij.platform.ide.impl.actions.xml#L812-L815
[git]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/plugins/git4idea/backend/resources/intellij.vcs.git.backend.xml#L450-L452
[hosting]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/plugins/git4idea/backend/resources/intellij.vcs.git.backend.xml#L613-L624
[changes]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/vcs-impl/resources/META-INF/VcsActions.xml#L185-L220
[stage]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/plugins/git4idea/backend/resources/intellij.vcs.git.backend.xml#L514-L534
[log]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/vcs-log/impl/resources/intellij.platform.vcs.log.impl.xml#L281-L353
[revision]: https://github.com/JetBrains/intellij-community/blob/9bd02986fe558698d372bfcf186a51d5da87909b/platform/vcs-impl/resources/META-INF/VcsActions.xml#L346-L358
[tree]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/ProjectPanel.kt
[tabs]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/components/IntelliJTabs.kt
[menu]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/components/ContextMenu.kt
[panel]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/GitPanel.kt
[hg]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/VcsChangesPanel.kt
[history]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/GitLogPanel.kt
[diff]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/VcsPerspective.kt
[main]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt
[term]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/TerminalViewModel.kt
[roots]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/VcsWorkspace.kt
[models]: ../../../core/vcs/src/commonMain/kotlin/su/kidoz/jetaprog/vcs/GitModels.kt
[modules]: ../../../core/project/src/commonMain/kotlin/su/kidoz/jetaprog/project/config/ModuleConfig.kt
[keymap]: ../../how-to/change-keymap.md
