package net.zamasoft.pdfg2d.font;

import java.io.IOException;
import java.io.Serializable;

import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GraphicsException;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.text.Text;

/**
 * Represents a font.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public interface Font extends Serializable {
	/**
	 * Returns the font source.
	 * 
	 * @return the font source
	 */
	public FontSource getFontSource();

	/**
	 * Converts a character to a glyph ID (GID).
	 *
	 * @param c the character to convert
	 * @return the glyph ID
	 */
	public int toGID(int c);

	/**
	 * Converts a character to a glyph ID with OpenType feature settings
	 * applied (e.g. GSUB single substitutions for {@code jp78}, {@code pwid}).
	 * The default ignores the features so existing implementations keep their
	 * behaviour.
	 *
	 * @param c        the character to convert
	 * @param features the feature settings (never {@code null})
	 * @return the glyph ID
	 * @since 1.3
	 */
	public default int toGID(final int c, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		return this.toGID(c);
	}

	/**
	 * Converts a display character to a glyph while retaining a possibly
	 * different logical Unicode value for extraction. Back-ends that cannot
	 * assign separate semantic aliases default to the ordinary display glyph.
	 *
	 * @param displayCodePoint the code point whose glyph is displayed
	 * @param logicalCodePoint the code point represented semantically
	 * @param features         the feature settings (never {@code null})
	 * @return the glyph ID used for drawing
	 * @since 1.3
	 */
	public default int toGID(final int displayCodePoint, final int logicalCodePoint,
			final FontFeatureSet features) {
		return this.toGID(displayCodePoint, features);
	}

	/**
	 * Whether the features' substitutions change the glyph of a character in this font, without registering anything
	 * (2026-11-30: the contextual forms of Arabic letters take the font's own form when it has one, else a presentation
	 * form, {@code ArabicJoining.glyph}). The default is false.
	 *
	 * @param c        the character
	 * @param features the features to apply
	 * @return whether the glyph changes
	 * @since 1.3
	 */
	public default boolean substitutes(final int c, final FontFeatureSet features) {
		return false;
	}

	/**
	 * Whether this is the font that draws a box for each character no other font has (2026-11-30). It "displays" every
	 * code point, but with the code point's box, not a glyph: an Arabic letter must not be replaced by its presentation
	 * form there ({@code ArabicJoining}), or the box and the extracted text show the presentation form instead of the
	 * letter. The default is false.
	 *
	 * @return whether this is the missing-glyph font
	 * @since 1.3
	 */
	public default boolean isMissingGlyphFont() {
		return false;
	}

	/**
	 * Returns the glyph's advance adjustment (in font design units, along the
	 * writing axis) from the enabled features' GPOS single adjustments (e.g.
	 * {@code palt}/{@code vpal}). The default is 0 so existing implementations
	 * keep their behaviour.
	 *
	 * @param gid      the glyph ID
	 * @param features the feature settings (never {@code null})
	 * @return the advance adjustment (usually negative for {@code palt})
	 * @since 1.3
	 */
	public default short getAdvanceAdjustment(final int gid,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		return 0;
	}

	/**
	 * Returns the glyph's placement adjustment (in font design units, along the
	 * writing axis) from the enabled features' GPOS single adjustments — the
	 * visual shift of the glyph shape that does not move the pen (e.g.
	 * {@code palt} xPlacement). The default is 0 so existing implementations
	 * keep their behaviour.
	 *
	 * @param gid      the glyph ID
	 * @param features the feature settings (never {@code null})
	 * @return the placement adjustment (usually negative for {@code palt})
	 * @since 1.3
	 */
	public default short getPlacementAdjustment(final int gid,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		return 0;
	}

	/**
	 * Returns the advance width of the glyph.
	 * 
	 * @param gid the glyph ID
	 * @return the advance width
	 */
	public short getAdvance(int gid);

	/**
	 * Returns the width of the glyph.
	 * 
	 * @param gid the glyph ID
	 * @return the width
	 */
	public short getWidth(int gid);

	/**
	 * Returns the glyph's vertical origin in horizontal design space, normalized
	 * to 1000 units per em. The ID belongs to this font (a subset CID for embedded
	 * fonts). Fonts without vertical metrics use the conventional origin of 880.
	 *
	 * @param gid the glyph ID
	 * @return the vertical position vector coordinate
	 */
	public default short getVerticalOrigin(final int gid) {
		return FontSource.DEFAULT_VERTICAL_ORIGIN;
	}

	/**
	 * Returns the kerning value between two glyphs.
	 * 
	 * @param sgid the previous glyph ID
	 * @param gid  the current glyph ID
	 * @return the kerning value
	 */
	public short getKerning(int sgid, int gid);

	/**
	 * Returns the ligature for a sequence of glyphs.
	 * Returns a negative value if no ligature exists.
	 * 
	 * @param gid the glyph ID
	 * @param cid the character ID
	 * @return the ligature glyph ID, or a negative value
	 */
	public int getLigature(int gid, int cid);

	/**
	 * Returns the ligature for a sequence of glyphs with OpenType feature
	 * settings applied. The default preserves the existing implementation's
	 * ligature behaviour, except that an explicitly disabled {@code liga}
	 * feature suppresses it.
	 *
	 * @param gid      the glyph ID
	 * @param cid      the character ID
	 * @param features the feature settings (never {@code null})
	 * @return the ligature glyph ID, or a negative value
	 * @since 1.3
	 */
	public default int getLigature(final int gid, final int cid, final FontFeatureSet features) {
		if (features.value(0x6c696761) == 0) { // 'liga'
			return -1;
		}
		return this.getLigature(gid, cid);
	}

	/**
	 * Returns the ligature of three or more characters that starts with a character and goes on with the characters
	 * after it (2026-11-29). Pairs come from {@link #getLigature(int, int, FontFeatureSet)} one character at a time;
	 * a longer ligature without the shorter ones on the way (an icon font's names) needs the whole sequence.
	 *
	 * @param gid      the glyph ID of the first character (toGID)
	 * @param ch       the characters
	 * @param off      the index in {@code ch} of the character after the first
	 * @param len      the characters available from {@code off}
	 * @param features the feature settings (never {@code null})
	 * @return the ligature glyph ID in the high 32 bits and the characters it takes, with the first, in the low 32
	 *         bits, or -1 if none
	 * @since 1.3
	 */
	public default long getLongLigature(final int gid, final char[] ch, final int off, final int len,
			final FontFeatureSet features) {
		return -1;
	}

	/**
	 * Draws the text run to the graphics context.
	 * 
	 * @param gc   the graphics context
	 * @param text the text to draw
	 * @throws IOException       if an I/O error occurs
	 * @throws GraphicsException if a graphics error occurs
	 */
	public void drawTo(GC gc, Text text) throws IOException, GraphicsException;
}
