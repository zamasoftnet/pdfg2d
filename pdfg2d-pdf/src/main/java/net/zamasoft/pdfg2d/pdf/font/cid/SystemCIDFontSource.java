package net.zamasoft.pdfg2d.pdf.font.cid;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.Serializable;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import net.zamasoft.pdfg2d.font.AbstractFontSource;
import net.zamasoft.pdfg2d.font.BBox;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.Panose;

/**
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public abstract class SystemCIDFontSource extends AbstractFontSource implements CIDFontSource {
	private static final long serialVersionUID = 1L;

	private static final char[] X = new char[] { 'x' };

	private static final char[] H = new char[] { 'H' };

	private static final char[] S = new char[] { ' ' };

	protected final Font awtFont;

	protected String fontName;

	private BBox bbox = null;

	private short ascent, descent, xHeight, capHeight, spaceAdvance;

	protected Panose panose = null;

	/**
	 * The languages whose family names are aliases too (2026-11-29): a Japanese font's family is 游明朝 or ＭＳ 明朝
	 * in Japanese, and only the name in the default locale was registered, so a document asking for the Japanese name
	 * found no font.
	 */
	private static final Locale[] NAME_LOCALES = { Locale.ENGLISH, Locale.JAPANESE,
			Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE, Locale.KOREAN };

	public SystemCIDFontSource(Font awtFont) {
		this.awtFont = awtFont = awtFont.deriveFont(1000f);
		this.fontName = awtFont.getFontName();
		final Set<String> names = new LinkedHashSet<>();
		names.add(awtFont.getFamily());
		names.add(awtFont.getPSName());
		for (final Locale locale : NAME_LOCALES) {
			names.add(awtFont.getFamily(locale));
		}
		for (final String family : names.toArray(new String[0])) {
			names.add(familyWithoutWeight(family));
		}
		names.remove(null);
		this.aliases = names.toArray(new String[0]);
		final String style = styleName(awtFont);
		this.setItalic(awtFont.isItalic() || style.contains("italic") || style.contains("oblique"));
		Float weight = (Float) awtFont.getAttributes().get(TextAttribute.WEIGHT);
		if (weight == null) {
			// A font AWT reads from a file says nothing of its weight: every one was 500, and a family's regular,
			// light and bold faces were one (Yu Gothic's normal weight took YuGothic-Bold). Read it from the name
			this.setWeight(weightOfStyle(style));
			return;
		}
		double rweight = Math.max(weight.doubleValue(), TextAttribute.WEIGHT_EXTRA_LIGHT.doubleValue());
		rweight = Math.min(rweight, TextAttribute.WEIGHT_ULTRABOLD.doubleValue());
		rweight = (rweight - TextAttribute.WEIGHT_EXTRA_LIGHT.doubleValue())
				/ (TextAttribute.WEIGHT_ULTRABOLD.doubleValue() - TextAttribute.WEIGHT_EXTRA_LIGHT.doubleValue());
		if (rweight <= 0.1) {
			this.setWeight(Weight.W_100);
		} else if (rweight <= 0.2) {
			this.setWeight(Weight.W_200);
		} else if (rweight <= 0.3) {
			this.setWeight(Weight.W_300);
		} else if (rweight <= 0.4) {
			this.setWeight(Weight.W_400);
		} else if (rweight <= 0.5) {
			this.setWeight(Weight.W_500);
		} else if (rweight <= 0.6) {
			this.setWeight(Weight.W_600);
		} else if (rweight <= 0.7) {
			this.setWeight(Weight.W_700);
		} else if (rweight <= 0.8) {
			this.setWeight(Weight.W_800);
		} else {
			this.setWeight(Weight.W_900);
		}
	}

	/**
	 * The weight words a family name may end with, in lower case without spaces or hyphens (2026-11-29). Windows gives
	 * the faces other than regular, bold and their italics a family of their own (Yu Mincho Demibold, Yu Gothic Light,
	 * BIZ UDMincho Medium), and AWT gives that name, not the typographic family the faces share: 游明朝 in bold took
	 * the regular face, and BIZ UDMincho, which has only a medium face, was not found at all.
	 */
	private static final Set<String> WEIGHT_WORDS = Set.of("thin", "hairline", "extralight",
			"ultralight", "light", "semilight", "demilight", "medium", "semibold", "demibold", "demi", "bold",
			"extrabold", "ultrabold", "heavy", "black", "extrablack", "ultrablack");

	/**
	 * The family name without the weight words it ends with ("Yu Mincho Demibold" → "Yu Mincho", "Gill Sans Ultra
	 * Bold" → "Gill Sans"), null when it ends with none or is nothing else ("Blackadder ITC", "Bahnschrift SemiLight
	 * SemiCondensed": a width word last keeps the name as it is, or the condensed faces would join the normal ones).
	 */
	static String familyWithoutWeight(final String family) {
		if (family == null) {
			return null;
		}
		final String[] words = family.trim().split("\\s+");
		final int end = weightWordsStart(words);
		return end == words.length ? null : String.join(" ", Arrays.copyOf(words, end));
	}

	/** Where the weight words the family name ends with start, the number of words when there are none. */
	private static int weightWordsStart(final String[] words) {
		int end = words.length;
		while (end > 1) {
			// two words first: "Ultra Bold" is one weight, not "Ultra" before bold
			if (end > 2 && WEIGHT_WORDS.contains(styleWord(words[end - 2] + words[end - 1]))) {
				end -= 2;
			} else if (WEIGHT_WORDS.contains(styleWord(words[end - 1]))) {
				--end;
			} else {
				break;
			}
		}
		return end;
	}

	private static String styleWord(final String word) {
		return word.toLowerCase(Locale.ROOT).replaceAll("[\\s_-]", "");
	}

	/**
	 * The style part of a font's name, in lower case without spaces or hyphens: the weight words its family name ends
	 * with ("Yu Mincho Demibold" → "demibold") and its English full name after the family name ("Yu Gothic Bold" →
	 * "bold"), or, when both are empty, the PostScript name after its last hyphen ("URWBookman-Demi" → "demi"). Not
	 * the rest of the family name: "Blackadder ITC" is not black.
	 */
	static String styleName(final Font awtFont) {
		final String full = awtFont.getFontName(Locale.ENGLISH);
		final String family = awtFont.getFamily(Locale.ENGLISH);
		String style = full != null && family != null && full.startsWith(family) ? full.substring(family.length())
				: "";
		if (family != null) {
			final String[] words = family.trim().split("\\s+");
			final int start = weightWordsStart(words);
			style = String.join("", Arrays.copyOfRange(words, start, words.length)) + style;
		}
		if (style.isBlank()) {
			final String ps = awtFont.getPSName();
			final int hyphen = ps == null ? -1 : ps.lastIndexOf('-');
			style = hyphen > 0 ? ps.substring(hyphen + 1) : "";
		}
		return style.toLowerCase(Locale.ROOT).replaceAll("[\\s_-]", "");
	}

	/** The weight a style name says (Thin 100 … Black 900), 400 when it says none. */
	static Weight weightOfStyle(final String style) {
		if (style.contains("black")) {
			return Weight.W_900;
		}
		if (style.contains("extrabold") || style.contains("ultrabold") || style.contains("heavy")) {
			return Weight.W_800;
		}
		if (style.contains("semibold") || style.contains("demibold") || style.contains("demi")) {
			return Weight.W_600;
		}
		if (style.contains("bold")) {
			return Weight.W_700;
		}
		if (style.contains("extralight") || style.contains("ultralight")) {
			return Weight.W_200;
		}
		if (style.contains("thin") || style.contains("hairline")) {
			return Weight.W_100;
		}
		if (style.contains("light")) {
			return Weight.W_300;
		}
		if (style.contains("medium")) {
			return Weight.W_500;
		}
		return Weight.W_400;
	}

	public Direction getDirection() {
		return Direction.LTR;
	}

	public Font getAwtFont() {
		return this.awtFont;
	}

	public void setFontName(String fontName) {
		this.fontName = fontName;
	}

	public Panose getPanose() {
		return this.panose;
	}

	public void setPanose(Panose panose) {
		this.panose = panose;
	}

	public FontRenderContext getFontRenderContext() {
		return SystemFontRenderContext.SHARED_INSTANCE;
	}

	private void loadMetrics() {
		if (this.bbox != null) {
			return;
		}
		if (this.awtFont.canDisplay('H') || this.awtFont.canDisplay('x')) {
			LineMetrics lm = this.awtFont.getLineMetrics("Hx", this.getFontRenderContext());
			this.ascent = (short) lm.getAscent();
			this.descent = (short) lm.getDescent();
			if (this.lineMetrics == null) {
				this.lineMetrics = new net.zamasoft.pdfg2d.font.LineMetrics(this.ascent, this.descent,
						(short) Math.max(0, lm.getLeading()));
			}
		} else {
			this.ascent = DEFAULT_ASCENT;
			this.descent = DEFAULT_DESCENT;
		}

		if (this.awtFont.canDisplay('x')) {
			GlyphVector gv = this.awtFont.createGlyphVector(this.getFontRenderContext(), X);
			this.xHeight = (short) gv.getVisualBounds().getHeight();
		} else {
			this.xHeight = DEFAULT_X_HEIGHT;
		}
		if (this.awtFont.canDisplay('H')) {
			GlyphVector gv = this.awtFont.createGlyphVector(this.getFontRenderContext(), H);
			this.capHeight = (short) gv.getVisualBounds().getHeight();
		} else {
			this.capHeight = DEFAULT_CAP_HEIGHT;
		}
		GlyphVector gv = this.awtFont.createGlyphVector(this.getFontRenderContext(), S);
		this.spaceAdvance = (short) gv.getGlyphMetrics(0).getAdvance();

		Rectangle2D bounds = this.awtFont.getMaxCharBounds(this.getFontRenderContext());
		this.bbox = new BBox((short) bounds.getX(), (short) -bounds.getMaxY(), (short) bounds.getMaxX(),
				(short) -bounds.getY());
	}

	public synchronized BBox getBBox() {
		this.loadMetrics();
		return this.bbox;
	}

	public String getFontName() {
		return this.fontName;
	}

	public synchronized short getXHeight() {
		this.loadMetrics();
		return this.xHeight;
	}

	public synchronized short getSpaceAdvance() {
		this.loadMetrics();
		return this.spaceAdvance;
	}

	@Override
	public synchronized short getCharAdvance(final int c) {
		if (!this.awtFont.canDisplay(c)) {
			return -1;
		}
		final GlyphVector gv = this.awtFont.createGlyphVector(this.getFontRenderContext(), Character.toChars(c));
		return (short) gv.getGlyphMetrics(0).getAdvance();
	}

	public synchronized short getCapHeight() {
		this.loadMetrics();
		return this.capHeight;
	}

	public synchronized short getAscent() {
		this.loadMetrics();
		return this.ascent;
	}

	@Override
	public synchronized net.zamasoft.pdfg2d.font.LineMetrics getLineMetrics() {
		this.loadMetrics();
		return super.getLineMetrics();
	}

	public synchronized short getDescent() {
		this.loadMetrics();
		return this.descent;
	}

	public short getStemH() {
		return 0;
	}

	public short getStemV() {
		return 0;
	}

	public boolean canDisplay(int c) {
		// The code point, not (char) c: a character outside the BMP took the coverage of the BMP character of its low
		// 16 bits, U+20041 that of 'A' (codex, 2026-11-26)
		return this.awtFont.canDisplay(c);
	}
}

class SystemFontRenderContext extends FontRenderContext implements Serializable {
	private static final long serialVersionUID = 0;

	public static final SystemFontRenderContext SHARED_INSTANCE = new SystemFontRenderContext(new AffineTransform(),
			true, true);

	private SystemFontRenderContext(AffineTransform tx, boolean isAntiAliased, boolean usesFractionalMetrics) {
		super(tx, isAntiAliased, usesFractionalMetrics);
	}
}
