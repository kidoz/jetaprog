# Showing Codex image previews in the IDE terminal

Implemented 21 December 2026 · Verified on macOS with Codex CLI 0.179.0

## Start a session with previews

Open the terminal, select the arrow beside **+** and choose **Codex**.
[TerminalProfiles.kt][profiles] looks for an executable `codex` on macOS and
Linux or `codex.exe` on Windows. The profile starts the CLI directly with
`TERM_PROGRAM=JetaProg-kitty-graphics`. Ordinary shell profiles keep their
existing environment. Starting `codex` in one of those shells can still show
the warning.

If the profile is missing, use **Settings → Tools → Terminal → Add profile**
to select the executable and set that environment override. In an existing
macOS or Linux shell, start a new session with
`TERM_PROGRAM=JetaProg-kitty-graphics codex`. Existing Codex processes keep
the capabilities detected at startup.

Open an image link in the Codex sidebar or paste an image path into the
composer. Use a direct session without tmux or Zellij. For larger images,
open the file in an editor tab. On macOS, Codex may also offer
[Open in Preview or Show in Finder][actions] for local files.

## Why the warning appears

The [Codex sidebar][sidebar] has already decoded the file when it shows the
format and dimensions. It displays the [unavailable message][message] when
it has no image protocol or when Sixel lacks usable cell dimensions. This
message alone says nothing about whether an attachment reached the model.

[PtyTerminalBackend.kt][pty] sets `TERM_PROGRAM=JetaProg` and
`COLORTERM=truecolor` before profile overrides. It preserves a usable
inherited `TERM` and otherwise uses `xterm-256color`. True color describes
text colors. Codex [checks the terminal identity][identity] before falling
back to `TERM`. Its [image detection][detection] does not recognize JetaProg.
The [startup Kitty query][query] in this release only runs in direct herdr
panes. Implementing query replies alone would leave Codex on the text path.

The profile uses a version-specific substring match. Recheck it when
upgrading Codex. Track the upstream requests for [general terminal
probing][probe-issue] and [explicit configuration][config-issue].

## Original reproduction before graphics support

I ran the installed CLI in an isolated macOS pseudo-terminal with 164 columns,
46 rows, true color and no multiplexer. A loopback test server returned a
Markdown link to a copy of the [project icon][icon]. I opened the link with
a simulated mouse click, captured the output and replayed it through the
compiled JetaProg emulator on JDK 26. This tested the CLI and emulator
without launching the desktop UI or sending the image to a model.

| `TERM_PROGRAM` | `TERM` | PTY pixels | Codex sidebar output |
| --- | --- | --- | --- |
| `JetaProg` | `xterm-256color` | 0 × 0 | PNG · 1024 × 1024, “Image preview unavailable in this terminal”, no image commands |
| `Kitty` | `xterm-256color` | 0 × 0 | Final PNG of 416 × 416 pixels in four chunks, placed across 52 columns and 26 rows |
| `JetaProg-kitty-graphics` | `xterm-256color` | 0 × 0 | Kitty uploads and deletions |
| `JetaProg` | `xterm-sixel` | 1312 × 736 | Unavailable |
| Unset | `xterm-sixel` | 0 × 0 | Unavailable |
| Unset | `xterm-sixel` | 1312 × 736 | Sixel raster of 80 × 80 pixels |

Replaying the Kitty commands alone in fragments of up to 201 characters left
the emulator snapshot unchanged. Text before and after the commands stayed
intact. Sending a Kitty capability query followed by a primary device
attributes request returned only `ESC[?1;2c`. A separate composer test with
the pasted image path showed the attachment label in both environments.
Only the Kitty case sent a thumbnail.

The [sidebar sizing code][sidebar] uses an 8 × 16 pixel fallback for Kitty.
Sixel requires [measured cell dimensions][cells] and caps the sidebar raster
at 160 × 80 pixels. JetaProg currently passes only columns and rows to
pty4j. Codex 0.179.0 has no OSC 1337 sidebar output path.

## What JetaProg renders

[TerminalEmulator.kt][emulator] passes Kitty APC strings to
[TerminalGraphics.kt][graphics]. The parser supports the [direct PNG
transfers][encoder] used by Codex, with explicit IDs and cell extents,
`C=1` cursor preservation, chunk continuation, placement, deletion and the
small [Kitty capability query][spec]. Removing placements with `d=i` keeps
the upload for reuse. Removing data with `d=I` releases it. File paths,
shared memory, raw pixel uploads, animation, virtual placements, OSC 1337
and Sixel rendering are outside this subset.

Each screen retains at most 32 images, 32 placements, 8 MiB of PNG data
and 8,388,608 pixels. Oldest uploads are evicted first. One unfinished
transfer can hold up to 8 MiB in at most 4096 chunks. The parser bounds
header dimensions before scheduling work. The [Skia decoder][decoder]
checks the format and dimensions again before allocating pixels.

[TerminalViewModel.kt][vm] carries placements separately from text so an
image-only update reaches the UI. [TerminalImages.kt][renderer] maps the
[stable line IDs][rows] to measured cells in [TerminalPanel.kt][panel] and
clips previews to the visible grid. Each upload owns a background decode
while displayed. Replacing an upload cancels the previous job even if the
ID is reused. Filtering hides previews and selection copies text only.

## Verification

A local test server returned a link to the project icon. The installed CLI
ran through JetaProg’s PTY with the detected profile environment, and the
Compose terminal screenshot showed the icon in the sidebar. Replaying full
captures in fragments of 37, 201 and 8192 characters reproduced the exact
416 × 416 sidebar PNG and 48 × 48 composer PNG. Linux and Windows still
need live verification.

Run the regression tests with `./gradlew :app:desktop:jvmTest --tests '*Terminal*'`.
For light and dark screenshots, run
`./gradlew :app:desktop:uiTest --tests '*TerminalImagesUiTest'` and inspect
`app/desktop/build/reports/uiTest/artifacts/`. These tests use local samples
and require no Codex account.

[profiles]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/terminal/TerminalProfiles.kt
[graphics]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/terminal/TerminalGraphics.kt
[renderer]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/TerminalImages.kt
[actions]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/sidebar_file.rs#L38-L59
[sidebar]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/sidebar_image.rs#L59-L140
[message]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/app/sidebar_document/image_actions.rs#L11-L26
[identity]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/terminal-detection/src/lib.rs#L289-L321
[detection]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/terminal_capabilities/images.rs#L103-L223
[query]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/terminal_capabilities.rs#L281-L285
[cells]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/tui/image_cells.rs
[encoder]: https://github.com/openai/codex/blob/rust-v0.179.0/codex-rs/tui/src/pets/image_protocol.rs#L60-L142
[spec]: https://sw.kovidgoyal.net/kitty/graphics-protocol/
[probe-issue]: https://github.com/openai/codex/issues/65322
[config-issue]: https://github.com/openai/codex/issues/69108
[icon]: ../../../app/desktop/src/jvmMain/resources/icon.png
[pty]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/terminal/PtyTerminalBackend.kt
[emulator]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/terminal/TerminalEmulator.kt
[panel]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/panels/TerminalPanel.kt
[decoder]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/image/ImagePreview.kt
[vm]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/TerminalViewModel.kt
[rows]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/terminal/TerminalDisplayModel.kt
