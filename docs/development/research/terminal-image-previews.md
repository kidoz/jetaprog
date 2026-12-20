# Showing Codex image previews in the IDE terminal

Research proposal · 20 December 2026 · Codex CLI 0.179.0

**Start with direct PNG uploads using the Kitty graphics protocol.** JetaProg
needs to draw the images and Codex needs to detect that capability. Changing
the terminal name today makes the warning disappear but leaves a blank area.

For now, open the local image in a JetaProg editor tab. On macOS, the Codex
sidebar can also offer [Open in Preview or Show in Finder][actions] for
eligible local files. For inline previews today, run Codex directly in Kitty
or Ghostty.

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

On the receiving side, [TerminalEmulator.kt][emulator] consumes APC
(`ESC _`) and DCS (`ESC P`) strings but only dispatches OSC (`ESC ]`).
Kitty uses APC and Sixel uses DCS. The snapshot has no image placements.
The image clipboard handling in [TerminalPanel.kt][panel] sends input to
the CLI and cannot display output.

## Local reproduction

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

## Proposed first implementation

1. **Parse direct transfers per terminal tab.** Recognize `ESC _ G` in the
   emulator. Follow [Codex's encoder][encoder] and the [Kitty specification][spec].
   Accept `a=T,t=d,f=100` for direct PNGs, record the cursor anchor, image ID
   and cell extent (`i,c,r`), preserve the cursor for `C=1` and suppress
   responses for `q=2`. Assemble up to 4096 Base64 characters per chunk
   through `m=0`. Keep the existing 16,384-character control string limit
   and bound the whole upload separately. Support the standard small
   `a=q` query through the existing response queue.
2. **Separate image data from placements.** Codex repeatedly deleted and
   reused ID 49408 as the sidebar expanded. Handle `a=d,d=I` by removing
   placements and data, `a=d,d=i` by removing placements only and `a=p` by
   placing retained data again. Use a generation per upload so a late decode
   cannot revive an old frame. Cancel superseded work.
3. **Decode bounded byte arrays off the UI thread.** Extract the byte decoder
   from [ImagePreview.kt][decoder] and restrict terminal input to PNG.
   Limit encoded bytes, dimensions, decoded pixels, pending work and total
   resident bitmap memory. Reject file, temporary-file and shared-memory
   transports. Never open a path supplied by terminal output. Discard invalid
   transfers and resume normal text parsing.
4. **Render against terminal rows.** Pass immutable placement metadata through
   [TerminalViewModel.kt][vm]. Use [stable row IDs][rows] and the measured
   cell bounds in [TerminalPanel.kt][panel]. Include blank rows covered by
   images when trimming the screen. Clip to visible rows and hide placements
   during filtered search. Keep primary and alternate screens separate.
   Release unused pixels on delete, reset, history eviction and tab close.
5. **Enable detection after rendering works.** Keep the normal JetaProg
   identity. Prefer a general upstream probe or explicit Codex recognition.
   Track [the startup probe request][probe-issue] and [custom terminal
   configuration][config-issue]. For a development test only, launch
   `TERM_PROGRAM=JetaProg-kitty-graphics codex` in a supporting build.
   This relies on a version-specific substring match. Avoid global identity
   changes and fabricated Kitty session IDs.

## Verification before enabling support

- Replay the same sidebar link and pasted path. Check actual pixels, aspect
  ratio and cursor position, then close and reopen the sidebar. A missing
  warning with an empty rectangle is a failure.
- Split commands inside headers, payloads and terminators. Exercise repeated
  IDs, deletion during decode, malformed input, oversized images and the next
  printable character. Check that memory remains bounded.
- Test scrolling, partial rows, resizing, high-density displays, switching
  screens and closing tabs. Keep selection, copy and search text-only.
- Repeat on macOS, Linux and Windows before advertising support on each.
  Treat tmux virtual placements, Zellij, Sixel and animation as separate work.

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
