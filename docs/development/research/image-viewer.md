# Viewing JPEG, PNG and ICO files in editor tabs

Research proposal · 20 December 2026

**Recommendation** — Open `.jpg`, `.jpeg`, `.png` and `.ico` files in read-only tabs using the Skia decoder already bundled with Compose Desktop. Show the largest available ICO image. The main work is keeping binary files out of the text editor throughout the tab lifecycle.

## What works with the existing dependencies

I ran a headless JVM probe on macOS ARM64 with JDK 26.0.2, Compose Desktop 1.12.2 and Skiko 0.150.2. I compared `Codec.makeFromData(...).readPixels()` with the `Image.makeFromEncoded(...).use { it.toComposeImageBitmap() }` path in [JetaProgLogo.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/components/JetaProgLogo.kt). I sampled decoded pixels to check the results. This tested decoding and Compose conversion only. The viewer is still a proposal.

| Input | Observed result | Implication |
| --- | --- | --- |
| JPEG, including a 48 × 24 sample with EXIF orientation 6 | The codec returned 48 × 24 with origin `RIGHT_TOP`. The Compose image path returned 24 × 48. | Apply orientation exactly once. Use displayed dimensions for Fit and the size label. |
| [Bundled PNG](../../../app/desktop/src/jvmMain/resources/icon.png) and a synthetic transparent PNG | 1024 × 1024 logo with a transparent corner. The synthetic half-transparent red pixel retained its alpha. | Offer a checkerboard behind transparent pixels. |
| [Bundled ICO](../../../app/desktop/src/jvmMain/resources/icon.ico) with six bitmap entries from 16 to 256 px | Both paths returned 256 × 256 with transparency. The codec reported one frame. | A frame count cannot populate an icon size picker. |
| ICO containing one 32 × 32 PNG | Both paths preserved the size and half-transparent red pixel. | No separate reader needed for this encoding in the tested runtime. |
| Single-frame GIF, BMP and WebP | All three produced 32 × 32 Compose bitmaps. | Candidates for later static previews. Animation was untested. |
| Truncated ICO and plain text named `fake.jpg` | Both paths rejected the input. | Keep an error inside the tab with Retry. |
| PNG truncated to 55 of 91 bytes | The Compose image path produced a blank-looking bitmap. The codec reported incomplete input during pixel decoding. | Successful header parsing alone cannot establish that the image loaded. |

[Skia's ICO implementation](https://skia.googlesource.com/skia/+/refs/heads/main/src/codec/SkIcoCodec.cpp) handles PNG and bitmap entries and defaults to the largest candidate. The [standard JDK ImageIO readers](https://docs.oracle.com/en/java/javase/26/docs/api/java.desktop/javax/imageio/package-summary.html) cover JPEG and PNG. The probe found no stock ICO reader. [TwelveMonkeys](https://github.com/haraldk/TwelveMonkeys#file-formats-supported) offers one if a target runtime fails the ICO checks or separate icon sizes become a requirement. Verify entry selection before adopting it.

## How the viewer should behave

Follow [IntelliJ IDEA's project tree workflow](https://www.jetbrains.com/help/idea/view-images-in-ide.html). Opening an image from the tree, File → Open File…, or Recent Files should select the same tab for the same URI. Keep path breadcrumbs, pinning and normal tab navigation. Start large images fitted to the available space and small images at actual size. Provide Fit, 100%, zoom in/out, pan and a transparency toggle. At 100%, map one image pixel to one device pixel, including on high-density screens. Show format, dimensions and file size. Leave editing, animation, SVG rendering and ICO size selection for separate work.

## Integration plan

1. **Route before reading text.** [EditorViewModel.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/viewmodel/EditorViewModel.kt) calls `readDocument` from open, restore and reload. The underlying [JVM filesystem](../../../core/platform/src/jvmMain/kotlin/su/kidoz/jetaprog/platform/filesystem/JvmFileSystem.kt) uses `Files.readString` with UTF-8 by default. Both bundled assets raised `MalformedInputException` in that path. Classify local paths case-insensitively and verify the encoded format against the supported set. Leave virtual documents alone. Never retry a failed image as editable text.
2. **Separate tab identity from text state.** Give [EditorTab](../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/state/EditorState.kt) a kind defaulting to text. Keep the image URI on the tab, clear active text state and leave `activeDocumentUri` null for images. Branch in `activateTab` before its required text session lookup. Update `revealEditor` and navigation to use the active tab URI for focus and history. Skip caret positioning for images. Guard edits, Save, Save As, autosave, undo, tokenization, lint and language server events in the view model.
3. **Decode only the visible image.** In [MainScreen.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/MainScreen.kt), select a desktop image viewer before installing text controls or requesting symbol breadcrumbs. Keep native objects out of shared state. Read a bounded stream off the UI thread, retain existing link checks, validate dimensions with 64-bit arithmetic and budget decoded memory before allocating. A 12,000 × 8,000 image needs about 366 MiB at four bytes per pixel even before copies. Prefer explicit `Codec.readPixels()` error handling and apply `encodedOrigin` when drawing. Release temporary native resources and discard late results from closed or superseded tabs.
4. **Restore and refresh by path.** [ProjectSession.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt) already saves file paths and the active index. Reclassify on restore, deduplicate against all tabs and sync only text sessions. Use [ProjectFileObserver.kt](../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectFileObserver.kt) reload and recheck events to invalidate previews. Show a missing-file message with Retry or Close on deletion. Refresh inactive images on next activation.

## Checks before shipping

- Repeat the decoder cases on packaged macOS, Windows and Linux builds. Confirm the native runtime with `./gradlew :app:desktop:dependencyInsight --configuration jvmRuntimeClasspath --dependency skiko-awt-runtime`. Include a visibly asymmetric rotated JPEG to verify orientation beyond dimensions.
- Open a dirty source tab, switch to an image and attempt to paste and save. Return to the source and verify its unsaved text, cursor and undo history. Run Save All from the image tab and verify that only the source file changed. Verify zero text reads or language server events for image paths.
- Restore a mixed workspace with an image active. Test duplicate opens, navigation, external replacement, deletion and recreation. Close a tab during a slow decode and verify its result cannot appear in another tab.
- Exercise corrupt data, excessive dimensions and large compressed inputs. Check that the viewer stays responsive and reports why a preview failed. Test keyboard controls, transparency and 100% scaling in both themes.
