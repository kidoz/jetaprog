# Opening SVG files in Image mode with editable Code

Research and implementation · 20 December 2026 · baseline `00744f30`

**Local SVG files now open in Image, with Code second in the same tab.**
The [desktop editor][svg-editor] renders unsaved XML through [JSVG][svg-renderer].
See [View images in editor tabs][images] for controls and limits.

The [desktop interaction test][svg-ui-test] opened a file from Project, changed
its fill in Code and checked the displayed pixels before saving. It also
verified recovery from incomplete XML. Both themes ran on macOS ARM64.
The original comparison and integration plan follow.

| Action | Expected result |
| --- | --- |
| Open `logo.svg` or `LOGO.SVG` from Project, Open File or Recent Files | Show **Image** with Fit, zoom, pan and Checkerboard. Keep **Code** available while loading. |
| Select **Code**, edit a fill, then select **Image** | Show the new color. Preserve the dirty flag and undo history. Save writes the original XML buffer, including the edit. |
| Switch tabs and return | Keep that tab’s mode, image viewport, text selection and scroll position. Closing and reopening or restoring the workspace starts in **Image** again. |
| Follow a search result or diagnostic to a specific position | Reveal **Code** at the target. An ordinary tab switch should never force this change. |
| Open incomplete XML or exceed a preview limit | Replace the preview with a short explanation and **Open Code**. Retry from the current buffer on the next switch to **Image**. |

## Renderer comparison

**Use [JSVG](https://github.com/weisJ/jsvg) for the desktop preview.**
It adds one rendering library and a Java2D-to-Compose conversion. The bundled
Skia renderer handled the project logo but silently omitted content that users
would expect to see when opening other SVGs. A fallback triggered only by a
parse error would miss those cases.

I ran headless JVM probes on macOS ARM64 with JDK 26.0.2 and Compose Desktop
1.12.2. Gradle resolved Skiko 0.150.2. I tested
[JSVG 2.2.0](https://repo.maven.apache.org/maven2/com/github/weisj/jsvg/2.2.0/)
separately, without adding it to the build. Both probes took UTF-8 bytes from
memory and sampled pixels on transparent surfaces.

| Input | Skiko `SVGDOM` | JSVG `SVGLoader` |
| --- | --- | --- |
| [Project logo](../../../packaging/branding/logo.svg), 512 × 512 | Transparent corner and blue J | Same |
| Change the blue fill to red in memory | Pixel (341, 256) changed to red | Same |
| Double the target to 1024 × 1024 | Changing the container alone left the artwork at 512. Scaling the canvas worked. | Rendering into a larger `ViewBox` worked. |
| 20 × 10 `viewBox` with omitted dimensions or 100% dimensions | Reported zero intrinsic size. Filled the supplied 200 × 100 viewport. | Filled the viewport. The percentage case reported 100 × 100 despite the 2:1 viewBox. |
| Linear gradient, inline red style and local `xlink:href` | Expected colors | Expected colors |
| Red fill from a CSS class in `<style>` | Black | Red |
| Local `<use href="#r"/>` | Transparent | Red rectangle |
| `<text x="1" y="8" font-size="7">Hi</text>` | No painted pixels | 1,255 painted pixels |
| Valid empty SVG | Transparent | Transparent |
| Missing closing tag or a non-SVG XML root | Threw during loading | Returned no document |

For the small fixtures I used `viewBox="0 0 20 10"` and a 200 × 100 target.
The JSVG probe passed a byte stream, no base URI, `ResourcePolicy.DENY_ALL`
and `DocumentLimits.DEFAULT`. It rendered into a `TYPE_INT_ARGB_PRE`
`BufferedImage` and called `toComposeImageBitmap()`. Every pixel retained
its alpha and every opaque pixel retained its color, including across both
logo sizes. A half-transparent red rectangle retained alpha 128. These probes
did not exercise a running editor or establish cross-platform font fidelity.

## Where to integrate

1. **Keep one text session.** The [language registry][languages] already associates
   SVG with XML. Keep `isImageFile("drawing.svg")` false, as [tested today][test].
   The [binary viewer][decoder] reads from disk. Setting `imageRevision` would
   bypass the text session and trigger [read-only command handling][vm].
   Keep `activeDocumentUri`, autosave settings, reload and conflict recovery intact.
2. **Make mode a transient tab choice.** Add a mode change intent and keep the
   choice on the [editor tab][state]. In [MainScreen][screen], show the selector
   for local SVG text tabs only. Reuse the existing `CodeEditor` and extract
   the [viewer controls][viewer] from the binary loader. Keep separate image
   and text positions in [WorkspaceViewports][positions]. Move focus to the
   visible surface. Prevent hidden text commands such as Paste and Delete Line
   from editing the buffer. Keep Save and Save All available in either mode.
3. **Render only the visible revision.** Pass `EditorState.content` to a
   background worker. Tie each request to the open tab, document version and
   viewport. Discard stale results after edits, reloads, mode changes or closure.
   Release superseded bitmaps. Keep native objects out of editor state.
4. **Size from the document, allocate for the screen.** Prefer positive absolute
   dimensions, then the viewBox aspect ratio for missing or relative dimensions.
   If neither supplies a usable size, use the available viewport. Re-render at
   the current scale after zoom settles. Clip to the visible area and bound
   pixel allocations before creating either bitmap. Two 32-million-pixel
   four-byte buffers alone would need about 244 MiB.

## Checks before shipping

- Follow the [SVG secure static mode][static] model. Disable scripts, animation,
  interaction and external resources. Keep same-document references working.
  Verify that local files, network resources, embedded data and external XML
  entities cannot be loaded. Check [XML processing limits][xml] separately
  from SVG resource policy. Bound input size, nesting, repeated references and
  rendering work. Test that **Code** remains usable when preview is refused.
- Test open, restore, Save As, navigation and rapid switching between two SVGs.
  With autosave off, edit, preview, switch back and undo. Verify the file on disk
  stays untouched until save. Test a disk change with unsaved edits and ensure
  the preview follows the buffer chosen during conflict resolution.
- Compare the fixtures on packaged macOS, Windows and Linux builds, including
  high-density displays. Verify keyboard focus and the selected mode in both
  themes. Confirm ordinary XML, virtual documents and [raster tabs][images]
  retain their current behavior.

[languages]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/language/BuiltinLanguageDefinitions.kt
[test]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/image/ImagePreviewTest.kt
[decoder]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/image/ImagePreview.kt
[vm]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/EditorViewModel.kt
[state]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/state/EditorState.kt
[screen]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt
[viewer]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/ImageViewer.kt
[positions]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/WorkspaceViewports.kt
[static]: https://www.w3.org/TR/SVG2/conform.html#secure-static-mode
[xml]: https://docs.oracle.com/en/java/javase/26/security/java-api-xml-processing-jaxp-security-guide.html
[images]: ../../how-to/view-images.md
[svg-editor]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/SvgEditor.kt
[svg-renderer]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/image/SvgPreview.kt
[svg-ui-test]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/ui/editor/SvgEditorUiTest.kt
