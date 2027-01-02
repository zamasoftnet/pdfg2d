package net.zamasoft.pdfg2d.pdf.font;

import java.util.List;

import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.LineMetrics;
import net.zamasoft.pdfg2d.gc.font.FontFamily;

/**
 * Follows the families of a style in their order: after the name of a font of Windows that is not here, the fonts of the
 * first family found stand for it, and have its lines.
 */
final class StandIns {
	private LineMetrics absent = null;

	/**
	 * @param family the family
	 * @param fonts  the fonts found so far
	 * @param start  where those of the family begin: at the end when it has none
	 */
	void family(final FontFamily family, final List<FontSource> fonts, final int start) {
		if (start == fonts.size()) {
			if (this.absent == null) {
				this.absent = WindowsFonts.lineMetrics(family.getName());
			}
			return;
		}
		final LineMetrics lines = this.absent;
		if (lines != null) {
			// The pictures of emoji at the head of a generic family are no font of text
			fonts.subList(start, fonts.size())
					.replaceAll(font -> font instanceof final PDFFontSource text ? new StandInFontSource(text, lines) : font);
			this.absent = null;
		}
	}
}
