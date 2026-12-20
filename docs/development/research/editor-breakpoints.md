# Adding line breakpoints in JetaProg

**Implemented design** — Following [Rider’s gutter layout](https://www.jetbrains.com/help/rider/Editor-gutter.html), the line number becomes a translucent red dot on hover. The **Add Breakpoint** tooltip appears underneath. Click to set a breakpoint without moving the caret. Moving away restores the number on unmarked lines. A compact target stays available when numbers are hidden. Folding, running tests and showing the current execution location have independent positions.

**Alt-click** an existing marker (**Option-click** on macOS) to toggle its enabled state. A regular click removes an enabled plain breakpoint and preserves the settings of configured breakpoints by toggling them. See the [usage guide](../../../README.md#line-breakpoints).

## Original proposal and trade-offs

The initial proposal below reserved a separate breakpoint column. The overlay now saves that space while keeping the line number in the accessible action label.

This is a design proposal based on desktop source inspection and published IDE behavior. The interaction choices still need usability testing.

## Initial findings

| Observation | Consequence |
| --- | --- |
| [LineNumbers.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/LineNumbers.kt) gives the first cell to a fold whenever one exists. Drawing priority is fold, execution arrow, breakpoint. | A click can fold code instead of setting a breakpoint. Pausing can hide the very marker the user wants to inspect. |
| [MainScreen.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt) sends only enabled line numbers. [DebugViewModel.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/DebugViewModel.kt) removes any matching file and line on toggle. | A disabled C# breakpoint looks empty. Clicking to set one there deletes the saved condition. Fix this first. |
| [CodeEditor.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/CodeEditor.kt) gates the entire gutter on `showLineNumbers`. Its callback silently does nothing when debug info is absent. | Hiding numbers removes the target. An editor without a usable file path can advertise an action it cannot perform. |
| [Keymap.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/keymap/Keymap.kt) has Run, Start debugging and Stop, with no line breakpoint action. | There is no direct keyboard equivalent at the caret. |

## Why this interaction

- [IntelliJ IDEA](https://www.jetbrains.com/help/idea/using-breakpoints.html) combines a gutter click, hover feedback, a caret command and a breakpoint editor. Follow its Ctrl+F8 convention and [Cmd+F8 on macOS](https://www.jetbrains.com/help/idea/reference-keymap-mac-default.html). These fit JetaProg's existing Shift+F9 for Start debugging and Alt+F8 for Quick Evaluate.
- [VS Code](https://code.visualstudio.com/docs/debugtest/debugging#_breakpoints) uses the editor margin or F9 and distinguishes disabled and unregistered markers. Let users bind F9 in Keymap. Use the adapter explanation in both the tooltip and the list.
- [Visual Studio](https://learn.microsoft.com/en-us/visualstudio/debugger/using-breakpoints?view=visualstudio#breakpoint-conditions) exposes conditions from the margin. Keep that path available without making a form part of creating a plain breakpoint.

A shared fold/breakpoint cell saves width but cannot offer both primary actions on the same row. Replacing the number on hover saves space too, at the cost of hiding the line reference when placing the marker. Spend the width on a separate target and keep line numbers stable. Use the existing Breakpoints window for managing several files.

## Proposed interaction contract

| Target | Click or Toggle Line Breakpoint at the caret | Feedback |
| --- | --- | --- |
| Empty | Add an enabled line breakpoint immediately, including before launch | Dotted preview on hover or keyboard focus, then a filled red dot |
| Enabled, plain | Remove | Dot disappears immediately |
| Disabled | Re-enable the existing record | Gray ring becomes active, condition retained |
| Enabled with a condition | Disable, preserving the expression | A small adjacent tick identifies a condition. Tooltip says “Disable conditional breakpoint”. Remove is explicit in the menu. |

The condition rule is a proposed safeguard. Test whether users expect removal instead. Avoid a confirmation dialog on every click. The menu always names the exact action.

- Right-click the marker, or use the keyboard context menu at the caret, for Enable/Disable, Edit Condition… where supported, Remove and View Breakpoints…. Reuse the current C# condition field. Escape discards the draft and returns focus. Do not promise conditions for all adapters.
- Register one remappable **Toggle Line Breakpoint** action in Run, the command palette and Keymap. Show the effective binding in help and tooltips. Use the active editor's logical source line, preserve selection and scroll, and ignore repeated keydown events. No shortcut should fire in a terminal, dialog or unrelated input.
- Keep the marker column when numbers are hidden. Suppress actions without a usable file path. Map folds and wraps through the existing source projection. Continuation rows have no independent target. A fold header refers only to the header line. Reveal a hidden child from the list by expanding its ancestors.
- Avoid guessing executable lines from syntax. Let the adapter verify. Before launch, show a normal saved dot. During a live session, distinguish verified (filled), unverified (outlined with a center point) and disabled (empty gray ring). Expose the adapter message when present. A missing message is no evidence of an error. When muted, slash enabled markers and show “Breakpoints muted” with Unmute in the panel. Keep individual flags intact.
- Keep the execution arrow and existing row tint at the code edge, clear of the dot. Use a separate fold chevron beside the numbers. Keep the existing test action and VCS stripe independent. Reserve geometry so pausing and hovering never move code.

## Size and accessibility

Use `Dimensions.breakpointDiameter` (10) inside a full-row target of proposed width `Spacing.xl` (24). Never extend a hit box onto a neighboring row. At 22 px line spacing, provide a larger equivalent pointer action in Run. The [WCAG target-size guidance](https://www.w3.org/WAI/WCAG22/Understanding/target-size-minimum.html) is a web reference, not a desktop compliance claim.

The existing `breakpointRed` against `gutterBackground` measures 4.47∶1 dark and 3.38∶1 light using sRGB relative luminance. Both clear the [3∶1 non-text benchmark](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html). Keep the dot opaque and test thin strokes at fractional scaling. Pair shapes with text in the list and accessible labels such as “Enable breakpoint on line 9, condition count > 10”. Avoid a Tab stop per row.

## Delivery order

1. Pass all file breakpoints from `MainScreen` through `EditorDebugInfo` as immutable presentation data indexed by 1-based line. Include mute and live session state. Reuse [BreakpointView and DebugIntent](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/debug/DebugContract.kt). Resolve the UI action once for pointer and keyboard. Use `SetBreakpointEnabled` for enable/disable and `ToggleBreakpoint` only for intentional addition/removal. Preserve MCP toggle behavior.
2. Split the hit regions in `LineNumbers`. Update `gutterInsets` and review `editorFixedInsets` for narrow layouts. Keep visible-row rendering. Register the command in the keymap, dispatcher, Run menu and command palette.
3. Share marker rendering with [DebugPanels.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/debug/DebugPanels.kt). Reuse the Breakpoints dialog and `ApplyBreakpoints` for existing conditions, preserving exception filters. Defer logpoints, drag gestures and extra shortcuts.

## How to validate

- Compare current and proposed UI with developers unfamiliar with the layout. Ask them to add a first stop without help, add one on a fold header, re-enable a disabled condition and explain a stop that never hits. Record time to first success, wrong folds, lost conditions and whether they find the adapter explanation. Require zero lost expressions and zero unintended folds.
- Extend `CodeEditorScrollUiTest` for wrapped and scrolled lines. Exercise folds, paused rows, hidden numbers, missing paths, key remapping, focus return, toggling before launch, mute/unmute, restart and late adapter updates. Check the same file and line in the gutter, list and persisted state. Verify both themes and narrow windows with enlarged text.
