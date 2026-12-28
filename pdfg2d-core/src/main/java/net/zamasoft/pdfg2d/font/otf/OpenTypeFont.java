package net.zamasoft.pdfg2d.font.otf;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;

import net.zamasoft.pdfg2d.font.ColorGlyphFont;
import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.GlyphBounds;
import net.zamasoft.pdfg2d.font.ShapedFont;
import net.zamasoft.pdfg2d.font.table.ColrTable;
import net.zamasoft.pdfg2d.font.table.CpalTable;
import net.zamasoft.pdfg2d.font.table.GlyfTable;
import net.zamasoft.pdfg2d.font.table.GposTable;
import net.zamasoft.pdfg2d.font.table.GsubTable;
import net.zamasoft.pdfg2d.font.table.PairPos;
import net.zamasoft.pdfg2d.font.table.SinglePos;
import net.zamasoft.pdfg2d.font.table.SingleSubst;
import net.zamasoft.pdfg2d.font.table.Table;
import net.zamasoft.pdfg2d.font.table.VorgTable;
import net.zamasoft.pdfg2d.font.table.XmtxTable;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GraphicsException;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.util.FontUtils;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.text.Text;
import net.zamasoft.pdfg2d.util.ShortList;

/**
 * Abstract base class for an OpenType (TrueType/CFF) font.
 * <p>
 * Handles horizontal and optional vertical writing via GSUB {@code vert}
 * substitution, glyph advance computation, kerning for CJK punctuation, and
 * delegating text drawing to {@link FontUtils}.
 * </p>
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public abstract class OpenTypeFont implements ShapedFont, ColorGlyphFont {
	private static final long serialVersionUID = 2L;

	protected static final int DEFAULT_VERTICAL_ORIGIN = net.zamasoft.pdfg2d.font.FontSource.DEFAULT_VERTICAL_ORIGIN;

	protected final OpenTypeFontSource source;

	/** Required vertical substitutions (vrt2/vert), empty in horizontal mode. */
	protected final List<SingleSubst> vSubsts;

	protected final XmtxTable vmtx, hmtx;

	private final ShortList verticalOrigins = new ShortList(Short.MIN_VALUE);

	/** Keys use this instance's glyph namespace, including subset CIDs. */
	private final HashMap<Integer, GlyphBounds> glyphBounds = new HashMap<>();

	/**
	 * GSUB {@code liga} pairs: key {@code (firstGid << 32) | secondGid} to
	 * ligature glyph. Replaced the boxed Map with a primitive index (2026-08-01, 95-point plan
	 * increment 3): this shaping hot path looks up every glyph pair.
	 */
	private final net.zamasoft.pdfg2d.util.LongIntLookup ligaLigatures;

	/** GSUB {@code clig} pairs (contextual ligatures, default on). */
	private final net.zamasoft.pdfg2d.util.LongIntLookup cligLigatures;

	/** GSUB {@code dlig} pairs (discretionary ligatures, default off). */
	private final net.zamasoft.pdfg2d.util.LongIntLookup dligLigatures;

	/** GSUB {@code hlig} pairs (historical ligatures, default off). */
	private final net.zamasoft.pdfg2d.util.LongIntLookup hligLigatures;

	/**
	 * GSUB {@code rlig} pairs (required ligatures, always on; CSS cannot turn them off, 2026-11-29). Material Icons
	 * keeps all of its icon names there, and they were not read.
	 */
	private final net.zamasoft.pdfg2d.util.LongIntLookup rligLigatures;

	/**
	 * GSUB ligatures of three or more components, per feature ({@code liga}, {@code clig}, {@code dlig},
	 * {@code hlig}; null when the font has none): first glyph to its ligatures in GSUB order (2026-11-29). An icon
	 * font (Material Icons) makes {@code navigate_before} one glyph of 15 components with no shorter ligature on the
	 * way, and {@code ffi} in many text fonts has no {@code ff + i} pair: only pairs were read, and the name of the
	 * icon was printed.
	 */
	private final java.util.Map<Integer, LongLigature[]>[] longLigatures;

	/** The first glyphs of {@link #longLigatures}, so that a glyph that starts none costs one bit test. */
	private final java.util.BitSet longLigatureFirsts;

	private static final int[] LIGATURE_TAGS = { OpenTypeFont.TAG_RLIG, OpenTypeFont.TAG_LIGA, OpenTypeFont.TAG_CLIG,
			OpenTypeFont.TAG_DLIG, OpenTypeFont.TAG_HLIG };

	/** A ligature of three or more components: the font glyphs after the first one, and the ligature glyph. */
	private record LongLigature(int[] rest, int glyph) {
	}

	/** The most characters a ligature takes (the glyph handler counts them in a byte). */
	private static final int MAX_LIGATURE_LENGTH = 127;

	/**
	 * Cache of composed GSUB single-substitution plans per feature set
	 * ({@code jp78}, {@code pwid}, ...). This font instance is shared per
	 * source across all styles ({@code DefaultFontStore}), so the cache is
	 * keyed by the immutable {@link net.zamasoft.pdfg2d.gc.font.FontFeatureSet}
	 * — never mutable "current feature" state. Lazily initialised; transient
	 * because plans are cheap to rebuild after deserialisation.
	 */
	private transient volatile java.util.concurrent.ConcurrentHashMap<net.zamasoft.pdfg2d.gc.font.FontFeatureSet, java.util.List<SingleSubst>> featurePlans;

	/**
	 * Cache of composed GPOS single-adjustment plans per feature set
	 * ({@code palt}, {@code vpal}, ...) — same sharing rules as
	 * {@link #featurePlans}.
	 */
	private transient volatile java.util.concurrent.ConcurrentHashMap<net.zamasoft.pdfg2d.gc.font.FontFeatureSet, java.util.List<SinglePos>> positionPlans;

	/** GPOS {@code kern} pair-adjustment subtables, or {@code null}. */
	private final List<PairPos> kernPairs;

	/** COLR color-layer table, or {@code null} for a monochrome font. */
	private final ColrTable colr;

	/** CPAL palette table, or {@code null}. */
	private final CpalTable cpal;

	/**
	 * Creates a new OpenTypeFont.
	 * 
	 * @param source the font source
	 */
	protected OpenTypeFont(final OpenTypeFontSource source) {
		this.source = source;
		final var ttfFont = source.getOpenTypeFont();
		this.hmtx = (XmtxTable) ttfFont.getTable(Table.HMTX);

		// GSUB ligatures and GPOS pair kerning are read once here so that shaping
		// can apply them per pair.
		final var gsub = (GsubTable) ttfFont.getTable(Table.GSUB);
		this.ligaLigatures = buildLigatures(gsub, TAG_LIGA);
		this.cligLigatures = buildLigatures(gsub, TAG_CLIG);
		this.dligLigatures = buildLigatures(gsub, TAG_DLIG);
		this.hligLigatures = buildLigatures(gsub, TAG_HLIG);
		this.rligLigatures = buildLigatures(gsub, TAG_RLIG);
		this.longLigatures = buildLongLigatures(gsub);
		this.longLigatureFirsts = firstsOf(this.longLigatures);
		final var gpos = (GposTable) ttfFont.getTable(Table.GPOS);
		var kern = (gpos != null) ? gpos.collectKernPairPos() : List.<PairPos>of();
		if (kern.isEmpty()) {
			// Older TrueType fonts without a GPOS kern feature store pairs only
			// in the legacy kern table (for example, Calibri has 26,706 pairs only in kern).
			// Discarding it leaves only those fonts without kerning, so import
			// horizontal pairs in the same form as GPOS (2026-08-27).
			final var kernTable = (net.zamasoft.pdfg2d.font.table.KernTable) ttfFont.getTable(Table.KERN);
			if (kernTable != null) {
				kern = kernTable.collectHorizontalPairPos();
			}
		}
		this.kernPairs = kern.isEmpty() ? null : kern;

		// Color glyphs (COLR/CPAL) — present only in color fonts.
		this.colr = (ColrTable) ttfFont.getTable(Table.COLR);
		this.cpal = (this.colr != null) ? (CpalTable) ttfFont.getTable(Table.CPAL) : null;

		if (this.source.getDirection() == Direction.TB) {
			// Vertical writing mode. vrt2 (all-vertical alternates) supersedes
			// vert when the font has it; either way apply every matching
			// lookup's subtables, in lookup-list order — the former
			// first-lookup/first-subtable shortcut dropped substitutions in
			// fonts that split vert across subtables (unified 2026-07-31 with
			// the generic feature-plan collection; script/language filtering
			// matches liga/kern: none).
			if (gsub != null) {
				var subs = gsub.collectSingleSubstitutions(TAG_VRT2);
				if (subs.isEmpty()) {
					subs = gsub.collectSingleSubstitutions(TAG_VERT);
				}
				if (!subs.isEmpty()) {
					this.vSubsts = subs;
					this.vmtx = (XmtxTable) ttfFont.getTable(Table.VMTX);
					return;
				}
			}
		}
		this.vSubsts = List.of();
		this.vmtx = null;
	}

	/** Packed ligature and vertical-substitution feature tags. */
	static final int TAG_LIGA = 0x6c696761, TAG_CLIG = 0x636c6967,
			TAG_DLIG = 0x646c6967, TAG_HLIG = 0x686c6967, TAG_RLIG = 0x726c6967;

	/** Vertical-substitution feature tags (also read by {@link OpenTypeFontSource#hasVerticalLayout()}). */
	static final int TAG_VRT2 = 0x76727432, TAG_VERT = 0x76657274;

	/**
	 * Applies the required vertical substitution ({@code vrt2}/{@code vert})
	 * to a font glyph id; identity in horizontal mode.
	 *
	 * @param gid the font glyph id after cmap (and optional feature GSUB)
	 * @return the (possibly substituted) font glyph id
	 */
	protected final int substituteVertical(int gid) {
		for (int i = 0; i < this.vSubsts.size(); ++i) {
			gid = this.vSubsts.get(i).substitute(gid);
		}
		return gid;
	}

	/**
	 * Applies required vertical glyphs and substitutes corresponding vertical line glyphs
	 * in fonts that lack vertical glyphs for horizontal lines.
	 *
	 * <p>EM DASH (U+2014) uses the vertical glyph of HORIZONTAL BAR (U+2015), and BOX DRAWINGS
	 * LIGHT HORIZONTAL (U+2500) uses the horizontal writing glyph (a vertical line) of LIGHT VERTICAL (U+2502).
	 * If U+2502 is also missing, {@link #verticalShapeFlags(int, int)} rotates the original
	 * horizontal line. ToUnicode retains the character before substitution.</p>
	 */
	protected final int substituteVertical(final int codePoint, final int gid) {
		if (OpenTypeFontSource.isSidewaysHalfWidth(codePoint)) {
			// Half-width characters reach vertical writing fonts only when upright (OpenTypeFontSource.canDisplayUpright).
			// Do not apply vrt2: it replaces these with glyphs rotated 90 degrees (2026-10-06: upright digits
			// in Shippori Mincho were turned sideways).
			return gid;
		}
		final int vertical = this.substituteVertical(gid);
		if (!this.isVertical() || vertical != gid) {
			return vertical;
		}
		final int fallbackCodePoint = switch (codePoint) {
			case 0x2014 -> 0x2015;
			case 0x2500 -> 0x2502;
			default -> 0;
		};
		if (fallbackCodePoint == 0) {
			return vertical;
		}
		final var source = (OpenTypeFontSource) this.getFontSource();
		final int fallbackGid = source.getCmapFormat().mapCharCode(fallbackCodePoint);
		if (fallbackGid == 0) {
			return vertical;
		}
		if (codePoint == 0x2500) {
			// The horizontal writing glyph of U+2502 is a vertical line, so it works unchanged as a vertical rule.
			// Do not use its vertical glyph (vert), which the font rotates into a horizontal bar.
			return fallbackGid;
		}
		final int verticalFallbackGid = this.substituteVertical(fallbackGid);
		return verticalFallbackGid != fallbackGid ? verticalFallbackGid : vertical;
	}

	/**
	 * Returns whether this font is configured for vertical writing.
	 *
	 * @return {@code true} if vertical tables are present
	 */
	protected final boolean isVertical() {
		return this.vmtx != null;
	}

	/**
	 * Adjusts the glyph shape for vertical writing mode, including rotating
	 * certain fullwidth punctuation characters by 90 degrees.
	 *
	 * @param shape the original glyph outline
	 * @param gid   the glyph ID
	 * @return the (possibly modified) glyph outline
	 */
	protected final Shape adjustShape(final Shape shape, final int gid) {
		return this.adjustShape(shape, gid, this.verticalShapeFlags(this.toChar(gid), gid));
	}

	/** Bit flag for glyphs whose outline is manually rotated in vertical text. */
	protected static final int VERTICAL_SHAPE_ROTATE = 2;

	/**
	 * Returns outline transformation flags for vertical writing from the original character and selected glyph.
	 * Storing this value on the embedded subset CID makes the physical font shared by vertical and horizontal
	 * writing independent of the output order of Type0 wrappers.
	 *
	 * @param codePoint original character
	 * @param gid       glyph ID after vertical glyph substitution
	 * @return outline transformation flags
	 */
	protected final int verticalShapeFlags(final int codePoint, final int gid) {
		if (!this.isVertical()) {
			return 0;
		}
		int flags = 0;
		final boolean rotateBoxDrawing = codePoint == 0x2500 && gid != 0
				&& ((OpenTypeFontSource) this.getFontSource()).getCmapFormat().mapCharCode(codePoint) == gid;
		if (codePoint == 0xFF0D || codePoint == 0xFF1C || codePoint == 0xFF1E || codePoint == 0x2212
				|| codePoint == 0x226A || codePoint == 0x226B || rotateBoxDrawing) {
			flags |= VERTICAL_SHAPE_ROTATE;
		}
		return flags;
	}

	/** Applies an explicitly recorded vertical outline transformation. */
	protected final Shape adjustShape(final Shape shape, final int sourceGid, final int flags) {
		return this.adjustShape(shape, flags, this.getVAdvance(sourceGid));
	}

	/** Applies recorded flags with the vertical metric held by a shared subset. */
	protected final Shape adjustShape(Shape shape, final int flags, final short verticalAdvance) {
		if (flags == 0) {
			return shape;
		}
		if ((flags & VERTICAL_SHAPE_ROTATE) != 0) {
			final var path = new GeneralPath(shape);
			final var bound = shape.getBounds2D();
			path.transform(AffineTransform.getRotateInstance(Math.PI / 2.0, bound.getCenterX(), bound.getCenterY()));
			shape = path;
		}
		return shape;
	}

	/**
	 * Returns the horizontal advance width of the glyph, normalised to
	 * {@link FontSource#DEFAULT_UNITS_PER_EM}.
	 *
	 * @param gid the glyph ID
	 * @return the horizontal advance width
	 */
	protected final short getHAdvance(final int gid) {
		final var source = (OpenTypeFontSource) this.getFontSource();
		return (short) (this.hmtx.getAdvanceWidth(gid) * FontSource.DEFAULT_UNITS_PER_EM / source.getUnitsPerEm());
	}

	/**
	 * Returns the vertical advance width of the glyph, normalised to
	 * {@link FontSource#DEFAULT_UNITS_PER_EM}. Falls back to
	 * {@code DEFAULT_UNITS_PER_EM} when no vmtx table is present.
	 *
	 * @param gid the glyph ID
	 * @return the vertical advance width
	 */
	protected final short getVAdvance(final int gid) {
		if (this.vmtx == null) {
			return FontSource.DEFAULT_UNITS_PER_EM;
		}
		final var source = (OpenTypeFontSource) this.getFontSource();
		return (short) (this.vmtx.getAdvanceWidth(gid) * FontSource.DEFAULT_UNITS_PER_EM / source.getUnitsPerEm());
	}

	@Override
	public short getVerticalOrigin(final int gid) {
		if (!this.isVertical()) {
			return FontSource.DEFAULT_VERTICAL_ORIGIN;
		}
		synchronized (this.verticalOrigins) {
			final short cached = this.verticalOrigins.get(gid);
			if (cached != Short.MIN_VALUE) {
				return cached;
			}
			final short origin = this.computeVerticalOrigin(gid);
			this.verticalOrigins.set(gid, origin);
			return origin;
		}
	}

	private short computeVerticalOrigin(final int gid) {
		final var font = this.source.getOpenTypeFont();
		final var glyph = font.getGlyph(gid);
		if (glyph == null || glyph.isBlank()) {
			return FontSource.DEFAULT_VERTICAL_ORIGIN;
		}
		final var upm = this.source.getUnitsPerEm();
		final var glyf = (GlyfTable) font.getTable(Table.GLYF);
		final double origin;
		if (glyf != null) {
			// TrueType bounds and side bearings are both in source font units.
			origin = glyf.getDescription(gid).getYMaximum() + this.vmtx.getLeftSideBearing(gid);
		} else {
			final var vorg = (VorgTable) font.getTable(Table.VORG);
			origin = vorg != null ? vorg.getVertOrigunY(gid)
					: -glyph.path().getBounds2D().getMinY() * upm / FontSource.DEFAULT_UNITS_PER_EM
							+ this.vmtx.getLeftSideBearing(gid);
		}
		return (short) (origin * FontSource.DEFAULT_UNITS_PER_EM / upm);
	}

	@Override
	public FontSource getFontSource() {
		return this.source;
	}

	@Override
	public int toGID(final int c) {
		final var source = (OpenTypeFontSource) this.getFontSource();
		int gid = source.getCmapFormat().mapCharCode(c);
		return this.substituteVertical(c, gid);
	}

	@Override
	public int toGID(final int c, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		final var source = (OpenTypeFontSource) this.getFontSource();
		int gid = source.getCmapFormat().mapCharCode(c);
		// cmap -> GSUB single substitutions for enabled features -> required vertical writing substitution (vert).
		// CSS cannot disable vert, which the engine requires (an intentional specification
		// deviation for a printing engine: consult-codex-2026-07-31-font-features.txt §3.7).
		gid = this.substituteFeatures(gid, features);
		return this.substituteVertical(c, gid);
	}

	/**
	 * Applies the enabled features' GSUB single substitutions to a font glyph
	 * id (identity when the set is empty or the font has no matching lookups).
	 *
	 * @param gid      the font glyph id after cmap
	 * @param features the feature settings
	 * @return the (possibly substituted) font glyph id
	 */
	protected final int substituteFeatures(int gid, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		if (gid == 0 || features.isEmpty()) {
			return gid;
		}
		var plans = this.featurePlans;
		if (plans == null) {
			synchronized (this) {
				plans = this.featurePlans;
				if (plans == null) {
					this.featurePlans = plans = new java.util.concurrent.ConcurrentHashMap<>();
				}
			}
		}
		final var plan = plans.computeIfAbsent(features, this::buildFeaturePlan);
		for (int i = 0; i < plan.size(); ++i) {
			gid = plan.get(i).substitute(gid);
		}
		return gid;
	}

	@Override
	public short getAdvanceAdjustment(final int gid, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		if (gid == 0 || features.isEmpty()) {
			return 0;
		}
		final var plan = this.positionPlan(features);
		if (plan.isEmpty()) {
			return 0;
		}
		// Sum only the components along the writing axis. vpal in horizontal writing (x component nearly 0)
		// and palt in vertical writing (y component nearly 0) naturally have no effect, so no tag-to-direction
		// mapping table is needed (consult-codex-2026-07-31-font-features.txt §3.7).
		final boolean vertical = this.isVertical();
		int adjustment = 0;
		for (int i = 0; i < plan.size(); ++i) {
			final var pos = plan.get(i).getPosition(gid);
			if (pos != null) {
				adjustment += vertical ? pos.yAdvance() : pos.xAdvance();
			}
		}
		return this.normalizeUnits(adjustment);
	}

	@Override
	public short getPlacementAdjustment(final int gid, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		// Visual shift of glyph bounds (ink), without advancing the pen. Vertical writing yPlacement is not passed
		// through (0): the mapping between GPOS y-up and drawing coordinates is unverified with real fonts.
		// Only horizontal writing xPlacement is supported (increment ⑤, consult-codex-2026-07-31-font-features
		// .txt §3.6; recorded as a known limitation).
		if (gid == 0 || features.isEmpty() || this.isVertical()) {
			return 0;
		}
		final var plan = this.positionPlan(features);
		int adjustment = 0;
		for (int i = 0; i < plan.size(); ++i) {
			final var pos = plan.get(i).getPosition(gid);
			if (pos != null) {
				adjustment += pos.xPlacement();
			}
		}
		return this.normalizeUnits(adjustment);
	}

	/** Normalizes to the same scale as the hmtx width (getHAdvance), e.g. for 2048 UPM TTFs. */
	private short normalizeUnits(final int value) {
		return (short) (value * FontSource.DEFAULT_UNITS_PER_EM
				/ ((OpenTypeFontSource) this.getFontSource()).getUnitsPerEm());
	}

	/** GPOS single-adjustment plan for enabled features (cached, built lazily). */
	private java.util.List<SinglePos> positionPlan(final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		var plans = this.positionPlans;
		if (plans == null) {
			synchronized (this) {
				plans = this.positionPlans;
				if (plans == null) {
					this.positionPlans = plans = new java.util.concurrent.ConcurrentHashMap<>();
				}
			}
		}
		return plans.computeIfAbsent(features, this::buildPositionPlan);
	}

	/**
	 * Composes the GPOS single-adjustment subtables of the enabled features.
	 * Like {@link #buildFeaturePlan}, lookup boundaries are flattened (each
	 * covering subtable contributes) — the fonts in practice carry one lookup
	 * per metrics feature.
	 */
	private java.util.List<SinglePos> buildPositionPlan(final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		final var gpos = (GposTable) this.source.getOpenTypeFont().getTable(Table.GPOS);
		if (gpos == null) {
			return java.util.List.of();
		}
		final var plan = new java.util.ArrayList<SinglePos>();
		for (int i = 0; i < features.size(); ++i) {
			if (features.valueAt(i) > 0) {
				plan.addAll(gpos.collectSinglePositions(features.tagAt(i)));
			}
		}
		return java.util.List.copyOf(plan);
	}

	/** Composes the GSUB single-substitution subtables of the enabled features. */
	private java.util.List<SingleSubst> buildFeaturePlan(final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		final var gsub = (GsubTable) this.source.getOpenTypeFont().getTable(Table.GSUB);
		if (gsub == null) {
			return java.util.List.of();
		}
		final var plan = new java.util.ArrayList<SingleSubst>();
		for (int i = 0; i < features.size(); ++i) {
			if (features.valueAt(i) > 0) {
				// GPOS tags (palt, etc.) and liga (type 4) have no type 1 lookup,
				// so they naturally produce an empty result here (no branching by tag type is needed).
				plan.addAll(gsub.collectSingleSubstitutions(features.tagAt(i)));
			}
		}
		return java.util.List.copyOf(plan);
	}

	@Override
	public GlyphBounds getGlyphBounds(final int gid) {
		synchronized (this.glyphBounds) {
			// A present null records a blank glyph; computeIfAbsent would retry it.
			if (this.glyphBounds.containsKey(gid)) {
				return this.glyphBounds.get(gid);
			}
			final var bounds = ShapedFont.super.getGlyphBounds(gid);
			this.glyphBounds.put(gid, bounds);
			return bounds;
		}
	}

	@Override
	public Shape getShapeByGID(final int gid) {
		final var source = (OpenTypeFontSource) this.getFontSource();
		final var glyph = source.getOpenTypeFont().getGlyph(gid);
		if (glyph == null) {
			return null;
		}
		Shape shape = glyph.path();
		shape = this.adjustShape(shape, gid);
		return shape;
	}

	@Override
	public short getAdvance(final int gid) {
		if (this.isVertical()) {
			return this.getVAdvance(gid);
		}
		return this.getHAdvance(gid);
	}

	@Override
	public short getWidth(final int gid) {
		return this.getHAdvance(gid);
	}

	@Override
	public void drawTo(final GC gc, final Text text) throws IOException, GraphicsException {
		FontUtils.drawText(gc, this, text);
	}

	/**
	 * Converts a glyph ID to a character code.
	 * 
	 * @param gid the glyph ID
	 * @return the character code
	 */
	protected abstract int toChar(int gid);

	@Override
	public short getKerning(final int sgid, final int gid) {
		// GPOS pair kerning (glyph ids are font glyph ids for the
		// non-embedding font; subclasses that remap glyphs translate before
		// calling gposKerning).
		//
		// Japanese punctuation trimming (CL01/CL02/CL06/07 pairs, formerly
		// hardcoded here) moved to the layout layer so it can be controlled
		// by CSS text-spacing-trim (foliojet4
		// consult-codex-2026-07-31-text-spacing.txt T1a). The layout layer
		// reproduces the same pair table via per-glyph advance adjustments.
		final short gpos = this.gposKerning(sgid, gid);
		return gpos != 0 ? gpos : this.verticalDashKerning(sgid, gid);
	}

	/**
	 * Closes gaps between the glyph bounds (ink) of consecutive dashes and horizontal rules in vertical writing.
	 * Uses the actual vertical glyph outline edges and vertical advance instead of a fixed value,
	 * so it follows differences in side bearings between fonts.
	 */
	protected final short verticalDashKerning(final int firstGid, final int secondGid) {
		if (!this.isVertical() || !isDash(this.toChar(firstGid)) || !isDash(this.toChar(secondGid))) {
			return 0;
		}
		final Shape first = this.getShapeByGID(firstGid);
		final Shape second = this.getShapeByGID(secondGid);
		if (first == null || second == null) {
			return 0;
		}
		final var a = first.getBounds2D();
		final var b = second.getBounds2D();
		// Origins and outlines share the normalized em; the caller subtracts
		// this positive gap from the first glyph's advance.
		final double gap = this.getAdvance(firstGid)
				+ (this.getVerticalOrigin(secondGid) + b.getMinY())
				- (this.getVerticalOrigin(firstGid) + a.getMaxY());
		if (!(gap > 0)) {
			return 0;
		}
		return (short) Math.min(Short.MAX_VALUE, Math.round(gap));
	}

	private static boolean isDash(final int codePoint) {
		return codePoint == 0x2014 || codePoint == 0x2015 || codePoint == 0x2500 || codePoint == 0x2501;
	}

	@Override
	public int getLigature(final int gid, final int cid) {
		if (gid < 0) {
			return -1;
		}
		return this.gsubLigature(gid, this.toGID(cid));
	}

	/**
	 * Applies the CSS ligature feature policy. Default-on {@code liga} and
	 * {@code clig} are consulted unless explicitly disabled; default-off
	 * {@code dlig} and {@code hlig} are consulted only when enabled. If the same
	 * pair is present in several features, precedence is {@code liga},
	 * {@code clig}, {@code dlig}, then {@code hlig}.
	 */
	@Override
	public int getLigature(final int gid, final int cid,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		if (gid < 0) {
			return -1;
		}
		return this.gsubLigature(gid, this.toGID(cid, features), features);
	}

	/**
	 * Returns the ligature glyph for a two-glyph GSUB {@code liga} pair, in
	 * font glyph-id space, or -1 if none.
	 *
	 * @param firstFontGid  the first component's font glyph id
	 * @param secondFontGid the second component's font glyph id
	 * @return the ligature's font glyph id, or -1
	 */
	protected final int gsubLigature(final int firstFontGid, final int secondFontGid) {
		final int required = findLigature(this.rligLigatures, firstFontGid, secondFontGid);
		return required >= 0 ? required : findLigature(this.ligaLigatures, firstFontGid, secondFontGid);
	}

	/**
	 * Returns the first enabled ligature for a font-glyph pair, using the
	 * documented feature precedence.
	 */
	protected final int gsubLigature(final int firstFontGid, final int secondFontGid,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		final long key = ((long) firstFontGid << 32) | (secondFontGid & 0xFFFFFFFFL);
		{
			final int gid = findLigature(this.rligLigatures, key);
			if (gid >= 0) {
				return gid;
			}
		}
		if (isLigatureEnabled(TAG_LIGA, features)) {
			final int gid = findLigature(this.ligaLigatures, key);
			if (gid >= 0) {
				return gid;
			}
		}
		if (isLigatureEnabled(TAG_CLIG, features)) {
			final int gid = findLigature(this.cligLigatures, key);
			if (gid >= 0) {
				return gid;
			}
		}
		if (isLigatureEnabled(TAG_DLIG, features)) {
			final int gid = findLigature(this.dligLigatures, key);
			if (gid >= 0) {
				return gid;
			}
		}
		if (isLigatureEnabled(TAG_HLIG, features)) {
			return findLigature(this.hligLigatures, key);
		}
		return -1;
	}

	@Override
	public long getLongLigature(final int gid, final char[] ch, final int off, final int len,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		return this.gsubLongLigature(gid, ch, off, len, features);
	}

	/**
	 * The ligature of three or more components that starts with a character and goes on with the characters after
	 * it, in font glyph ids: the ligature glyph in the high 32 bits, the characters it takes (with the first) in the
	 * low ones, or -1. Features are tried in the order of {@link #gsubLigature(int, int, FontFeatureSet)}; within a
	 * feature the first ligature of the first glyph that matches wins (the order of the font's ligature sets, longest
	 * first by convention). Only characters of the basic plane are matched.
	 *
	 * @param first    the font glyph of the first character
	 * @param ch       the characters
	 * @param off      the index in {@code ch} of the character after the first
	 * @param len      the characters available from {@code off}
	 * @param features the feature settings, or null for {@code rlig} and {@code liga} alone
	 * @return the ligature and its length, or -1
	 */
	protected final long gsubLongLigature(final int first, final char[] ch, final int off, final int len,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		if (this.longLigatureFirsts == null || len < 2 || first < 0 || !this.longLigatureFirsts.get(first)) {
			return -1;
		}
		int[] next = null;
		for (int t = 0; t < LIGATURE_TAGS.length; ++t) {
			final var byFirst = this.longLigatures[t];
			if (byFirst == null
					|| (features == null ? t > 1 : !isLigatureEnabled(LIGATURE_TAGS[t], features))) {
				continue;
			}
			final LongLigature[] candidates = byFirst.get(first);
			if (candidates == null) {
				continue;
			}
			for (final LongLigature lig : candidates) {
				final int[] rest = lig.rest();
				if (rest.length > len) {
					continue;
				}
				if (next == null) {
					next = new int[Math.min(len, MAX_LIGATURE_LENGTH - 1)];
					java.util.Arrays.fill(next, -1);
				}
				boolean match = true;
				for (int i = 0; i < rest.length && match; ++i) {
					if (next[i] == -1) {
						final char c = ch[off + i];
						next[i] = Character.isSurrogate(c) ? 0 : this.fontGlyph(c, features);
					}
					match = next[i] == rest[i];
				}
				if (match) {
					return ((long) lig.glyph() << 32) | (rest.length + 1);
				}
			}
		}
		return -1;
	}

	@Override
	public boolean substitutes(final int c, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		final int gid = ((OpenTypeFontSource) this.getFontSource()).getCmapFormat().mapCharCode(c);
		return gid != 0 && this.substituteFeatures(gid, features) != gid;
	}

	/** The font glyph of a character with the features and the vertical substitution, as toGID gives it here. */
	private int fontGlyph(final int c, final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		final var source = (OpenTypeFontSource) this.getFontSource();
		int gid = source.getCmapFormat().mapCharCode(c);
		if (features != null) {
			gid = this.substituteFeatures(gid, features);
		}
		return this.substituteVertical(c, gid);
	}

	/** Package-visible for focused feature-policy tests. */
	static boolean isLigatureEnabled(final int tag,
			final net.zamasoft.pdfg2d.gc.font.FontFeatureSet features) {
		return switch (tag) {
			case TAG_RLIG -> true;
			case TAG_LIGA, TAG_CLIG -> features.value(tag) != 0;
			case TAG_DLIG, TAG_HLIG -> features.value(tag) > 0;
			default -> false;
		};
	}

	private static int findLigature(final net.zamasoft.pdfg2d.util.LongIntLookup ligatures,
			final int firstFontGid, final int secondFontGid) {
		return findLigature(ligatures,
				((long) firstFontGid << 32) | (secondFontGid & 0xFFFFFFFFL));
	}

	private static int findLigature(final net.zamasoft.pdfg2d.util.LongIntLookup ligatures,
			final long key) {
		return ligatures != null ? ligatures.getOrDefault(key, -1) : -1;
	}

	/**
	 * Returns the GPOS {@code kern} adjustment for a pair, in font glyph-id
	 * space, normalized to {@link FontSource#DEFAULT_UNITS_PER_EM} and negated
	 * to the "amount subtracted from the advance" convention of
	 * {@link #getKerning}.
	 *
	 * @param firstFontGid  the first glyph's font glyph id
	 * @param secondFontGid the second glyph's font glyph id
	 * @return the kerning to subtract, or 0
	 */
	protected final short gposKerning(final int firstFontGid, final int secondFontGid) {
		if (this.kernPairs == null) {
			return 0;
		}
		int xAdvance = 0;
		for (final var pp : this.kernPairs) {
			xAdvance += pp.getKerning(firstFontGid, secondFontGid);
		}
		if (xAdvance == 0) {
			return 0;
		}
		final var source = (OpenTypeFontSource) this.getFontSource();
		return (short) (-xAdvance * FontSource.DEFAULT_UNITS_PER_EM / source.getUnitsPerEm());
	}

	@Override
	public boolean isColorGlyph(final int gid) {
		return this.hasColorLayers(gid);
	}

	@Override
	public void drawColorGlyph(final GC gc, final int gid, final AffineTransform at) {
		this.drawColorLayers(gc, gid, at);
	}

	/**
	 * Returns whether the given font glyph id has COLR layers.
	 *
	 * @param fontGid the font glyph id
	 * @return {@code true} if it is a color glyph
	 */
	protected final boolean hasColorLayers(final int fontGid) {
		return this.colr != null && this.source.hasColorLayers(fontGid);
	}

	/**
	 * Draws the COLR layers of the given font glyph id: each layer's outline
	 * filled with its CPAL color (palette entry {@code 0xFFFF} uses the current
	 * fill paint). Glyph outlines are taken directly from the underlying font,
	 * so this works regardless of glyph subsetting.
	 *
	 * @param gc      the graphics context
	 * @param fontGid the base color glyph's font glyph id
	 * @param at      the design-units-to-user transform
	 */
	protected final void drawColorLayers(final GC gc, final int fontGid, final AffineTransform at) {
		final var layers = this.colr.getLayers(fontGid);
		if (layers == null) {
			return;
		}
		final var ttf = ((OpenTypeFontSource) this.getFontSource()).getOpenTypeFont();
		final var savedFill = gc.getFillPaint();
		final float alpha = gc.getFillAlpha();
		try (final var state = gc.begin()) {
			for (final var layer : layers) {
				final var glyph = ttf.getGlyph(layer.glyphId());
				if (glyph == null || glyph.path() == null) {
					continue;
				}
				if (layer.paletteEntry() != 0xFFFF) {
					final var argb = this.cpal.getColor(0, layer.paletteEntry());
					gc.setFillPaint(RGBColor.create(((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f,
							(argb & 0xFF) / 255f));
					gc.setFillAlpha(alpha * ((argb >>> 24) & 0xFF) / 255f);
				} else {
					gc.setFillPaint(savedFill);
					gc.setFillAlpha(alpha);
				}
				// The glyph outline is already normalized to the standard em, so
				// the caller's design-units-to-user transform applies directly.
				gc.fill(at.createTransformedShape(glyph.path()));
			}
		}
	}

	/**
	 * Builds the two-component ligature map from the requested feature.
	 * Longer ligatures are formed incrementally by the shaper through the
	 * intermediate ligatures that fonts conventionally also define.
	 */
	private static java.util.BitSet firstsOf(final java.util.Map<Integer, LongLigature[]>[] all) {
		if (all == null) {
			return null;
		}
		final var firsts = new java.util.BitSet();
		for (final var byFirst : all) {
			if (byFirst != null) {
				for (final int first : byFirst.keySet()) {
					firsts.set(first);
				}
			}
		}
		return firsts;
	}

	@SuppressWarnings("unchecked")
	private static java.util.Map<Integer, LongLigature[]>[] buildLongLigatures(final GsubTable gsub) {
		if (gsub == null) {
			return null;
		}
		final int[] tags = LIGATURE_TAGS;
		final java.util.Map<Integer, LongLigature[]>[] all = new java.util.Map[tags.length];
		boolean any = false;
		for (int t = 0; t < tags.length; ++t) {
			final var map = new HashMap<Integer, java.util.List<LongLigature>>();
			for (final var subst : gsub.collectLigatures(tags[t])) {
				final var firstGlyphs = subst.coverage().getGlyphIds();
				for (int i = 0; i < firstGlyphs.length && i < subst.getLigatureSetCount(); i++) {
					for (final var lig : subst.getLigatureSet(i).ligatures()) {
						final int[] rest = lig.components();
						if (rest.length >= 2 && rest.length < MAX_LIGATURE_LENGTH) {
							map.computeIfAbsent(firstGlyphs[i], k -> new java.util.ArrayList<>())
									.add(new LongLigature(rest.clone(), lig.ligGlyph()));
						}
					}
				}
			}
			if (!map.isEmpty()) {
				final var byFirst = new HashMap<Integer, LongLigature[]>(map.size() * 2);
				for (final var e : map.entrySet()) {
					byFirst.put(e.getKey(), e.getValue().toArray(new LongLigature[0]));
				}
				all[t] = byFirst;
				any = true;
			}
		}
		return any ? all : null;
	}

	private static net.zamasoft.pdfg2d.util.LongIntLookup buildLigatures(final GsubTable gsub, final int tag) {
		if (gsub == null) {
			return null;
		}
		// Use a boxed Map only during construction (preserving last-wins semantics for duplicate keys).
		// Retain only the primitive index.
		final var map = new HashMap<Long, Integer>();
		for (final var subst : gsub.collectLigatures(tag)) {
			final var firstGlyphs = subst.coverage().getGlyphIds();
			for (int i = 0; i < firstGlyphs.length && i < subst.getLigatureSetCount(); i++) {
				final int firstGid = firstGlyphs[i];
				for (final var lig : subst.getLigatureSet(i).ligatures()) {
					// Only two-component ligatures (one trailing component).
					if (lig.components().length == 1) {
						final int secondGid = lig.components()[0];
						map.put(((long) firstGid << 32) | (secondGid & 0xFFFFFFFFL), lig.ligGlyph());
					}
				}
			}
		}
		if (map.isEmpty()) {
			return null;
		}
		final long[] keys = new long[map.size()];
		final int[] values = new int[map.size()];
		int n = 0;
		for (final var e : map.entrySet()) {
			keys[n] = e.getKey();
			values[n] = e.getValue();
			++n;
		}
		return net.zamasoft.pdfg2d.util.LongIntLookup.fromUnsorted(keys, values, n);
	}
}
