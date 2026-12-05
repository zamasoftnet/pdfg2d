"""Builds coverage-a.ttf and coverage-b.ttf, two test fonts that differ in what they cover (2026-11-29).

CoverageA has the ASCII letters and the space; CoverageB has the ASCII letters and the Vietnamese letters
u+01B0 (ư), u+1EC5 (ễ) and u+1EE3 (ợ); since 2026-12-05 also u+0259 (ə) and u+2060 (the word
joiner, a visible box 600 wide). Set as "CoverageA, CoverageB", a Vietnamese word has to come wholly from
CoverageB, not its plain letters from CoverageA and the others from CoverageB.

Run: python make-coverage-fonts.py   (needs fontTools)
"""
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen


def box(width):
    pen = TTGlyphPen(None)
    pen.moveTo((50, 0))
    pen.lineTo((50, 700))
    pen.lineTo((width - 50, 700))
    pen.lineTo((width - 50, 0))
    pen.closePath()
    return pen.glyph()


def build(path, family, extra):
    chars = [chr(c) for c in range(ord("a"), ord("z") + 1)] + [chr(c) for c in range(ord("A"), ord("Z") + 1)] + extra
    names = [".notdef", "space"] + ["g%04X" % ord(c) for c in chars]
    fb = FontBuilder(1000, isTTF=True)
    fb.setupGlyphOrder(names)
    cmap = {0x20: "space"}
    cmap.update({ord(c): "g%04X" % ord(c) for c in chars})
    fb.setupCharacterMap(cmap)
    glyphs = {n: box(600) for n in names}
    glyphs["space"] = TTGlyphPen(None).glyph()
    fb.setupGlyf(glyphs)
    fb.setupHorizontalMetrics({n: (600, 0) for n in names})
    fb.setupHorizontalHeader(ascent=800, descent=-200)
    fb.setupNameTable({"familyName": family, "styleName": "Regular", "psName": family + "-Regular"})
    fb.setupOS2(sTypoAscender=800, sTypoDescender=-200, usWinAscent=800, usWinDescent=200)
    fb.setupPost()
    fb.save(path)


build("coverage-a.ttf", "CoverageA", [])
build("coverage-b.ttf", "CoverageB", ["ư", "ễ", "ợ", "ə", "\u2060"])
