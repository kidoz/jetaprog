# Open Java library and framework declarations

Use **Go to Declaration** in a Java project to read a JDK class, dependency
or framework annotation. JetaProg uses the Eclipse Java language server
(`jdtls`) for these lookups. The command must be on the IDE’s PATH.
If you run JetaProg from this repository, you can add the folder containing
the `jdtls` launcher for a single run.

```sh
PATH="/path/to/jdtls/bin:$PATH" ./gradlew :app:desktop:run
```

1. Open a Java source file in a trusted project and allow the server to
   finish importing the build.
2. Right-click a reference such as `List` or Spring’s `@RestController` and
   choose **Go to Declaration**. If several declarations appear, choose one.
3. Check the **Read-only** bar for the library and document name. You can
   select, copy, search and follow another declaration in this tab.
4. Use **Back** to return to your original caret, including unsaved edits.
   **Forward** revisits the library. See [Keymap](change-keymap.md) for your
   current shortcuts.

Library tabs stay in the current session. Closing the workspace discards
them. They never enter the saved list of recent files. Each tab can
display up to 4,194,304 UTF-16 code units.

## If a declaration is missing

- Check that the Java plugin is enabled and the dependency is available
  to the file’s module. A project may still be importing when the first
  source file opens.
- On Apple Silicon, JetaProg defaults to ARM64 JDK discovery for the Java
  server. This avoids an import failure when an Intel-only JDK cannot run.
  An explicit `JAVA_ARCH` environment setting takes precedence.
- If the server has no matching sources, it may supply decompiled Java.
  The reconstructed text and line numbers can differ from the original.
  Some server distributions have no decompiler. Make the matching sources
  available to the Java project and retry from the original reference.
- If the server restarts, an open library tab remains a snapshot. Reopen
  the declaration from your project to obtain a fresh copy.

This feature follows Java references. Framework configuration keys,
dependency injection choices and Kotlin library declarations need separate
language support.
