# Verify a replacement editor font

After replacing a bundled editor face, run these checks from the repository root.

1. Compare the new TTF files and license notice in the [font resources][resources]
   with the [bundled files table](../reference/fonts.md#bundled-files). Update the release,
   faces and notice links if they changed.
2. Check the horizontal advance of each printable character accepted by
   `Char.singleCell()` in [EditorViewport.kt][viewport]. Each glyph must be present
   and have the same advance as the space in that face. The editor treats tabs as spaces.
3. Run the desktop interaction tests and the settings persistence tests.

   ```sh
   ./gradlew :app:desktop:uiTest :core:settings:jvmTest
   ```

   The desktop tests cover the font picker, operator rendering and typing in wrapped files.
4. Inspect the screenshots in `app/desktop/build/reports/uiTest/artifacts/`.
   Compare the preview at regular and enlarged scales. Check for clipped characters
   and make sure line numbers still align with the corresponding lines of code.

See [how the editor measures text](../../explanation/editor-layout.md) for the reason behind the width check.

[resources]: ../../../app/desktop/src/jvmMain/resources/fonts
[viewport]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/editor/EditorViewport.kt
