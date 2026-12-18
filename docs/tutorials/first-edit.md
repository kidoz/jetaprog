# Make your first edit

In this tutorial you'll open a folder as a project, edit one Kotlin file and
check the result on disk. You won't need a build script or a Kotlin compiler.

## Prepare a sample file

Create a new folder called `first-edit`. Inside it, use a plain text editor to
save the following line as `Greeting.kt`.

```kotlin
val greeting = "Hello"
```

## Open the folder

1. Start JetaProg. If you're working from a checkout, see the
   [build and run commands](../../README.md#build--run).
2. On the welcome screen, choose **Open** and select the `first-edit` folder.
   If a project is already open, use **File → Open Project**.
3. In the **Project** panel, click `Greeting.kt`. A tab with the same name opens
   and shows the line you saved.

## Edit and save

Place the caret just after `Hello`, inside the quotes. Type `, JetaProg!`.
Your file should now look like this.

```kotlin
val greeting = "Hello, JetaProg!"
```

Choose **File → Save**. Reopen `Greeting.kt` from disk in your plain text editor.
You should see the new greeting there too.

To make the code easier to read, try [changing the editor font](../how-to/change-editor-font.md).
