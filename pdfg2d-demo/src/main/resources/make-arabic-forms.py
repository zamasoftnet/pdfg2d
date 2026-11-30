"""Builds arabic-forms.ttf and arabic-presentation.ttf, test fonts for the contextual forms of Arabic (2026-11-30).

Both map alef (U+0627), beh (U+0628) and lam (U+0644), and draw every form as a different box, so a test can tell the
glyphs apart.

- arabic-forms.ttf gives the forms by GSUB: init, medi and fina single substitutions, and rlig ligatures of lam and
  alef keyed on the joined forms (lam.init + alef.fina, lam.medi + alef.fina), as BBC's fonts make them.
- arabic-presentation.ttf has no GSUB: it maps the presentation forms (U+FE8D to U+FEFC) of the three letters and the
  lam-alef ligatures to their own glyphs, as Noto Sans Arabic has them beside forms built by lookups not read here.

Run: python make-arabic-forms.py   (needs fontTools)
"""
from fontTools.feaLib.builder import addOpenTypeFeaturesFromString
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen


def box(i):
    """A box whose height tells the glyph (each glyph a different one)."""
    pen = TTGlyphPen(None)
    pen.moveTo((100, 0))
    pen.lineTo((100, 100 + i * 40))
    pen.lineTo((500, 100 + i * 40))
    pen.lineTo((500, 0))
    pen.closePath()
    return pen.glyph()


def build(path, family, names, cmap, features):
    fb = FontBuilder(1000, isTTF=True)
    fb.setupGlyphOrder(names)
    fb.setupCharacterMap(cmap)
    fb.setupGlyf({n: box(i) for i, n in enumerate(names)})
    fb.setupHorizontalMetrics({n: (600, 0) for n in names})
    fb.setupHorizontalHeader(ascent=800, descent=-200)
    fb.setupNameTable({"familyName": family, "styleName": "Regular", "psName": family + "-Regular"})
    fb.setupOS2(sTypoAscender=800, sTypoDescender=-200, usWinAscent=800, usWinDescent=200)
    fb.setupPost()
    if features:
        addOpenTypeFeaturesFromString(fb.font, features)
    fb.save(path)


forms = [".notdef", "space", "alef", "alef.fina", "beh", "beh.init", "beh.medi", "beh.fina", "lam", "lam.init",
         "lam.medi", "lam.fina", "lam_alef", "lam_alef.fina"]
build("arabic-forms.ttf", "ArabicForms", forms, {0x20: "space", 0x0627: "alef", 0x0628: "beh", 0x0644: "lam"}, """
languagesystem DFLT dflt;
languagesystem arab dflt;
feature init { sub beh by beh.init; sub lam by lam.init; } init;
feature medi { sub beh by beh.medi; sub lam by lam.medi; } medi;
feature fina { sub alef by alef.fina; sub beh by beh.fina; sub lam by lam.fina; } fina;
feature rlig { sub lam.init alef.fina by lam_alef; sub lam.medi alef.fina by lam_alef.fina; } rlig;
""")

presentation = [".notdef", "space", "alef", "beh", "lam", "uniFE8E", "uniFE90", "uniFE91", "uniFE92", "uniFEDE",
                "uniFEDF", "uniFEE0", "uniFEFB", "uniFEFC"]
build("arabic-presentation.ttf", "ArabicPresentation", presentation, {
    0x20: "space", 0x0627: "alef", 0x0628: "beh", 0x0644: "lam", 0xFE8E: "uniFE8E", 0xFE90: "uniFE90",
    0xFE91: "uniFE91", 0xFE92: "uniFE92", 0xFEDE: "uniFEDE", 0xFEDF: "uniFEDF", 0xFEE0: "uniFEE0",
    0xFEFB: "uniFEFB", 0xFEFC: "uniFEFC"}, None)
