package net.zamasoft.pdfg2d.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.otf.OpenTypeFontSource;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontListMetrics;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.TextOrientation;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;

/**
 * The advance of a character in the font of a list that draws it, for the ch unit (2026-12-07). ch was the largest
 * x-height of the list; on the RFC pages of datatracker.ietf.org it moved with the faces that drew nothing, and the
 * 72-column lines broke in two.
 *
 * <p>
 * The test font has a space of 300/1000 em and an "A" of 600/1000 em, and no "0".
 * </p>
 */
class CharAdvanceTest {
	private static final File FONT = new File("src/test/resources/no-postscript-name.ttf");

	@AfterAll
	static void release() {
		OpenTypeFontSource.release(FONT);
	}

	private static FontMetrics metrics(final FontSource source) {
		final FontStyle style = new FontStyleImpl(FontFamilyList.SERIF, 12, FontStyle.Style.NORMAL,
				FontStyle.Weight.W_400, Direction.LTR, FontPolicyList.FONT_POLICY_CORE_CID_KEYED_VALUE,
				FontFeatureSet.EMPTY, true, true, TextOrientation.MIXED, FontSource.NORMAL_WIDTH_CLASS, null);
		return new FontMetricsImpl(null, source, style);
	}

	@Test
	void theAdvanceIsReadFromTheGlyph() throws Exception {
		final var source = new OpenTypeFontSource(FONT, 0, Direction.LTR);
		assertEquals(600, source.getCharAdvance('A'));
		assertEquals(300, source.getCharAdvance(' '));
		assertTrue(source.getCharAdvance('0') < 0, "no glyph, no advance");
	}

	@Test
	void theFirstFontThatDisplaysTheCharacterGivesIt() throws Exception {
		final var source = new OpenTypeFontSource(FONT, 0, Direction.LTR);
		final FontSource withoutA = new FontSourceWrapper(source) {
			@Override
			public boolean canDisplay(final int c) {
				return c != 'A' && super.canDisplay(c);
			}
		};
		final FontSource narrow = new FontSourceWrapper(source) {
			@Override
			public short getCharAdvance(final int c) {
				return 250;
			}
		};
		final var list = new FontListMetrics(new FontMetrics[] { metrics(withoutA), metrics(narrow) });
		assertEquals(12 * 0.25, list.getCharAdvance('A'), 1e-9);
		assertEquals(12 * 0.3, list.getCharAdvance(' '), 1e-9);
	}

	@Test
	void unknownWhenNoFontDisplaysIt() throws Exception {
		final var source = new OpenTypeFontSource(FONT, 0, Direction.LTR);
		assertTrue(Double.isNaN(new FontListMetrics(new FontMetrics[] { metrics(source) }).getCharAdvance('0')));
	}

	@Test
	void unknownWhenTheFontThatDisplaysItDoesNotKnow() throws Exception {
		final var source = new OpenTypeFontSource(FONT, 0, Direction.LTR);
		final FontSource unknown = new FontSourceWrapper(source) {
			@Override
			public short getCharAdvance(final int c) {
				return -1;
			}
		};
		// The next font is not asked: it does not draw the character
		final var list = new FontListMetrics(new FontMetrics[] { metrics(unknown), metrics(source) });
		assertTrue(Double.isNaN(list.getCharAdvance('A')));
	}
}
