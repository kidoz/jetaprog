#!/usr/bin/env python3
"""Build the terminal's symbol glyphs with JetBrains Mono's cell metrics.

Regenerate with: uv run --with fonttools==4.69.1 tools/export_terminal_braille.py
"""
from math import cos, sin, tau
from pathlib import Path

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

FONTS = Path(__file__).resolve().parents[1] / "app/desktop/src/jvmMain/resources/fonts"
# Unicode assigns bits 6 and 7 to the two dots in the bottom row.
DOTS = ((0, 0), (0, 1), (0, 2), (1, 0), (1, 1), (1, 2), (0, 3), (1, 3))
ADVANCE = 600
MIDDLE_DOT = 0x00B7
DOT_OPERATOR = 0x22C5
FOUR_DOTS = 0x2E2C
FIVE_DOTS = 0x2059
HEAVY_CHECK_MARK = 0x2714
CENTER_Y = 340
# Spoke count and tip half-width. A zero width gives a pointed star.
ASTERISKS = {0x2722: (4, 58), 0x2733: (8, 24), 0x2736: (6, 0), 0x273B: (6, 50), 0x273D: (8, 56)}


def draw_dot(pen: TTGlyphPen, x: int, y: int, r: int) -> None:
    pen.moveTo((x - r, y))
    pen.qCurveTo((x - r, y + r), (x, y + r))
    pen.qCurveTo((x + r, y + r), (x + r, y))
    pen.qCurveTo((x + r, y - r), (x, y - r))
    pen.qCurveTo((x - r, y - r), (x - r, y))
    pen.closePath()


def draw_asterisk(pen: TTGlyphPen, spokes: int, tip: int) -> None:
    # Rotate each spoke around the same point as the middle dot.
    for i in range(spokes):
        angle = tau * i / spokes
        c, s = cos(angle), sin(angle)

        def point(x: int, y: int) -> tuple[int, int]:
            return round(ADVANCE / 2 + x * c + y * s), round(CENTER_Y + y * c - x * s)

        root = point(-24, 60) if tip else point(-56, 97)
        if i == 0:
            pen.moveTo(root)
        else:
            pen.lineTo(root)
        if tip:
            pen.lineTo(point(-tip, 260 - tip))
            pen.qCurveTo(point(-tip, 260), point(tip, 260), point(tip, 260 - tip))
            pen.lineTo(point(24, 60))
        else:
            pen.lineTo(point(0, 270))
    pen.closePath()


def main() -> None:
    font = FontBuilder(1000, isTTF=True)
    font.font.recalcTimestamp = False
    font.setupHead(created=3800000000, modified=3800000000)
    symbols = (MIDDLE_DOT, DOT_OPERATOR, FOUR_DOTS, FIVE_DOTS, HEAVY_CHECK_MARK, *ASTERISKS)
    mapping = {cp: f"uni{cp:04X}" for cp in (*range(0x2800, 0x2900), *symbols)}
    font.setupGlyphOrder([".notdef", *mapping.values()])
    font.setupCharacterMap(mapping)
    glyphs = {".notdef": TTGlyphPen(None).glyph()}
    metrics = {".notdef": (ADVANCE, 0)}
    for cp, name in mapping.items():
        pen = TTGlyphPen(None)
        if cp == MIDDLE_DOT:
            draw_dot(pen, ADVANCE // 2, CENTER_Y, 80)
        elif cp in (DOT_OPERATOR, FOUR_DOTS, FIVE_DOTS):
            # Grok animates these punctuation marks in a single terminal cell.
            if cp != DOT_OPERATOR:
                for x in (150, 450):
                    for y in (CENTER_Y - 150, CENTER_Y + 150):
                        draw_dot(pen, x, y, 64)
            if cp != FOUR_DOTS:
                draw_dot(pen, ADVANCE // 2, CENTER_Y, 64)
        elif cp == HEAVY_CHECK_MARK:
            pen.moveTo((44, 325))
            pen.lineTo((126, 407))
            pen.lineTo((238, 295))
            pen.lineTo((470, 556))
            pen.lineTo((556, 480))
            pen.lineTo((243, 126))
            pen.closePath()
        elif cp in ASTERISKS:
            draw_asterisk(pen, *ASTERISKS[cp])
        else:
            for bit, (column, row) in enumerate(DOTS):
                if cp & (1 << bit):
                    draw_dot(pen, 150 + 300 * column, 840 - 320 * row, 74)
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
