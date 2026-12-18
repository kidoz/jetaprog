# Desktop font resources

## Font families in the desktop app

[Fonts.kt][fonts] maps the TTF resources to Compose font families.

| Symbol | Role |
| --- | --- |
| `JetaProgFonts.uiFont` | Inter for interface text |
| `JetaProgFonts.codeFont` | JetBrains Mono for the terminal, diffs and editor fallback |
| `JetaProgFonts.editorFamilies` | Lazy mappings for JetBrains Mono, Iosevka and Fira Code |
| `editorFontNames` | Bundled editor families plus supported families found on the host |
| `editorTextStyle()` | Shared style for editor text, line numbers and the settings preview |

[CodeEditor.kt][editor] uses the selected family’s membership in `editorFamilies`
to determine whether it can use fixed-width layout for large files.
The printable characters accepted by `Char.singleCell()` in [EditorViewport.kt][viewport]
must each have the same advance as a space in every bundled editor face.

## Bundled files

The [desktop font resources][resources] contain the original TTF files and their
SIL Open Font License 1.1 notices. Each release link identifies the source of the bundled files.

| Release | Included faces | Notice |
| --- | --- | --- |
| [Inter 4.1][inter] | Regular, Medium, SemiBold, Bold, Italic, BoldItalic from `extras/ttf` | [Inter-OFL.txt][ofl-i] |
| [JetBrains Mono 2.304][jb] | Light, Regular, Medium, Bold, Italic, BoldItalic | [OFL.txt][jb-ofl] |
| [Iosevka 34.9.2][iosevka] | Regular from `PkgTTF-Iosevka-34.9.2.zip` | [Iosevka-OFL.txt][iosevka-ofl] |
| [Fira Code 6.2][fira] | Regular and Bold from `ttf` | [FiraCode-OFL.txt][fira-ofl] |

[export_terminal_braille.py](../../../tools/export_terminal_braille.py) generates
`JetaProgBraille-Regular.ttf` separately to match JetBrains Mono terminal cells.

## Related guides

- [Verify a replacement editor font](../how-to/verify-editor-fonts.md)
- [How the editor measures text](../../explanation/editor-layout.md)
- [Editor font settings and defaults](../../reference/editor-fonts.md)

[resources]: ../../../app/desktop/src/jvmMain/resources/fonts
[inter]: https://github.com/rsms/inter/releases/tag/v4.1
[jb]: https://github.com/JetBrains/JetBrainsMono/releases/tag/v2.304
[iosevka]: https://github.com/be5invis/Iosevka/releases/tag/v34.9.2
[fira]: https://github.com/tonsky/FiraCode/releases/tag/6.2
[ofl-i]: ../../../app/desktop/src/jvmMain/resources/fonts/Inter-OFL.txt
[jb-ofl]: ../../../app/desktop/src/jvmMain/resources/fonts/OFL.txt
[iosevka-ofl]: ../../../app/desktop/src/jvmMain/resources/fonts/Iosevka-OFL.txt
[fira-ofl]: ../../../app/desktop/src/jvmMain/resources/fonts/FiraCode-OFL.txt
[fonts]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/theme/Fonts.kt
[editor]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/CodeEditor.kt
[viewport]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/EditorViewport.kt
