package net.zamasoft.pdfg2d.font;

import java.io.IOException;

import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;

/**
 * Implementation of {@link FontMetrics}.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class FontMetricsImpl implements FontMetrics {
	private static final long serialVersionUID = 1L;

	protected final FontStore fontStore;

	protected final FontSource source;

	protected final double size;

	protected final double ascent, descent;

	/** The style's OpenType feature settings (advance adjustments, etc.). */
	protected final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features;

	protected final FontStyle.Direction direction;

	protected final FontStyle.TextOrientation textOrientation;

	protected Font font = null;

	/**
	 * Creates a new FontMetricsImpl.
	 *
	 * @param fontStore  the font store
	 * @param fontSource the font source
	 * @param fontStyle  the font style
	 */
	public FontMetricsImpl(final FontStore fontStore, final FontSource fontSource, final FontStyle fontStyle) {
		this.fontStore = fontStore;
		this.source = fontSource;
		this.features = fontStyle.getFeatures();
		this.direction = fontStyle.getDirection();
		this.textOrientation = fontStyle.getTextOrientation();
		this.size = fontStyle.getSize();

		final var direction = fontStyle.getDirection();
		double ascent, descent;
		switch (direction) {
			case LTR, RTL -> {
				// Horizontal
				ascent = this.size * this.source.getAscent() / FontSource.DEFAULT_UNITS_PER_EM;
				descent = this.size * this.source.getDescent() / FontSource.DEFAULT_UNITS_PER_EM;
			}
			case TB -> {
				// Vertical
				ascent = descent = this.size / 2.0;
			}
			default -> throw new IllegalStateException();
		}
		final double remainder = (this.size - ascent - descent);
		if (remainder != 0) {
			final double afrac = ascent / (ascent + descent);
			final double dfrac = descent / (ascent + descent);
			ascent = this.size * afrac;
			descent = this.size * dfrac;
		}
		// The letters scaled to the em are off the middle of the line where the font asks for more than an em: the top of
		// a character of the Japanese Noto was outside its background. An em around the middle is inside too (2027-01-01).
		this.ascent = Math.max(ascent, this.size / 2.0 + this.getMiddle());
		this.descent = Math.max(descent, this.size / 2.0 - this.getMiddle());
	}

	/**
	 * Returns the font, loading it lazily from the font store if necessary.
	 *
	 * @return the font instance
	 * @throws RuntimeException wrapping any {@link java.io.IOException} that occurs
	 */
	public Font getFont() {
		if (this.font == null) {
			try {
				this.font = this.fontStore.useFont(this.source);
			} catch (final IOException e) {
				throw new RuntimeException(e);
			}
		}
		return this.font;
	}

	@Override
	public FontSource getFontSource() {
		return this.source;
	}

	@Override
	public double getAscent() {
		return this.ascent;
	}

	@Override
	public double getDescent() {
		return this.descent;
	}

	@Override
	public double getMiddle() {
		return this.direction == FontStyle.Direction.TB ? 0 : this.size * this.source.getMiddle() / FontSource.DEFAULT_UNITS_PER_EM;
	}

	@Override
	public double getFontSize() {
		return this.size;
	}

	@Override
	public double getXHeight() {
		// Asked for, not kept (2027-01-02): a variable font makes an instance of itself to measure its x, and a generic
		// family lists hundreds of them that draw nothing (366 files and ten seconds for a page of one font)
		return this.size * this.source.getXHeight() / FontSource.DEFAULT_UNITS_PER_EM;
	}

	@Override
	public double getSpaceAdvance() {
		return this.size * this.source.getSpaceAdvance() / FontSource.DEFAULT_UNITS_PER_EM;
	}

	@Override
	public double getAdvance(final int gid) {
		double advance = this.size * this.getFont().getAdvance(gid) / FontSource.DEFAULT_UNITS_PER_EM;
		if (!this.features.isEmpty()) {
			advance += this.getAdvanceAdjustment(gid);
		}
		return advance;
	}

	@Override
	public double getAdvanceAdjustment(final int gid) {
		if (this.features.isEmpty()) {
			return 0;
		}
		return this.size * this.getFont().getAdvanceAdjustment(gid, this.features)
				/ FontSource.DEFAULT_UNITS_PER_EM;
	}

	@Override
	public double getPlacementAdjustment(final int gid) {
		if (this.features.isEmpty()) {
			return 0;
		}
		return this.size * this.getFont().getPlacementAdjustment(gid, this.features)
				/ FontSource.DEFAULT_UNITS_PER_EM;
	}

	@Override
	public double getWidth(final int gid) {
		return this.size * this.getFont().getWidth(gid) / FontSource.DEFAULT_UNITS_PER_EM;
	}

	/** Packed {@code kern} tag for the explicit-off check. */
	private static final int TAG_KERN = 0x6b65726e;

	@Override
	public double getKerning(final int gid, final int sgid) {
		// font-feature-settings "kern" 0: disable only when explicitly off (unspecified=-1
		// remains enabled by default). Both the push model and the new pipeline delegate here.
		if (this.features.value(TAG_KERN) == 0) {
			return 0;
		}
		return this.size * this.getFont().getKerning(gid, sgid) / FontSource.DEFAULT_UNITS_PER_EM;
	}

	/**
	 * Returns the ligature glyph ID for the given glyph and following character.
	 * OpenType feature policy is applied by the font implementation.
	 *
	 * @param gid the current glyph ID
	 * @param cid the following character code
	 * @return the ligature glyph ID, or a negative value if none exists
	 */
	public int getLigature(final int gid, final int cid) {
		return this.getFont().getLigature(gid, cid, this.features);
	}

	/**
	 * Returns the ligature of three or more characters starting with a character (Font#getLongLigature).
	 *
	 * @param gid the glyph ID of the first character
	 * @param ch  the characters
	 * @param off the index of the character after the first
	 * @param len the characters available from {@code off}
	 * @return the ligature glyph ID in the high 32 bits and its length in characters in the low ones, or -1
	 */
	public long getLongLigature(final int gid, final char[] ch, final int off, final int len) {
		return this.getFont().getLongLigature(gid, ch, off, len, this.features);
	}

	/**
	 * Returns whether the given character can be displayed by this font.
	 *
	 * @param c the character code
	 * @return {@code true} if the character can be displayed
	 */
	public boolean canDisplay(final int c) {
		if (this.direction == FontStyle.Direction.TB
				&& this.textOrientation == FontStyle.TextOrientation.UPRIGHT
				&& this.source.getDirection() == FontStyle.Direction.TB) {
			// The source may be a wrapper (font configuration, unicode-range):
			// asking it keeps the wrapper's own ranges (2026-10-06; before, only a
			// bare OpenTypeFontSource was asked, and configured fonts lost their
			// upright half-width characters to the next font in the list)
			return this.source.canDisplayUpright(c);
		}
		return this.getFontSource().canDisplay(c);
	}

	@Override
	public String toString() {
		return super.toString() + ":[fontSource=" + this.source + "]";
	}
}
