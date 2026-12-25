# View images in editor tabs

Select an image in **Project** or choose **File → Open File…**. Large images
fit the window. Small images open at their actual size.

## Edit an SVG

Local `.svg` files open in **Image**. Select **Code** to edit the XML in the
same tab. Return to **Image** to see your changes, even before saving.
Switching views preserves the selection and undo history. Save and autosave
work in both views.

Switching tabs keeps your choice. Closing and reopening the file or restoring
the workspace starts in **Image** again. Following a search match or diagnostic
opens **Code** at the target.

The preview is static. It skips scripts, animation and images referenced by
file, network or data URLs. If the preview fails, select **Open Code**, correct
the XML and select **Image** to try again. The preview accepts up to 2 MiB of
UTF-8 source and 32,768 pixels per side. Complex drawings can also exceed the
renderer’s limits. If the visible area exceeds 8,388,608 pixels, zoom out.

## Zoom and pan

Click the image to give it keyboard focus.

| Action | Mouse or toolbar | Keyboard |
| --- | --- | --- |
| Zoom in or out | Scroll over the area of interest or use the magnifiers | `+` or `-` |
| Move around a magnified image | Drag the image | Arrow keys |
| Return to the full image | **Fit** | `F` |
| Match each image pixel to one screen pixel | **1:1** | `0` |
| Show transparency against a grid | Toggle **Checkerboard** | Focus the checkbox and press Space |

Switching tabs preserves zoom, position and the checkerboard setting. Reopening
a project restores its image tabs with the default view.

## Compare images in Git

Select a changed raster image in **Version Control**. A staged change compares
HEAD with the index. An unstaged change compares the index with the file on
disk. In Git history, the comparison uses the selected commit and its first
parent. Added and deleted images show only the available version.

Each pane shows the dimensions and file size. Use **1:1** or the zoom controls
to compare at the same scale. **Fit** fits each image to its pane. Narrow
windows stack the two versions. The pair shares a 32 MiB file budget and a
32-million-pixel decoding budget.

## Read-only images

The viewer opens JPEG (`.jpg` and `.jpeg`), PNG, ICO, BMP, GIF and WebP files.
The tab shows the format, dimensions and file size. It shows the largest
available ICO image and the first frame of an animation.
If another program updates an image in the watched project, the viewer
refreshes it. If the file is missing or incomplete, restore it on disk and
choose **Retry**.

To limit memory use, previews accept files up to 32 MiB and images up to
32 million pixels, with neither side longer than 32,768 pixels.
