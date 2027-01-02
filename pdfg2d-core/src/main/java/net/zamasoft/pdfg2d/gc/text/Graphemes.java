package net.zamasoft.pdfg2d.gc.text;

import java.text.Normalizer;

/** Character boundaries shared by shaping and layout. A grapheme may still take several glyphs (2026-12-27). */
public final class Graphemes {
	private Graphemes() {
	}

	private static boolean regional(final int c) {
		return c >= 0x1F1E6 && c <= 0x1F1FF;
	}

	public static boolean selector(final int c) {
		return c >= 0xFE00 && c <= 0xFE0F || c >= 0xE0100 && c <= 0xE01EF;
	}

	/**
	 * A format character that shows nothing and goes with the character before it (2027-01-01): the marks, embeddings and
	 * isolates of direction, as in the dates and paths copied from the dialogs of Windows, the operators of formulas
	 * that are not written, and the annotation anchors. Not the characters a line looks at to break, U+200B, U+2060 and
	 * U+FEFF.
	 */
	public static boolean hidden(final int c) {
		return c >= 0x200E && c <= 0x200F || c >= 0x202A && c <= 0x202E || c >= 0x2061 && c <= 0x206F && c != 0x2065
				|| c == 0x061C || c == 0x180E || c >= 0xFFF9 && c <= 0xFFFB;
	}

	/** Whether a character may change the glyph before it and shows nothing where it does not. */
	public static boolean silent(final int c) {
		return hidden(c) || selector(c) || c == 0x200C || c == 0x200D || c == 0x034F || c == 0x17B4 || c == 0x17B5
				|| c >= 0x180B && c <= 0x180F || c >= 0xE0020 && c <= 0xE007F;
	}

	/**
	 * Whether a joiner or a non-joiner is part of the spelling of a word, as in Persian and the scripts of India: the text
	 * taken from the page must keep it, though it shows nothing (2027-01-01).
	 */
	public static boolean spells(final int previous, final int c) {
		return (c == 0x200C || c == 0x200D) && (previous >= 0x0600 && previous <= 0x109F || previous >= 0x1780 && previous <= 0x18AF);
	}

	/** Whether a character has no place of its own in a line: letter-spacing and justification pass it over. */
	public static boolean adjoins(final int previous, final int c) {
		return c == 0x200B || c == 0x2060 || c == 0xFEFF || silent(c) || joins(previous, c);
	}

	/** The end of the characters that a glyph shows, before the silent ones behind them. */
	public static int shownEnd(final char[] ch, final int off, final int limit) {
		for (int end = limit; end > off;) {
			final int c = Character.codePointBefore(ch, end, off);
			if (!silent(c)) {
				return end;
			}
			end -= Character.charCount(c);
		}
		return limit;
	}

	/** The last character that a glyph shows. */
	public static int last(final char[] ch, final int off, final int limit) {
		return Character.codePointBefore(ch, shownEnd(ch, off, limit), off);
	}

	public static boolean joins(final int previous, final int c) {
		if (previous <= 0) {
			return false;
		}
		// Neither Latin letters nor ordinary kana and ideographs can extend a cluster (2026-12-27).
		if (c < 0x0300 || c >= 0x3041 && c <= 0x9FFF && c != 0x3099 && c != 0x309A) {
			return false;
		}
		if (previous == 0x200D && Character.isExtendedPictographic(c)
				|| previous == 0x094D && c >= 0x0915 && c <= 0x0939
				|| c == 0x200D || c == 0x200C || c >= 0x1F3FB && c <= 0x1F3FF || c >= 0xE0020 && c <= 0xE007F
				|| c == 0x0E33 || c == 0x0EB3 || regional(previous) && regional(c) || hidden(c)) {
			return true;
		}
		if (c >= 0x1100 && c <= 0x11FF || c >= 0xAC00 && c <= 0xD7A3) {
			final boolean l = previous >= 0x1100 && previous < 0x1160;
			final boolean v = previous >= 0x1160 && previous < 0x11A8;
			final boolean syllable = previous >= 0xAC00 && previous <= 0xD7A3;
			if (c < 0x1160 || c >= 0xAC00) {
				return l;
			}
			return c < 0x11A8 ? l || v || syllable && (previous - 0xAC00) % 28 == 0
					: v || syllable || previous >= 0x11A8 && previous <= 0x11FF;
		}
		return switch (Character.getType(c)) {
		case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true;
		default -> false;
		};
	}

	/** Consume a glyph. Regional indicators pair from the start of a run of flags. */
	public static int after(final int previous, final char[] ch, final int off, final int len) {
		int end = off + len;
		while (end > off && hidden(ch[end - 1])) {
			--end;
		}
		if (end == off) {
			return previous;
		}
		final int last = Character.codePointBefore(ch, end, off);
		return regional(last) && (len > 2 || regional(previous)) ? -1 : last;
	}

	public static int end(final char[] ch, final int off, final int limit) {
		int previous = Character.codePointAt(ch, off, limit);
		int i = off + Character.charCount(previous);
		while (i < limit) {
			final int cp = Character.codePointAt(ch, i, limit);
			if (!joins(previous, cp)) {
				break;
			}
			i += Character.charCount(cp);
			previous = regional(previous) && regional(cp) ? -1 : cp;
		}
		return i;
	}

	public static int count(final char[] ch) {
		int count = 0;
		for (int i = 0; i < ch.length; i = end(ch, i, ch.length)) {
			++count;
		}
		return count;
	}

	/** The characters with their marks composed. */
	public static char[] composed(final char[] ch, final int off, final int limit) {
		for (int i = off + 1; i < limit; ++i) {
			if (joins(ch[i - 1], ch[i])) {
				return Normalizer.normalize(new String(ch, off, limit - off), Normalizer.Form.NFC).toCharArray();
			}
		}
		return java.util.Arrays.copyOfRange(ch, off, limit);
	}

	/** A single composed code point, or -1. Never normalize the text stored with the glyph. */
	public static int composedCharacter(final char[] ch, final int off, final int len) {
		final int first = Character.codePointAt(ch, off, off + len);
		final int next = off + Character.charCount(first);
		if (len > 8 || next >= off + len || !joins(first, Character.codePointAt(ch, next, off + len))) {
			return -1;
		}
		final String nfc = Normalizer.normalize(new String(ch, off, len), Normalizer.Form.NFC);
		return nfc.codePointCount(0, nfc.length()) == 1 ? nfc.codePointAt(0) : -1;
	}

	/**
	 * The character that Unicode has a character equal to, itself for most: the semicolon for the Greek question mark, the
	 * letter for the signs of the ohm, the kelvin and the &aring;ngstr&ouml;m, the unified ideograph for a compatibility one.
	 */
	public static int standard(final int c) {
		if (c < 0x374 || c > 0x387 && c < 0x1F71 || c > 0x232A && c < 0xF900 || c > 0xFAD9 && c < 0x2F800 || c > 0x2FA1D) {
			return c;
		}
		final String nfc = Normalizer.normalize(Character.toString(c), Normalizer.Form.NFC);
		return nfc.codePointCount(0, nfc.length()) == 1 ? nfc.codePointAt(0) : c;
	}
}
