package net.zamasoft.pdfg2d.pdf.font;

import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.FontSourceWrapper;
import net.zamasoft.pdfg2d.font.LineMetrics;
import net.zamasoft.pdfg2d.pdf.ObjectRef;

/**
 * A font in the place of another font, with the lines of that one: an {@code alias} of the font settings, or the font
 * taken for a name that is not here ({@link StandIns}). In a PDF file it is the font it wraps.
 */
public final class StandInFontSource extends FontSourceWrapper implements PDFFontSource {
	private static final long serialVersionUID = 1L;

	private final LineMetrics lineMetrics;

	public StandInFontSource(final PDFFontSource source, final LineMetrics lineMetrics) {
		super(drawing(source));
		this.lineMetrics = lineMetrics;
	}

	/** The font that draws the letters of a source. */
	public static FontSource drawing(final FontSource source) {
		return source instanceof final StandInFontSource standIn ? standIn.source : source;
	}

	/** The font that draws the letters. */
	public FontSource getSource() {
		return this.source;
	}

	@Override
	public LineMetrics getLineMetrics() {
		return this.lineMetrics;
	}

	@Override
	public PDFFont createFont(final String name, final ObjectRef fontRef) {
		return ((PDFFontSource) this.source).createFont(name, fontRef);
	}

	@Override
	public Type getType() {
		return ((PDFFontSource) this.source).getType();
	}
}
