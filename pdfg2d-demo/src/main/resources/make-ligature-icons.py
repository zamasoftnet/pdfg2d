"""Builds ligature-icons.ttf, a test font made like an icon font (2026-11-29).

The letters a, b, c, d and x are a single point (empty, as Material Icons maps the letters of its icon names), and
GSUB rlig (required ligatures) joins a+b+c into a filled square and b+d into a filled triangle. It tests that a font
whose letters are empty is still chosen for them when they make a ligature, that rlig applies, and that a ligature of
three components is formed without a shorter one on the way.

Run: python make-ligature-icons.py   (needs fontTools)
"""
from fontTools.feaLib.builder import addOpenTypeFeaturesFromString
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen


def point():
    pen = TTGlyphPen(None)
    pen.moveTo((0, 0))
    pen.lineTo((0, 0))
    pen.closePath()
    return pen.glyph()


def square():
    pen = TTGlyphPen(None)
    pen.moveTo((100, 0))
    pen.lineTo((100, 800))
    pen.lineTo((900, 800))
    pen.lineTo((900, 0))
    pen.closePath()
    return pen.glyph()


def triangle():
    pen = TTGlyphPen(None)
    pen.moveTo((100, 0))
    pen.lineTo((500, 800))
    pen.lineTo((900, 0))
    pen.closePath()
    return pen.glyph()


names = [".notdef", "a", "b", "c", "d", "x", "space", "icon_abc", "icon_bd"]
fb = FontBuilder(1000, isTTF=True)
fb.setupGlyphOrder(names)
fb.setupCharacterMap({ord("a"): "a", ord("b"): "b", ord("c"): "c", ord("d"): "d", ord("x"): "x", 0x20: "space"})
glyphs = {n: point() for n in names}
glyphs["icon_abc"] = square()
glyphs["icon_bd"] = triangle()
fb.setupGlyf(glyphs)
fb.setupHorizontalMetrics({n: (1000, 0) for n in names})
fb.setupHorizontalHeader(ascent=800, descent=-200)
fb.setupNameTable({"familyName": "LigatureIcons", "styleName": "Regular", "psName": "LigatureIcons-Regular"})
fb.setupOS2(sTypoAscender=800, sTypoDescender=-200, usWinAscent=800, usWinDescent=200)
fb.setupPost()
addOpenTypeFeaturesFromString(fb.font, """
feature rlig {
    sub a b c by icon_abc;
    sub b d by icon_bd;
} rlig;
""")
fb.save("ligature-icons.ttf")

# The same font with every GSUB lookup wrapped in an extension lookup (type 7), as Material Symbols ships
# its rlig ligatures (2026-12-08, real-site round 21).
from fontTools.ttLib.tables import otTables as ot

ext = fb.font
ext["name"].setName("LigatureIconsExt", 1, 3, 1, 0x409)
ext["name"].setName("LigatureIconsExt-Regular", 6, 3, 1, 0x409)
for lookup in ext["GSUB"].table.LookupList.Lookup:
    wrapped = []
    for sub in lookup.SubTable:
        e = ot.ExtensionSubst()
        e.Format = 1
        e.ExtensionLookupType = lookup.LookupType
        e.ExtSubTable = sub
        wrapped.append(e)
    lookup.SubTable = wrapped
    lookup.LookupType = 7
ext.save("ligature-icons-ext.ttf")
