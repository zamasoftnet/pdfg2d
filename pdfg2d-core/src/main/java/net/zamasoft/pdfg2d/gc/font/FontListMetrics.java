package net.zamasoft.pdfg2d.gc.font;

import java.io.Serializable;
import java.util.Arrays;

import net.zamasoft.pdfg2d.font.FontSource;

/**
 * Represents the metrics information for multiple fonts.
 * <p>
 * The ascent and descent are those of the first available font ({@link #getPrimary}), as CSS takes them for the
 * content area of an inline box (2026-12-03). They were the largest ascent and the largest descent over the whole
 * list, each normalized to the em of its own font: fonts that draw none of the text, at the end of a generic chain,
 * made every inline box taller than its font size (the Noto of Tibetan and Mongolian took a box of the Japanese Noto
 * from 1.0 em to 1.3 em, the production chain to 1.18 em).
 * </p>
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public record FontListMetrics(FontMetrics[] metrics, double ascent, double descent) implements Serializable {

	/**
	 * Creates a new FontListMetrics.
	 *
	 * @param metrics the array of font metrics
	 */
	public FontListMetrics(final FontMetrics[] metrics) {
		this(metrics, primary(metrics) == null ? 0 : primary(metrics).getAscent(),
				primary(metrics) == null ? 0 : primary(metrics).getDescent());
	}

	/**
	 * The first available font: the first font of the list that can display a space (CSS's first available font,
	 * whose unicode-range covers U+0020; an emoji font at the head of a generic chain has no space). A font without a
	 * source is taken as it is, since whether it has a space cannot be known.
	 *
	 * @param metrics the fonts of the list
	 * @return that font, the first font when none can display a space, or null for an empty list
	 */
	private static FontMetrics primary(final FontMetrics[] metrics) {
		for (final FontMetrics fm : metrics) {
			if (fm.getFontSource() == null || fm.getFontSource().canDisplay(' ')) {
				return fm;
			}
		}
		return metrics.length == 0 ? null : metrics[0];
	}

	/**
	 * Returns the first available font of the list (see {@link #primary}).
	 *
	 * @return the metrics of that font, or null for an empty list
	 */
	public FontMetrics getPrimary() {
		return primary(this.metrics);
	}

	/**
	 * Returns the number of font metrics.
	 * 
	 * @return the number of font metrics
	 */
	public int getLength() {
		return this.metrics.length;
	}

	/**
	 * Returns the font metrics at the specified index.
	 * 
	 * @param i the index
	 * @return the font metrics
	 */
	public FontMetrics getFontMetrics(final int i) {
		return this.metrics[i];
	}

	/**
	 * Returns the advance of a space (U+0020) in the font that draws it: the
	 * first font of the list that can display a space (2026-10-04).
	 * <p>
	 * Word spaces used the first font of the list. A generic family that starts
	 * with the emoji font (which has no space, and answers a space advance of
	 * half an em) widened every word space of text in the default fonts to
	 * half an em, although the space was drawn by the text font. A font without
	 * a source is taken as it is, since whether it has a space cannot be known.
	 * </p>
	 *
	 * @return the space advance, or that of the first font when none can display
	 *         a space
	 */
	public double getSpaceAdvance() {
		return this.getPrimary().getSpaceAdvance();
	}

	/**
	 * Returns the advance of a character in the font that draws it: the first font of the list that can display it
	 * (2026-12-07, for the ch unit, the advance of "0").
	 * <p>
	 * ch was the largest x-height of the list. Once only the faces of a web font that the style chooses were read,
	 * the bold faces left the list of the monospace text on the RFC pages of datatracker.ietf.org, and their
	 * {@code width: 80ch} went from 431 to 418 pt, under the 427 pt of their 72-column lines, which then broke in
	 * two; the "0" of their Noto Sans Mono is 0.6 em, 468 pt.
	 * </p>
	 *
	 * @param c the character
	 * @return the advance, or NaN when no font of the list can display it, or the font that can does not know it
	 */
	public double getCharAdvance(final int c) {
		for (final FontMetrics fm : this.metrics) {
			final FontSource source = fm.getFontSource();
			if (source == null) {
				return Double.NaN;
			}
			if (source.canDisplay(c)) {
				final short advance = source.getCharAdvance(c);
				return advance < 0 ? Double.NaN : fm.getFontSize() * advance / FontSource.DEFAULT_UNITS_PER_EM;
			}
		}
		return Double.NaN;
	}

	/**
	 * Returns the ascent of the first available font.
	 *
	 * @return the ascent
	 */
	public double getAscent() {
		return this.ascent;
	}

	/**
	 * Returns the descent of the first available font.
	 *
	 * @return the descent
	 */
	public double getDescent() {
		return this.descent;
	}

	/**
	 * Returns how far above the baseline the middle of a line of the first available font is.
	 *
	 * @return the height of the middle
	 */
	public double getMiddle() {
		final FontMetrics primary = this.getPrimary();
		return primary == null ? 0 : primary.getMiddle();
	}

	/**
	 * Returns the x-height of the first available font, which {@code ex}, {@code vertical-align: middle} and
	 * line-through take. The largest of the list moved with fallback fonts that draw nothing.
	 *
	 * @return the x-height
	 */
	public double getXHeight() {
		final FontMetrics primary = this.getPrimary();
		return primary == null ? 0 : primary.getXHeight();
	}

	/**
	 * Returns the maximum ascent among the fonts.
	 *
	 * @return the maximum ascent
	 * @deprecated kept for copper3.5, which builds against this source; use {@link #getAscent}.
	 */
	@Deprecated
	public double getMaxAscent() {
		return Arrays.stream(this.metrics).mapToDouble(FontMetrics::getAscent).max().orElse(0);
	}

	/**
	 * Returns the maximum descent among the fonts.
	 *
	 * @return the maximum descent
	 * @deprecated kept for copper3.5, which builds against this source; use {@link #getDescent}.
	 */
	@Deprecated
	public double getMaxDescent() {
		return Arrays.stream(this.metrics).mapToDouble(FontMetrics::getDescent).max().orElse(0);
	}

	/**
	 * Returns the maximum x-height among the fonts, which reads every one of them.
	 *
	 * @return the maximum x-height
	 * @deprecated kept for copper3.5, which builds against this source; use {@link #getXHeight}.
	 */
	@Deprecated
	public double getMaxXHeight() {
		return Arrays.stream(this.metrics).mapToDouble(FontMetrics::getXHeight).max().orElse(0);
	}

	@Override
	public String toString() {
		return "FontListMetrics:[" + Arrays.stream(this.metrics)
				.map(String::valueOf)
				.collect(java.util.stream.Collectors.joining(",")) + "]";
	}

	@Override
	public boolean equals(final Object o) {
		if (this == o)
			return true;
		if (!(o instanceof FontListMetrics))
			return false;
		FontListMetrics that = (FontListMetrics) o;
		return Double.compare(that.ascent, ascent) == 0 &&
				Double.compare(that.descent, descent) == 0 &&
				Arrays.equals(metrics, that.metrics);
	}

	@Override
	public int hashCode() {
		int result = Arrays.hashCode(metrics);
		result = 31 * result + Double.hashCode(ascent);
		result = 31 * result + Double.hashCode(descent);
		return result;
	}
}