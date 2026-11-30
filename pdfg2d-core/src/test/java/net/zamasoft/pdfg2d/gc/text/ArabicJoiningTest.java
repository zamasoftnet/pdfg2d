package net.zamasoft.pdfg2d.gc.text;

import static net.zamasoft.pdfg2d.gc.text.ArabicJoining.FINA;
import static net.zamasoft.pdfg2d.gc.text.ArabicJoining.INIT;
import static net.zamasoft.pdfg2d.gc.text.ArabicJoining.ISOL;
import static net.zamasoft.pdfg2d.gc.text.ArabicJoining.MEDI;
import static net.zamasoft.pdfg2d.gc.text.ArabicJoining.NONE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The contextual forms of Arabic letters within a word, from their joining types (2026-11-30, ArabicJoining).
 */
public class ArabicJoiningTest {
	private static byte[] forms(final String s) {
		final char[] ch = ("x" + s + "x").toCharArray();
		final byte[] out = new byte[s.length()];
		ArabicJoining.forms(ch, 1, s.length(), out);
		return out;
	}

	@Test
	public void testForms() {
		// beh (dual-joining)
		assertArrayEquals(new byte[] { ISOL }, forms("ب"));
		assertArrayEquals(new byte[] { INIT, MEDI, FINA }, forms("ببب"));
		// alef (right-joining) joins only towards the letter before it
		assertArrayEquals(new byte[] { INIT, FINA }, forms("با"));
		assertArrayEquals(new byte[] { ISOL, ISOL }, forms("اب"));
		assertArrayEquals(new byte[] { INIT, FINA, INIT, FINA }, forms("بابا"));
		// a mark is transparent: it takes no form and does not break the joining
		assertArrayEquals(new byte[] { INIT, NONE, FINA }, forms("بَب"));
		// tatweel and zero-width joiner cause joining; zero-width non-joiner and a space break it
		assertArrayEquals(new byte[] { INIT, NONE }, forms("بـ"));
		assertArrayEquals(new byte[] { INIT, NONE }, forms("ب‍"));
		assertArrayEquals(new byte[] { ISOL, NONE, ISOL }, forms("ب‌ب"));
		assertArrayEquals(new byte[] { ISOL, NONE, ISOL }, forms("ب ب"));
		// Persian and Urdu letters: keheh and farsi yeh are dual-joining, yeh barree right-joining
		assertArrayEquals(new byte[] { INIT, MEDI, FINA }, forms("کیے"));
		// the characters around those given are not seen, and others take no form
		assertArrayEquals(new byte[] { NONE, NONE }, forms("ab"));
	}

	@Test
	public void testSyriacAndNko() {
		// Syriac (2026-12-01): beth and gamal dual-joining, dalath right-joining, a vowel mark transparent
		assertArrayEquals(new byte[] { INIT, MEDI, FINA }, forms("\u0712\u0713\u0715"));
		assertArrayEquals(new byte[] { INIT, NONE, FINA }, forms("\u0712\u0730\u0710"));
		assertArrayEquals(new byte[] { ISOL, INIT, FINA }, forms("\u0710\u0712\u0713"));
		// Syriac supplement for Malayalam: nga dual-joining
		assertArrayEquals(new byte[] { INIT, FINA }, forms("\u0860\u0860"));
		// N'Ko: the letters dual-joining
		assertArrayEquals(new byte[] { INIT, MEDI, FINA }, forms("\u07CA\u07CB\u07CC"));
	}

	@Test
	public void testHasJoining() {
		assertTrue(ArabicJoining.hasJoining("aب".toCharArray(), 0, 2));
		assertFalse(ArabicJoining.hasJoining("abcא".toCharArray(), 0, 4));
	}
}
