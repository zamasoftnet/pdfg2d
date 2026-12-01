package net.zamasoft.pdfg2d.font.otf;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;

/**
 * The x-height and the cap height are the heights of x and H (2026-12-01). A font without them answers the defaults,
 * not the box of its .notdef glyph: the fixture has neither letter and a .notdef 1 em high. IPAex Mincho's are the
 * integer bounds that enclose the outlines in units of 1000 (fontTools' bounds: x 988 and H 1444 units of 2048, 482.4
 * and 705.1).
 */
class OpenTypeHeightsTest {
	@Test
	void fontWithoutTheLettersAnswersTheDefaults() throws Exception {
		final var source = new OpenTypeFontSource(new File("src/test/resources/sansjp-novorg-subset.otf"), 0,
				Direction.LTR);
		assertEquals(500, source.getXHeight());
		assertEquals(700, source.getCapHeight());
	}

	@Test
	void fontWithTheLettersMeasuresThem() throws Exception {
		final var source = new OpenTypeFontSource(new File("../pdfg2d-demo/src/main/resources/ipaexm.ttf"), 0,
				Direction.LTR);
		assertEquals(484, source.getXHeight());
		assertEquals(706, source.getCapHeight());
	}
}
