#!/usr/bin/env python3
"""Build the terminal's original dot glyphs with JetBrains Mono's cell metrics.

Regenerate with: uv run --with fonttools==4.69.1 tools/export_terminal_braille.py
"""
from pathlib import Path

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

FONTS = Path(__file__).resolve().parents[1] / "app/desktop/src/jvmMain/resources/fonts"
# Unicode assigns bits 6 and 7 to the two dots in the bottom row.
DOTS = ((0, 0), (0, 1), (0, 2), (1, 0), (1, 1), (1, 2), (0, 3), (1, 3))
ADVANCE = 600
RADIUS = 74


def main() -> None:
    font = FontBuilder(1000, isTTF=True)
    font.font.recalcTimestamp = False
    font.setupHead(created=3800000000, modified=3800000000)
    mapping = {cp: f"uni{cp:04X}" for cp in range(0x2800, 0x2900)}
    font.setupGlyphOrder([".notdef", *mapping.values()])
    font.setupCharacterMap(mapping)
    glyphs = {".notdef": TTGlyphPen(None).glyph()}
    metrics = {".notdef": (ADVANCE, 0)}
    for cp, name in mapping.items():
        pen = TTGlyphPen(None)
        for bit, (column, row) in enumerate(DOTS):
            if not (cp & (1 << bit)):
                continue
            x, y = 150 + 300 * column, 840 - 320 * row
            r = RADIUS
            pen.moveTo((x - r, y))
            pen.qCurveTo((x - r, y + r), (x, y + r))
            pen.qCurveTo((x + r, y + r), (x + r, y))
            pen.qCurveTo((x + r, y - r), (x, y - r))
            pen.qCurveTo((x - r, y - r), (x - r, y))
            pen.closePath()
        glyph = pen.glyph()
        glyph.recalcBounds(None)
        glyphs[name] = glyph
        metrics[name] = (ADVANCE, glyph.xMin)

    font.setupGlyf(glyphs)
    font.setupHorizontalMetrics(metrics)
    font.setupHorizontalHeader(ascent=1020, descent=-300)
    font.setupNameTable({
        "familyName": "JetaProg Braille",
        "styleName": "Regular",
        "psName": "JetaProgBraille-Regular",
        "fullName": "JetaProg Braille Regular",
    })
    font.setupOS2(
        version=4, sTypoAscender=1020, sTypoDescender=-300, usWinAscent=1020,
        usWinDescent=300, fsSelection=192, sxHeight=550, sCapHeight=730, fsType=0,
    )
    font.setupPost(isFixedPitch=1)
    font.save(FONTS / "JetaProgBraille-Regular.ttf")


if __name__ == "__main__":
    main()
