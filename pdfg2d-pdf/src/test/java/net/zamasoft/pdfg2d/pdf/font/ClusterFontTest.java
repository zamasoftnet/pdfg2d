package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.pdf.font.cid.CMap;
import net.zamasoft.pdfg2d.pdf.font.cid.embedded.OpenTypeEmbeddedCIDFontSource;
import net.zamasoft.pdfg2d.pdf.font.cid.keyed.OpenTypeCIDKeyedFontSource;
import net.zamasoft.pdfg2d.pdf.font.cid.missing.SpaceCIDFontSource;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

class ClusterFontTest {

	private static final File FULL = new File("../pdfg2d-demo/src/main/resources/ipaexm.ttf");
	private static final File FONT = new File("src/test/resources/ipaexm-novert2500.ttf");

	/** An uninitialized CID width array yielded a zero-width space (2026-12-28). */
	@Test
	void firstSpace() throws Exception {
		var map = new CMap(new FileSource(new File(
				"src/main/resources/net/zamasoft/pdfg2d/pdf/font/builtin/cmaps/UniJIS-UTF16-H")), "UTF-16BE");
		var source = new OpenTypeCIDKeyedFontSource(map, null, FONT, 0);
		short width = source.getSpaceAdvance();
		assertTrue(width > 0, "Space advance was zero before shaping");
		assertEquals(source.getWArray().getWidth(map.getCIDTable().toCID(' ')), width, "Wrong CID for space");
	}

	/** A BOM inside text became a visible missing character (2026-12-28). */
	@Test
	void zeroWidth() throws Exception {
		for (var source : List.of(SpaceCIDFontSource.INSTANCES_LTR, SpaceCIDFontSource.INSTANCES_TB)) {
			assertTrue(source.canDisplay(0xfeff), "Missing zero-width no-break space");
			assertTrue(SpaceCIDFontSource.isInvisible(0xfeff), "An ordinary font may paint the BOM");
			var font = source.createFont("Space", null);
			assertEquals(0, font.getAdvance(font.toGID(0xfeff)), "BOM took room");
		}
	}

	private static final class Runs implements GlyphHandler {
		final List<String> glyphs = new ArrayList<>();
		final List<FontMetrics> fonts = new ArrayList<>();
		final List<Double> advances = new ArrayList<>();
		final List<Integer> gids = new ArrayList<>();

		@Override
		public void startTextRun(int offset, FontStyle style, FontMetrics metrics) {
			fonts.add(metrics);
		}

		@Override
		public void endTextRun() {
		}

		@Override
		public void glyph(int offset, char[] ch, int off, byte len, int gid) {
			glyphs.add(new String(ch, off, len));
			advances.add(fonts.getLast().getAdvance(gid));
			gids.add(gid);
		}

		@Override
		public void control(TextControl control) {
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}
	}

	private static Runs shape(FontSource[] sources, String... parts) throws Exception {
		var runs = new Runs();
		try (var manager = new FontManagerImpl(style -> sources)) {
			var shaper = manager.getTextShaper();
			shaper.setGlyphHandler(runs);
			shaper.fontStyle(new FontStyleImpl(FontFamilyList.SERIF, 12, Style.NORMAL, Weight.W_400, Direction.LTR,
					new FontPolicyList(new FontPolicyList.FontPolicy[] { FontPolicyList.FontPolicy.EMBEDDED })));
			int offset = 0;
			for (var part : parts) {
				shaper.characters(offset, part.toCharArray(), 0, part.length());
				offset += part.length();
			}
			shaper.close();
		}
		return runs;
	}

	/** A character event split a kana from its voicing mark (2026-12-28). */
	@Test
	void splitAccent() throws Exception {
		var source = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR);
		var runs = shape(new FontSource[] { source }, "か", "\u3099");
		assertEquals(List.of("か\u3099"), runs.glyphs, "Expected one glyph retaining both source characters");
	}

	/** An accent forced a change of font within a word covered by one face (2026-12-28). */
	@Test
	void wordFace() throws Exception {
		var first = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return c == 'a';
			}
		};
		var all = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return c == 'a' || c == 0xe9;
			}
		};
		var runs = shape(new FontSource[] { first, all }, "ae\u0301");
		assertEquals(1, runs.fonts.size(), "Split word despite coverage of the composed spelling");
	}

	/** A character that no font has is drawn as the one that Unicode has it equal to (2027-01-02). */
	@Test
	void equalCharacter() throws Exception {
		var font = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR);
		for (var pair : List.of("\u037E;", "\u0387\u00B7", "\u2126\u03A9", "\u212AK", "\uF900\u8C48", "\uD87E\uDC1A\u51AC",
				"\u2329\u3008")) {
			var end = pair.length() - 1;
			var runs = shape(new FontSource[] { font }, "a" + pair.substring(0, end), pair.substring(end));
			assertEquals(List.of("a", pair.substring(0, end), pair.substring(end)), runs.glyphs, "The text of the source");
			assertEquals(1, runs.fonts.size(), "The box of a missing character for " + pair);
			assertEquals(runs.gids.get(2), runs.gids.get(1), pair);
		}
		// it has these itself, in a form of their own
		var god = shape(new FontSource[] { font }, "\u795E\uFA19");
		assertNotEquals(god.gids.get(0), god.gids.get(1));
		// a font further down the list has it
		var semicolon = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return c == ';' || c == 'a';
			}
		};
		var greek = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return c == 0x37E;
			}
		};
		assertEquals(2, shape(new FontSource[] { semicolon, greek }, "a\u037E").fonts.size());
	}

	/** What shows nothing goes with the letter before it and asks for no font (2027-01-01). */
	@Test
	void silentCharacters() throws Exception {
		var first = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return c == '1' || c == '/';
			}
		};
		// a font that lists the marks, as an emoji font does
		var all = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return true;
			}
		};
		var sources = new FontSource[] { first, all };
		assertEquals(List.of("1\u200E", "/\u200E\u200F", "1"), shape(sources, "1\u200E/\u200E\u200F1").glyphs);
		assertEquals(1, shape(sources, "1\u200E/\u200E\u200F1").fonts.size(), "A mark of direction changed the font");
		assertEquals(List.of("1\u200E", "1"), shape(sources, "1", "\u200E", "1").glyphs, "Split character events");
		assertEquals(List.of("1\uFE0F\u200D", "1"), shape(sources, "1\uFE0F\u200D1").glyphs);
	}

	/** A mark with no letter before it draws nothing, from no font of the page. */
	@Test
	void leadingSilentCharacter() throws Exception {
		var all = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
			@Override
			public boolean canDisplay(int c) {
				return true;
			}
		};
		var runs = shape(new FontSource[] { all }, "\u200E1");
		assertEquals(List.of("\u200E", "1"), runs.glyphs);
		assertEquals(2, runs.fonts.size());
		assertEquals(0, runs.advances.get(0), "A mark of direction took room");
	}

	/** The non-joiner of a Persian word is a glyph of its own that takes no room, so that the text taken from the page has it. */
	@Test
	void spelledJoiners() throws Exception {
		for (final boolean has : new boolean[] { true, false }) {
			// (with an em for it, as a font that only lists it)
			var source = new OpenTypeEmbeddedCIDFontSource(FULL, 0, Direction.LTR) {
				@Override
				public boolean canDisplay(int c) {
					return c >= 0x0600 && c < 0x0700 || c == 'A' || has && c == 0x200C;
				}
			};
			var runs = shape(new FontSource[] { source }, "\u0645\u06CC\u200C\u0634");
			assertEquals(List.of("\u0645", "\u06CC", "\u200C", "\u0634"), runs.glyphs);
			assertEquals(0, runs.advances.get(2), "A non-joiner took room");
			assertEquals(List.of("A\u200C", "A"), shape(new FontSource[] { source }, "A\u200CA").glyphs);
		}
	}
}
