# Why changing fonts can move line breaks

A monospaced font gives each ordinary code character the same horizontal space,
called a cell. The width of that cell varies between fonts. At the same font size,
Iosevka uses narrower cells than JetBrains Mono. With word wrap on, more characters
can fit across the same window before the editor wraps a line. The file still
contains the same line breaks.

The editor also uses cell widths to reduce the work of laying out large files.
For example, a row of 80 lowercase `i` characters takes up exactly as much space as
80 uppercase `W` characters in each bundled editor font. When all the characters
occupy one cell, the editor can find the widest row by counting characters.

Combining marks and glyphs drawn from fallback fonts can break that assumption.
The editor keeps the parts of those rows that need measurement. For fonts supplied
by the operating system, it uses general text measurement because the exact font
files can vary between machines.

[Change the editor font](../how-to/change-editor-font.md) or
[look up the bundled faces](../development/reference/fonts.md#bundled-files).
