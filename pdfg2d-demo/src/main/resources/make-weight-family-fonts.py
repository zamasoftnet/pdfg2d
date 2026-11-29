"""Builds weightfamily-demibold.ttf and weightfamily-demibold-italic.ttf, two test fonts named as Windows names the
faces other than regular and bold (2026-11-29): the legacy family (name 1) is "WeightFamily Demibold", the
typographic family (name 16) "WeightFamily", as Yu Mincho Demibold's are "Yu Mincho Demibold" and "Yu Mincho".
AWT gives only the legacy family, so these fonts must be found as WeightFamily, at 600.

Run: python make-weight-family-fonts.py   (needs fontTools)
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


def build(path, style, ps):
    chars = [chr(c) for c in range(ord("a"), ord("z") + 1)] + [chr(c) for c in range(ord("A"), ord("Z") + 1)]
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
    legacy_style = "Italic" if "Italic" in style else "Regular"
    full = "WeightFamily " + style
    fb.setupNameTable({"familyName": "WeightFamily Demibold", "styleName": legacy_style, "fullName": full,
                       "psName": ps, "typographicFamily": "WeightFamily", "typographicSubfamily": style})
    fb.setupOS2(sTypoAscender=800, sTypoDescender=-200, usWinAscent=800, usWinDescent=200, usWeightClass=600)
    fb.setupPost()
    fb.save(path)


build("weightfamily-demibold.ttf", "Demibold", "WeightFamily-Demibold")
build("weightfamily-demibold-italic.ttf", "Demibold Italic", "WeightFamily-DemiboldItalic")
