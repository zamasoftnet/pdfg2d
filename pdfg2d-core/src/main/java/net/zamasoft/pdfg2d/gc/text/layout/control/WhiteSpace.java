package net.zamasoft.pdfg2d.gc.text.layout.control;

import net.zamasoft.pdfg2d.gc.font.FontListMetrics;

/**
 * Represents a white space control element ({@code ' '}) in the text layout.
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class WhiteSpace extends Control {
	private final FontListMetrics flm;
	private final int charOffset;
	private double advance = 0;

	/**
	 * Constructs a new WhiteSpace whose advance is initialised to the space
	 * advance of the font that draws a space (FontListMetrics#getSpaceAdvance).
	 *
	 * @param flm        the font list metrics used to determine advance, ascent
	 *                   and descent
	 * @param charOffset the character offset of this element in the source string
	 */
	public WhiteSpace(final FontListMetrics flm, final int charOffset) {
		this.flm = flm;
		this.advance = this.flm.getSpaceAdvance();
		this.charOffset = charOffset;
	}

	@Override
	public int getCharOffset() {
		return this.charOffset;
	}

	@Override
	public char getControlChar() {
		return '\u0020';
	}

	@Override
	public double getAdvance() {
		return this.advance;
	}

	/**
	 * Sets the word spacing.
	 * 
	 * @param wordSpacing the word spacing to set
	 */
	public void setWordSpacing(final double wordSpacing) {
		this.advance = wordSpacing + this.flm.getSpaceAdvance();
	}

	/**
	 * Returns the word spacing that the advance includes (0 for a collapsed space).
	 *
	 * @return the word spacing
	 */
	public double getWordSpacing() {
		return this.advance == 0 ? 0 : this.advance - this.flm.getSpaceAdvance();
	}

	/**
	 * Collapses the white space (sets advance to 0).
	 */
	public void collapse() {
		this.advance = 0;
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p>
	 * Uses the metrics of the first font in the list, consistent with the
	 * advance ({@code getFontMetrics(0)}). Using the list-wide maximum
	 * (which typically includes a CJK fallback with a taller ascent) made
	 * every line containing this control element taller than the specified
	 * line-height by a few percent, while lines without one stayed exact
	 * (2026-08-09).
	 * </p>
	 */
	@Override
	public double getAscent() {
		return this.flm.getFontMetrics(0).getAscent();
	}

	@Override
	public double getDescent() {
		return this.flm.getFontMetrics(0).getDescent();
	}

	@Override
	public String toString() {
		return "[SPACE]";
	}
}
