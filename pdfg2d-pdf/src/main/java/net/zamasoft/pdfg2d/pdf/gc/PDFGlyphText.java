package net.zamasoft.pdfg2d.pdf.gc;

import net.zamasoft.pdfg2d.gc.text.Graphemes;
import net.zamasoft.pdfg2d.gc.text.Text;
import net.zamasoft.pdfg2d.gc.text.TextImpl;

/**
 * The text as its glyphs show it: a base and its marks drawn as one glyph are the composed character, which native CMaps
 * encode and a reader searches for (2026-12-27).
 */
final class PDFGlyphText {
	private PDFGlyphText() {
	}

	static Text display(final Text source) {
		final char[] chars = source.getChars();
		final byte[] lengths = source.getClusterLengths();
		for (int i = 0, off = 0; i < source.getGlyphCount(); off += lengths[i++]) {
			if (lengths[i] > 1 && Graphemes.composedCharacter(chars, off, lengths[i]) >= 0) {
				return compose(source);
			}
		}
		return source;
	}

	private static Text compose(final Text source) {
		final TextImpl result = new TextImpl(source.getCharOffset(), source.getFontStyle(), source.getFontMetrics());
		result.setLetterSpacing(source.getLetterSpacing());
		final char[] chars = source.getChars();
		final var shifts = source.xAdvances();
		int off = 0;
		for (int i = 0; i < source.getGlyphCount(); ++i) {
			final byte len = source.getClusterLengths()[i];
			final int cp = Graphemes.composedCharacter(chars, off, len);
			if (cp >= 0) {
				final char[] display = Character.toChars(cp);
				result.appendGlyph(display, 0, (byte) display.length, source.getGlyphIds()[i]);
			} else {
				result.appendGlyph(chars, off, len, source.getGlyphIds()[i]);
			}
			if (shifts != null && shifts.get(i) != 0) {
				result.addXAdvance(i, shifts.get(i));
			}
			off += len;
		}
		return result;
	}
}
