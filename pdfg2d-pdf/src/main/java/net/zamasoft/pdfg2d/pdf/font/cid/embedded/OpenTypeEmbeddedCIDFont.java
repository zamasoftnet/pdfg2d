package net.zamasoft.pdfg2d.pdf.font.cid.embedded;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import net.zamasoft.pdfg2d.font.BBox;
import net.zamasoft.pdfg2d.font.Glyph;
import net.zamasoft.pdfg2d.font.GlyphBounds;
import net.zamasoft.pdfg2d.font.otf.OpenTypeFont;
import net.zamasoft.pdfg2d.font.table.UvsCmapFormat;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GraphicsException;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.util.FontUtils;
import net.zamasoft.pdfg2d.gc.text.Text;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.PDFFragmentOutput;
import net.zamasoft.pdfg2d.pdf.XRef;
import net.zamasoft.pdfg2d.pdf.font.PDFEmbeddedFont;
import net.zamasoft.pdfg2d.pdf.font.cid.CIDUtils;
import net.zamasoft.pdfg2d.pdf.font.util.PDFFontUtils;
import net.zamasoft.pdfg2d.pdf.gc.PDFGC;
import net.zamasoft.pdfg2d.util.IntList;

/**
 * A PDF CID font instance that is built from an OpenType font file and
 * embedded as a subset in the PDF output.  Each character code is mapped to
 * an internal glyph identifier (GID) that is independent of the original font
 * GID, so that the subset can be re-numbered compactly.
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
class OpenTypeEmbeddedCIDFont extends OpenTypeFont implements PDFEmbeddedFont {
	private static final long serialVersionUID = 0L;

	protected final ObjectRef fontRef;

	protected final String name;

	private final OpenTypeEmbeddedCIDFontSubset subset;

	/** Direction-specific CID-to-Unicode map; gaps belong to the other wrapper. */
	private IntList gidToCid = new IntList(-1);

	/** Original characters for glyphs representing two or more characters (ligatures), for ToUnicode (2026-10-06). */
	private Map<Integer, int[]> clusters = new HashMap<Integer, int[]>();

	/**
	 * Constructs a new embedded CID font instance.
	 *
	 * @param source  the font source that supplies the underlying OpenType data
	 * @param name    the internal PDF resource name for this font
	 * @param fontRef the indirect object reference for the font dictionary
	 */
	protected OpenTypeEmbeddedCIDFont(final OpenTypeEmbeddedCIDFontSource source, final String name,
			final ObjectRef fontRef, final OpenTypeEmbeddedCIDFontSubset subset) {
		super(source);
		this.fontRef = fontRef;
		this.name = name;
		this.subset = subset;
		this.subset.initialize(this.getHAdvance(0), this.getVAdvance(0), super.getVerticalOrigin(0), this.isVertical());
	}

	public String getName() {
		return this.name;
	}

	public int toGID(int c) {
		OpenTypeEmbeddedCIDFontSource source = (OpenTypeEmbeddedCIDFontSource) this.getFontSource();
		int fgid = source.getCmapFormat().mapCharCode(c);
		return this.addGID(c, fgid);
	}

	@Override
	public int toGID(int c, FontFeatureSet features) {
		OpenTypeEmbeddedCIDFontSource source = (OpenTypeEmbeddedCIDFontSource) this.getFontSource();
		int fgid = source.getCmapFormat().mapCharCode(c);
		// Apply feature substitutions (jp78, etc.) after cmap and before subset registration. addGID handles
		// vertical writing substitution, subset GID assignment, and width registration, so passing the substituted font GID
		// naturally registers the substituted glyph's advance as well.
		fgid = this.substituteFeatures(fgid, features);
		return this.addGID(c, fgid);
	}

	/**
	 * Registers a semantic CID alias for a display glyph. The physical outline
	 * is selected from {@code displayCodePoint}, while this Type0 wrapper's
	 * ToUnicode map records {@code logicalCodePoint}.
	 */
	@Override
	public int toGID(final int displayCodePoint, final int logicalCodePoint,
			FontFeatureSet features) {
		final var source = (OpenTypeEmbeddedCIDFontSource) this.getFontSource();
		int fgid = source.getCmapFormat().mapCharCode(displayCodePoint);
		fgid = this.substituteFeatures(fgid, features);
		return this.addGID(displayCodePoint, logicalCodePoint, fgid);
	}

	int addGID(final int c, int fgid) {
		return this.addGID(c, c, fgid);
	}

	private int addGID(final int displayCodePoint, final int logicalCodePoint, final int fgid) {
		return this.addGID(displayCodePoint, logicalCodePoint, fgid, null);
	}

	// Two GSUB rules can give different words the same outline and first letter (2026-12-27).
	private int addLigature(final int previous, final int c, final int fgid, final String suffix) {
		final int[] prefix = this.clusters.get(previous);
		final String chars = (prefix == null ? Character.toString(this.gidToCid.get(previous))
				: new String(prefix, 0, prefix.length)) + suffix;
		return this.addGID(c, c, fgid, chars);
	}

	private int addGID(final int displayCodePoint, final int logicalCodePoint, int fgid, final String chars) {
		if (fgid == 0) {
			return 0;
		}
		final int directVertical = this.substituteVertical(fgid);
		fgid = this.substituteVertical(displayCodePoint, fgid);
		final boolean verticalFallback = (displayCodePoint == 0x2014 || displayCodePoint == 0x2500)
				&& directVertical != fgid;
		final int semanticVariant = chars != null ? this.subset.sequenceVariant(chars)
				: logicalCodePoint != displayCodePoint || verticalFallback ? logicalCodePoint : 0;
		final int shapeFlags = this.verticalShapeFlags(displayCodePoint, fgid);
		int gid = this.subset.register(fgid, shapeFlags, semanticVariant, this.getHAdvance(fgid),
				this.getVAdvance(fgid), super.getVerticalOrigin(fgid), this.isVertical());
		final int registered = this.gidToCid.get(gid);
		if (chars == null && registered >= 0 && registered != logicalCodePoint) {
			// One glyph of the font for two characters (the hyphen and the hyphen-minus of Palatino, the Latin and the
			// Cyrillic schwa of Times New Roman): the second character gets its own CID with the same outline, so
			// that each is copied and found as it was written (2026-12-24: both were mapped to the character used
			// first, and a variation selector or a ligature after the second looked up the first).
			gid = this.subset.register(fgid, shapeFlags, logicalCodePoint, this.getHAdvance(fgid),
					this.getVAdvance(fgid), super.getVerticalOrigin(fgid), this.isVertical());
		}
		if (this.gidToCid.get(gid) < 0) {
			this.gidToCid.set(gid, logicalCodePoint);
			if (chars != null) {
				this.clusters.put(gid, chars.chars().toArray());
			}
		}
		return gid;
	}

	public int getLigature(int gid, int cid) {
		return this.getLigatureImpl(gid, cid, null);
	}

	@Override
	public int getLigature(int gid, int cid, FontFeatureSet features) {
		return this.getLigatureImpl(gid, cid, features);
	}

	/** A ligature of three or more characters, keyed by its complete input (2026-12-27). */
	@Override
	public long getLongLigature(final int gid, final char[] ch, final int off, final int len,
			final FontFeatureSet features) {
		if (gid <= 0) {
			return -1;
		}
		final long found = this.gsubLongLigature(this.subset.sourceGid(gid), ch, off, len, features);
		if (found == -1) {
			return -1;
		}
		final int ligGid = this.addLigature(gid, this.gidToCid.get(gid), (int) (found >>> 32),
				new String(ch, off, (int) found - 1));
		return ligGid <= 0 ? -1 : ((long) ligGid << 32) | (found & 0xFFFFFFFFL);
	}

	private int getLigatureImpl(int gid, int cid,
			FontFeatureSet features) {
		if (gid == -1) {
			return -1;
		}
		UvsCmapFormat ucf = this.source.getUvsCmapFormat();
		if (ucf != null && ucf.isVarSelector(cid)) {
			int c = this.gidToCid.get(gid);
			int fgid = ucf.mapCharCode(c, cid);
			if (fgid == 0) {
				// The glyph the character has anyway: the font lists the sequence as a default one, or not at all
				// (2027-01-01, names in business forms: an empty em followed the first character of Katsushika)
				fgid = this.subset.sourceGid(gid);
			}
			return fgid <= 0 ? -1 : this.addLigature(gid, c, fgid, Character.toString(cid));
		}

		// Translate the subset glyph and the incoming character into font glyph
		// ids. The feature-aware path applies single substitutions before the
		// required vertical substitution, then registers the selected ligature
		// back into the subset.
		int firstFgid = this.subset.sourceGid(gid);
		if (firstFgid < 0) {
			return -1;
		}
		int secondFgid = this.source.getCmapFormat().mapCharCode(cid);
		if (secondFgid == 0) {
			return -1;
		}
		if (features != null) {
			secondFgid = this.substituteFeatures(secondFgid, features);
		}
		secondFgid = this.substituteVertical(cid, secondFgid);
		int ligFgid = features == null ? this.gsubLigature(firstFgid, secondFgid)
				: this.gsubLigature(firstFgid, secondFgid, features);
		if (ligFgid <= 0) {
			return -1;
		}
		return this.addLigature(gid, cid, ligFgid, Character.toString(cid));
	}

	@Override
	public boolean isColorGlyph(int gid) {
		int fgid = this.subset.sourceGid(gid);
		return fgid >= 0 && this.hasColorLayers(fgid);
	}

	@Override
	public void drawColorGlyph(GC gc, int gid, AffineTransform at) {
		int fgid = this.subset.sourceGid(gid);
		if (fgid >= 0) {
			this.drawColorLayers(gc, fgid, at);
		}
	}

	@Override
	public short getAdvanceAdjustment(int gid, FontFeatureSet features) {
		// Translate the subset glyph id back to a font glyph id for GPOS.
		int fgid = this.subset.sourceGid(gid);
		return fgid >= 0 ? super.getAdvanceAdjustment(fgid, features) : 0;
	}

	@Override
	public short getPlacementAdjustment(int gid, FontFeatureSet features) {
		// Translate the subset glyph id back to a font glyph id for GPOS.
		int fgid = this.subset.sourceGid(gid);
		return fgid >= 0 ? super.getPlacementAdjustment(fgid, features) : 0;
	}

	@Override
	public short getKerning(int sgid, int gid) {
		// Translate the subset glyph ids back to font glyph ids for GPOS.
		int f1 = this.subset.sourceGid(sgid);
		int f2 = this.subset.sourceGid(gid);
		if (f1 >= 0 && f2 >= 0) {
			short kern = this.gposKerning(f1, f2);
			if (kern != 0) {
				return kern;
			}
		}
		// Prohibit the old fallback that queried super (the GPOS pair table keyed by font GIDs)
		// using subset GIDs unchanged. Subset numbering (small numbers in usage order)
		// could coincidentally match real font GID pairs, applying spacing adjustments
		// not defined by the font to unrelated character pairs (2026-08-27, confirmed in actual PDF output
		// for Minion Pro's "56", "78", etc.).
		return this.verticalDashKerning(sgid, gid);
	}

	protected int toChar(int gid) {
		return this.gidToCid.get(gid);
	}

	@Override
	public GlyphBounds getGlyphBounds(final int gid) {
		// The inherited cache calls this wrapper's shape method with a subset CID,
		// preserving the rotation recorded when that CID was registered.
		return super.getGlyphBounds(gid);
	}

	public Shape getShapeByGID(int gid) {
		int fgid = this.subset.sourceGid(gid);
		if (fgid == -1) {
			return null;
		}
		Glyph glyph = this.source.getOpenTypeFont().getGlyph(fgid);
		if (glyph == null) {
			return null;
		}
		Shape shape = glyph.path();
		if (shape == null) {
			return null;
		}
		shape = this.adjustShape(shape, this.subset.shapeFlags(gid), this.subset.height(gid));
		return shape;
	}

	public short getAdvance(int gid) {
		if (this.isVertical()) {
			return this.subset.height(gid);
		}
		return this.subset.width(gid);
	}

	public short getWidth(int gid) {
		return this.subset.width(gid);
	}

	@Override
	public short getVerticalOrigin(final int gid) {
		return this.subset.origin(gid);
	}

	public void drawTo(GC gc, Text text) throws IOException, GraphicsException {
		if (this.clusters != null) {
			CIDUtils.recordClusters(text, this.clusters);
		}
		if (gc instanceof PDFGC) {
			final var direction = ((OpenTypeEmbeddedCIDFontSource) this.getFontSource()).getDirection();
			PDFFontUtils.drawCIDTo(((PDFGC) gc).getPDFGraphicsOutput(), text,
					direction == FontStyle.Direction.TB);
		} else {
			FontUtils.drawText(gc, this, text);
		}
	}

	public void writeTo(PDFFragmentOutput out, XRef xref) throws IOException {
		OpenTypeEmbeddedCIDFontSource source = (OpenTypeEmbeddedCIDFontSource) this.getFontSource();
		this.subset.prepare(xref, this.getPSName());
		final boolean vertical = source.getDirection() == FontStyle.Direction.TB;
		CIDUtils.writeEmbeddedFontType0(out, xref, this.fontRef, this.subset.descendantRef(),
				this.subset.subsetName(), vertical, this.gidToCid.toArray(), this.clusters);
		if (!this.subset.isWritten()) {
			CIDUtils.writeEmbeddedFontProgram(out, xref, source, this, this.subset.descendantRef(),
					this.subset.subsetName(), this.subset.widths(), this.subset.heights(), this.subset.origins(),
					this.subset.signature());
			this.subset.markWritten();
		}
		this.gidToCid = null;
		this.clusters = null;
	}

	public BBox getBBox() {
		OpenTypeEmbeddedCIDFontSource source = (OpenTypeEmbeddedCIDFontSource) this.getFontSource();
		return source.getBBox();
	}

	public int getGlyphCount() {
		return this.subset.glyphCount();
	}

	public String getOrdering() {
		return CIDUtils.ORDERING;
	}

	public String getRegistry() {
		return CIDUtils.REGISTRY;
	}

	public Shape getShape(int gid) {
		return this.getShapeByGID(gid);
	}

	public byte[] getCharString(int gid) {
		return null;
//		Glyph glyph = this.source.getOpenTypeFont().getGlyph(this.toSourceGID(gid));
//		if (glyph == null) {
//			return null;
//		}
//		return glyph.getCharString();
	}

	public int getSupplement() {
		return CIDUtils.SUPPLEMENT;
	}

	public String getPSName() {
		OpenTypeEmbeddedCIDFontSource metaFont = (OpenTypeEmbeddedCIDFontSource) this.getFontSource();
		return metaFont.getPostScriptName();
	}
}
