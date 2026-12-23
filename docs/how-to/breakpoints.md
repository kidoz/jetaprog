# Work with breakpoints

These instructions cover the bundled JVM debugger. Shortcut examples use the
platform defaults. Check **Settings → Keymap** for your active bindings.

## Line breakpoints

Hover over a line number to preview a breakpoint. Click the translucent
dot to add a breakpoint. Click a plain red dot again to remove it.
With line numbers hidden, use the same action in the narrow left gutter.
You can also use **Run → Toggle Line Breakpoint** at the caret
(**Ctrl+F8**, **⌘F8** on macOS).

**Alt-click** a marker (**Option-click** on macOS) to disable or re-enable
it. Clicking a configured breakpoint also toggles its enabled state to
preserve its settings. To delete it, right-click and choose **Remove Breakpoint**.

## Breakpoint properties

Right-click a line number or marker and choose **Breakpoint Properties…**.
With the caret on a line, **Shift+Enter** opens the same gutter menu. You can
start on an empty line or edit an existing breakpoint.

Set **Enabled**, **Hit count**, and **Remove after first pause** together.
C# files also offer a **C# condition** field. Leave the hit count blank to
pause on every matching hit. The marker beside the filename previews your
changes. Choose **Apply** or press **Enter** in a field to save them.
**Cancel** or **Escape** discards the draft.

## Dependent breakpoints

To pause in a loop only after a particular call, set a breakpoint on the
call first. Open **Breakpoint Properties…** on the loop line, choose the
call under **Activate after**, and select **Apply**. The trigger can be in
another file. Only permanent breakpoints that pause execution can be triggers.

A pause symbol in the gutter means **Waiting**. When the trigger stops
execution, resume to use the dependent breakpoint. Its hit count starts
then. It stays active for the rest of that session unless disabled, muted,
or removed. Each new session starts with the breakpoint waiting again.

To jump between related lines, right-click a gutter marker or press
**Shift+Enter** on its line. Choose **Go to Trigger** or **Go to Dependent
Breakpoint**. The debugger sidebar also links the lines under **Trigger**
and **Activates**. If several breakpoints depend on the same trigger, use
the arrow keys and **Enter** to choose one or **Escape** to cancel.
Navigation leaves breakpoint settings and execution unchanged.

In the debugger sidebar, open **Grouped** beside **Breakpoints** and choose
**Dependencies** to see each trigger above its dependents, even across
groups. Click a row to open its source or use **Tab** and **Enter**.
Click a chevron to toggle a branch. With the branch focused, press **Left**
to collapse it or **Right** to expand it. Each view keeps its own expanded
branches while you switch between them.

Select **Search breakpoints** in the sidebar or breakpoint editor, or use
**Ctrl+F** (**⌘F** on macOS) while it has focus. Type part of a path,
a location such as `Cart.kt:8`, or a group name. Select **Filter breakpoints**
to combine an exact file, group, and status. **Enabled** includes enabled
breakpoints that are waiting or muted.

The count excludes parent triggers shown for context in **Dependencies**.
Group actions affect only matches. Press **Escape** to clear the search and
restore collapsed branches, then press it again to close search.

To reuse a search, open **Breakpoint filter presets** (the bookmark icon)
beside the filter button. Choose **Save current filter**, enter a name,
and press **Enter**. Select a preset to restore its text, file, group,
and status in either view. A filled bookmark means the current search
matches a saved preset.

Click the star beside a preset to add it to the end of your favorites.
Favorites appear first, followed by the other presets in alphabetical
order. With two or more favorites, drag a handle or focus a favorite
and press **Alt+↑** or **Alt+↓** (**Option+↑** or **Option+↓** on macOS).
The project saves the new order and updates the numbered shortcuts
immediately. Renaming a favorite with the pencil keeps its position.

With focus in the Breakpoints panel, editor, or preset list, press
**Ctrl+Shift+1** through **Ctrl+Shift+9** (**⌥⌘1** through **⌥⌘9** on
macOS) to apply the corresponding preset. Check the shortcut shown on
each row. Existing keymap assignments take priority.

To update a preset, adjust the search and choose **Replace preset** on
its row. Confirm **Replace** or **Delete** to make the change. Presets
are saved immediately for this project, independently of **Apply** in
the breakpoint editor. Deleting a preset leaves the current search intact.

Drag a breakpoint by its left handle onto the breakpoint that should
activate it. Release when the target says **Set trigger**. The entire
branch moves with its conditions, hit counts, and groups intact. Hold
near the top or bottom of the list to scroll. To remove an existing
link, drag the dependent breakpoint onto **Drop here to clear trigger**
in the panel header. Press **Escape** or release outside a valid target
to cancel.

Use **Undo trigger change** and **Redo trigger change** in the Breakpoints
header to reverse or repeat a link change. With focus in the panel, use
**Ctrl+Z** and **Ctrl+Shift+Z** (**⌘Z** and **⇧⌘Z** on macOS) or your
configured Undo and Redo shortcuts. Only the link changes. The breakpoint,
its other settings, and source edits stay intact. History lasts until you
close the project.

Right-click a tree row or focus it and press **Shift+Enter** or the
**Menu** key. Choose **Breakpoint Properties…** to edit the marker, or
**Edit Logpoint…** to change a log message. **Enable Breakpoint** and
**Disable Breakpoint** take effect immediately and keep the dependency.

Choose **Set Trigger…** or **Change Trigger…** to link the row to another
breakpoint. Selecting a trigger applies the change immediately. Choose
**Immediately** to clear the link or press **Escape** to cancel. The list
excludes logpoints, temporary breakpoints, and choices that would create
a cycle.

**Waiting** changes to **Active** when the trigger has fired and the adapter
verifies the dependent breakpoint. A deleted trigger leaves its dependents
under **Missing triggers**. Use **Change Trigger…** to reconnect them.
Creating a new breakpoint at the same location leaves the old link unresolved.

## Breakpoint groups

In **Breakpoint Properties…**, type a **Group** name or pick an existing one.
Groups can span files in the same project. Clear the name to ungroup a
breakpoint. In **View Breakpoints…**, use the folder button beside a
breakpoint or logpoint to move it to another group.

In the debugger sidebar, expand a group to see its members. The count shows
how many are enabled. The checked and empty boxes enable or disable all
members immediately. In **View Breakpoints…**, choose **Enable all** or
**Disable all**, then **Apply**. **Mute breakpoints** still takes precedence.
Clicking a grouped marker in the gutter toggles it without losing its group.

In **View Breakpoints…**, the trash button marks every breakpoint in a group
for removal. **Undo** restores pending removals. **Apply** saves all changes,
and **Cancel** discards them. Temporary breakpoints belong to a group only
until they fire or the project closes.

## Run to Cursor

While paused, right-click an executable line in the editor or its gutter and
choose **Run to Cursor**. To use the caret, press **Alt+F9** (**Option+F9**
on macOS) or choose **Run → Run to Cursor**.

A green arrow marks the destination. The next pause clears it, even if an
earlier breakpoint interrupts the run. Your saved breakpoints stay in place.
If the debugger cannot verify the selected line, execution stays paused.

## Hit count breakpoints

Right-click a line number and choose **Add Hit Count
Breakpoint…** or **Set Hit Count…** on an existing breakpoint. Enter a
positive whole number and press **Enter**. In the bundled JVM debugger,
`3` pauses only on the third visit. The count starts over when you restart
the session, change the number, or disable and re-enable the breakpoint.

A **#** marks the breakpoint. Choose **Edit Hit Count…** and clear the field
to remove the count while keeping the breakpoint. You can also edit counts
in **View Breakpoints…**. Other debug adapters interpret the count according
to their own rules. Adapters without hit count support leave the breakpoint
inactive and show an explanation.

## Temporary breakpoints

Right-click a line number and choose **Add Temporary Breakpoint**. A small clock marks the breakpoint.
On the first hit, execution pauses and the marker disappears. Resume to
continue past that line on later iterations.

Choose **Make Temporary** on an existing breakpoint to keep its condition
and enabled state. Choose **Make Permanent** to save it with the project.
Unused temporary breakpoints last until you remove them or close the project.

## Logpoints

Right-click a line number and choose **Add Logpoint…**. Enter a message such as `User {user.id}, count {count}`
and press **Enter**. In the **Debugger** panel, choose **Debug Console**
(the terminal icon) to see messages without pausing. Click a source link
to return to the line.

Click the orange diamond to disable or re-enable logging. Right-click it
to edit or remove the logpoint. Messages are saved with project breakpoints
and follow the code through edits and undo.

The bundled JVM debugger reads locals and field paths without calling methods.
Use `{{` and `}}` for literal braces. Missing values appear as `<unavailable: name>`.
Other adapters supply their own expression support. If an adapter lacks
logpoint support, the outlined diamond’s tooltip explains why logging is inactive.
