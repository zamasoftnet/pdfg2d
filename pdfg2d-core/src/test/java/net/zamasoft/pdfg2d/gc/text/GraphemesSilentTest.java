package net.zamasoft.pdfg2d.gc.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The characters that show nothing (2027-01-01): a date copied from a dialog of Windows carries marks of direction, and a
 * name carries variation selectors. They take no room, no font and no place of their own in a line.
 */
public class GraphemesSilentTest {
	@Test
	public void marksOfDirectionAreHidden() {
		for (final int c : new int[] { 0x200E, 0x200F, 0x202A, 0x202E, 0x2061, 0x2064, 0x2066, 0x2069, 0x206F, 0x061C, 0xFFF9,
				0xFFFB }) {
			assertTrue(Graphemes.hidden(c), Integer.toHexString(c));
			assertTrue(Graphemes.silent(c), Integer.toHexString(c));
			assertTrue(Graphemes.joins('A', c), Integer.toHexString(c));
		}
		for (final int c : new int[] { ' ', 'A', 0x00A0, 0x00AD, 0x200B, 0x2010, 0x2028, 0x2060, 0x2065, 0x3000, 0xFEFF, 0xFFFC }) {
			assertFalse(Graphemes.hidden(c), Integer.toHexString(c));
			assertFalse(Graphemes.silent(c), Integer.toHexString(c));
		}
	}

	@Test
	public void joinersAndSelectorsAreSilentButNotHidden() {
		for (final int c : new int[] { 0x200C, 0x200D, 0x034F, 0x17B4, 0x180B, 0x180F, 0xFE00, 0xFE0F, 0xE0100, 0xE01EF, 0xE0020,
				0xE007F }) {
			assertTrue(Graphemes.silent(c), Integer.toHexString(c));
			assertFalse(Graphemes.hidden(c), Integer.toHexString(c));
		}
	}

	/** What a line looks at to break has no place of its own either, and stays a break opportunity. */
	@Test
	public void zeroWidthSpacesAdjoinWithoutBeingSilent() {
		for (final int c : new int[] { 0x200B, 0x2060, 0xFEFF, 0x200E, 0x3099, 0xFE0F }) {
			assertTrue(Graphemes.adjoins(0x304B, c), Integer.toHexString(c));
		}
		assertFalse(Graphemes.adjoins(0x304B, 0x304D));
		assertFalse(Graphemes.adjoins('A', ' '));
	}

	@Test
	public void theLastShownCharacterIsBeforeTheSilentOnes() {
		final char[] name = "x\u845B\uDB40\uDD00\u200Ey".toCharArray();
		assertEquals(2, Graphemes.shownEnd(name, 0, 5));
		assertEquals(0x845B, Graphemes.last(name, 0, 5));
		assertEquals(6, Graphemes.shownEnd(name, 0, 6));
		assertEquals('y', Graphemes.last(name, 0, 6));
		// Nothing shown at all: the whole range, as for any other character
		assertEquals(5, Graphemes.shownEnd(name, 4, 5));
		assertEquals(0x200E, Graphemes.last(name, 4, 5));
	}

	@Test
	public void joinersSpellPersianAndIndianWords() {
		for (final int letter : new int[] { 0x06CC, 0x0915, 0x0D9A, 0x1000, 0x1780, 0x1820 }) {
			assertTrue(Graphemes.spells(letter, 0x200C), Integer.toHexString(letter));
			assertTrue(Graphemes.spells(letter, 0x200D), Integer.toHexString(letter));
			assertFalse(Graphemes.spells(letter, 0x200E), Integer.toHexString(letter));
		}
		for (final int letter : new int[] { 'f', 0x05D0, 0x10A0, 0x3042, 0x6771 }) {
			assertFalse(Graphemes.spells(letter, 0x200C), Integer.toHexString(letter));
		}
	}
}
