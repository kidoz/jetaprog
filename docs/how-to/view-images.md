# View images in editor tabs

Select an image in **Project** or choose **File → Open File…**. The read-only
tab shows the image format, dimensions and file size. It opens large images
at a scale that fits the window and small images at their actual size.

Click the image to give it keyboard focus.

| Action | Mouse or toolbar | Keyboard |
| --- | --- | --- |
| Zoom in or out | Scroll over the area of interest or use the magnifiers | `+` or `-` |
| Move around a magnified image | Drag the image | Arrow keys |
| Return to the full image | **Fit** | `F` |
| Match each image pixel to one screen pixel | **1:1** | `0` |
| Show transparency against a grid | Toggle **Checkerboard** | Focus the checkbox and press Space |

Switching tabs preserves zoom, position and the checkerboard setting. Reopening
a project restores its image tabs with the default view. If another program
updates an image in the watched project, the viewer refreshes it. If the file
is missing or incomplete, restore it on disk and choose **Retry**.

## Supported images

The viewer opens JPEG (`.jpg` and `.jpeg`), PNG, ICO, BMP, GIF and WebP files.
It shows the largest available ICO image and the first frame of an animation.
To limit memory use, previews accept files up to 32 MiB and images up to
32 million pixels, with neither side longer than 32,768 pixels.
