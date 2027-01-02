package net.zamasoft.pdfg2d.gc.font;

import java.awt.Font;

import net.zamasoft.zstream.resolver.Source;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;

/**
 * Represents a font face configuration.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class FontFace {
	public Source src = null;
	public int index = 0;
	public Font local = null;
	public FontFamilyList fontFamily = null;
	public Weight fontWeight = Weight.W_400;
	/**
	 * The upper end of a range in the {@code font-weight} descriptor (CSS Fonts 4 {@code font-weight: 100 900},
	 * 2026-12-01), {@link #fontWeight} being the lower end; {@code null} for a single weight. A variable font with a
	 * wght axis gets a static instance at each step of the range; another font is the face of {@link #fontWeight}.
	 */
	public Weight fontWeightMax = null;
	public Style fontStyle = Style.NORMAL;
	/**
	 * Width class of the {@code font-stretch} descriptor (OS/2 usWidthClass 1..9,
	 * 5=normal, 2026-08-29). In the @font-face path, this declared value determines
	 * the font's width class instead of the file's OS/2 value (as with weight/style).
	 */
	public int widthClass = net.zamasoft.pdfg2d.font.FontSource.NORMAL_WIDTH_CLASS;
	/** The metrics of a line ({@code line-metrics} of the font settings); null for the font's own. */
	public net.zamasoft.pdfg2d.font.LineMetrics lineMetrics = null;
	public UnicodeRangeList unicodeRange = null;
	public Panose panose = null;
	public String cmap = null, vcmap = null;

	/**
	 * Axis coordinates for variable fonts (font-variation-settings descriptor,
	 * 2026-08-20). Null means defaults. If specified, used as the coordinates
	 * for static instantiation ({@code VariableFontInstancer}).
	 */
	public java.util.Map<String, Double> variationSettings = null;

	/**
	 * Finds the source of a face when the face is first needed, or {@code null} for a face whose {@link #src} or
	 * {@link #local} is already set (2026-10-08). A document declares faces it never uses (a site's style sheet that
	 * imports a CJK web font in 61 unicode-range files, about 20MB, for a page in English); reading them all when the
	 * style sheet was parsed doubled the time of such a page. A manager that supports it keeps the face pending until a
	 * font style names its family.
	 */
	public Loader loader = null;

	/**
	 * Whether {@link #loader} may resolve the face to an installed font ({@code local()}), whose italic and weight
	 * come from the font itself when the descriptors are normal and 400 (2026-12-07). A manager that selects the faces
	 * of a family before reading them must then assume that an upright face may be italic and a 400 face of any weight.
	 * A caller whose sources are all URLs says {@code false}: an italic style then reads only the faces that can win
	 * for it, not every upright face of the family to rule it out (the MongoDB documentation page, whose CJK families
	 * are 9 upright weights each, 72MB in all, timed out).
	 */
	public boolean mayBeLocal = true;

	/** Finds the source of a pending face (see {@link FontFace#loader}). */
	@FunctionalInterface
	public interface Loader {
		/**
		 * Tries the sources of the face in order. For each one that can be opened, sets {@link FontFace#src} or
		 * {@link FontFace#local} and calls {@code reader}; stops at the first that it reads.
		 *
		 * @param face   the face
		 * @param reader reads the face with its source set
		 * @return {@code false} when no source could be read
		 */
		public boolean load(FontFace face, Reader reader);
	}

	/** Reads a face whose source is set (see {@link Loader}). */
	@FunctionalInterface
	public interface Reader {
		/**
		 * Reads the face.
		 *
		 * @param face the face, its {@link FontFace#src} or {@link FontFace#local} set
		 * @throws java.io.IOException if the font cannot be read
		 */
		public void read(FontFace face) throws java.io.IOException;
	}

	@Override
	public String toString() {
		return "src=" + this.src + "/local=" + this.local + "/index=" + this.index + "/fontFamily=" + this.fontFamily
				+ "/fontWeight=" + this.fontWeight + "/fontWeightMax=" + this.fontWeightMax + "/fontStyle=" + this.fontStyle + "/widthClass=" + this.widthClass
				+ "/unicodeRange="
				+ this.unicodeRange + "/panose=" + this.panose + "/cmap=" + this.cmap + "/vcmap=" + this.vcmap;
	}
}

