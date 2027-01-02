package net.zamasoft.pdfg2d.pdf.font.cid.missing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests that the space font handles fixed-width spaces with defined widths (U+2000..U+200A, etc.) (2026-09-04). */
class SpaceCIDFontTest {
	@Test
	void fixedWidthSpacesAreDisplayableWithTheirAdvance() {
		final var source = SpaceCIDFontSource.INSTANCES_LTR;
		final int[] spaces = { 0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009,
				0x200A, 0x205F, 0x3000 };
		for (final int c : spaces) {
			assertTrue(source.canDisplay(c), "U+" + Integer.toHexString(c));
		}
		assertFalse(source.canDisplay('A'));
		final var font = (SpaceCIDFont) source.createFont("SPACE", null);
		assertEquals(200, font.getAdvance(font.toGID(0x2009)));
		assertEquals(100, font.getAdvance(font.toGID(0x200A)));
		assertEquals(1000, font.getAdvance(font.toGID(0x3000)));
		assertEquals(500, font.getAdvance(font.toGID(0x0020)));
		assertEquals(0, font.getAdvance(font.toGID(0x200B)));
	}

	/** A variation selector no font has is drawn as nothing, not as a box (2026-12-05). */
	@Test
	void variationSelectorsAreInvisible() {
		final var source = SpaceCIDFontSource.INSTANCES_LTR;
		for (final int c : new int[] { 0xFE00, 0xFE0E, 0xFE0F, 0xE0100, 0xE01EF }) {
			assertTrue(source.canDisplay(c), "U+" + Integer.toHexString(c));
		}
		assertFalse(source.canDisplay(0xFE10));
		final var font = (SpaceCIDFont) source.createFont("SPACE", null);
		assertEquals(0, font.getAdvance(font.toGID(0xFE0F)));
		assertEquals(0, font.getAdvance(font.toGID(0xE0100)));
	}

	/**
	 * So are the tags after a flag, the bidi isolates and the other characters of no mark (2026-12-29), and the
	 * anchors of an annotation (2027-01-01).
	 */
	@Test
	void ignorableCharactersAreInvisible() {
		final var source = SpaceCIDFontSource.INSTANCES_LTR;
		final var font = (SpaceCIDFont) source.createFont("SPACE", null);
		for (final int c : new int[] { 0x034F, 0x061C, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180E, 0x180F, 0x200B, 0x200C,
				0x200D, 0x200E, 0x200F, 0x202A, 0x202E, 0x2060, 0x2064, 0x2066, 0x2067, 0x2068, 0x2069, 0x206F, 0x3164, 0xFEFF,
				0xFFA0, 0xFFF0, 0xFFF9, 0xFFFB, 0x1BCA0, 0x1D173, 0xE0001, 0xE0067, 0xE007F }) {
			assertTrue(source.canDisplay(c), "U+" + Integer.toHexString(c));
			assertEquals(0, font.getAdvance(font.toGID(c)), "U+" + Integer.toHexString(c));
		}
		for (final int c : new int[] { 0xAD, 0x0300, 0x0350, 0x1161, 0x17B6, 0x1810, 0x2010, 0x2030, 0x2070, 0x3165,
				0xFFFD, 0x1F3F4 }) {
			assertFalse(source.canDisplay(c), "U+" + Integer.toHexString(c));
		}
	}
}
