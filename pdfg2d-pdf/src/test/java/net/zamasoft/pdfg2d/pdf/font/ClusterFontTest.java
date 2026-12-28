package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
