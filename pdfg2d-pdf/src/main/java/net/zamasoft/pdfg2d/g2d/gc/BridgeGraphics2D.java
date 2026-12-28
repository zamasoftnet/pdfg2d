package net.zamasoft.pdfg2d.g2d.gc;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Image;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.RenderingHints.Key;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Line2D;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.BufferedImageOp;
import java.awt.image.ImageObserver;
import java.awt.image.RenderedImage;
import java.awt.image.renderable.RenderableImage;
import java.text.AttributedCharacterIterator;
import java.text.AttributedString;
import java.util.ArrayDeque;
import java.util.Hashtable;
import java.util.Map;

import net.zamasoft.pdfg2d.g2d.image.RasterImageImpl;
import net.zamasoft.pdfg2d.g2d.util.G2DUtils;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.TextLayoutHandler;
import net.zamasoft.pdfg2d.gc.text.breaking.TextBreakingRulesBundle;
import net.zamasoft.pdfg2d.gc.text.layout.SimpleLayoutGlyphHandler;
import net.zamasoft.pdfg2d.gc.text.util.TextUtils;

/**
 * A bridge class that implements {@link Graphics2D} by delegating to a
 * {@link GC} instance.
 * This allow existing Java2D-based code to generate PDF content through the
 * pdfg2d library.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class BridgeGraphics2D extends Graphics2D implements Cloneable {
	protected GC gc;

	/**
	 * Handle to the GC state pushed by {@link #create()}. Closed by {@link #dispose()}.
	 * <p>
	 * The Graphics2D contract discards state changes (clip, transform, etc.) in a child context
	 * obtained via create() when dispose() is called. However, GC clips can only shrink through intersection,
	 * so create() must save the state with {@link GC#begin()} and dispose() must restore it;
	 * otherwise, the child's clip leaks into the parent. Batik (SVG) repeats
	 * create() -> clip() -> draw -> dispose() for each clipped element.
	 * Without this handling, each subsequent clip keeps intersecting the previous clip,
	 * causing drawings to disappear (2026-08-07, found in yahoo.co.jp icons).
	 * </p>
	 */
	protected GC.State gcState;

	/**
	 * The children made by {@link #create()} from this Graphics2D's root (or from its children) whose GC state is still
	 * open, newest first; one deque shared by the root and every child (2026-11-26). The GC restores only the newest
	 * state, so a child Batik never disposes must be closed before the states under it: {@link #dispose()} closes the
	 * newer children first, and the root's closes all that remain. Until then the AWT finalizer disposed them, on the
	 * finalizer thread while the drawing thread used the same GC: a sheet of SVG images failed now and then with a
	 * null transform or a broken state stack, and the same document gave different PDFs.
	 */
	private ArrayDeque<BridgeGraphics2D> openChildren = new ArrayDeque<>();

	/** True for a Graphics2D made by a constructor, false for one made by {@link #create()}. */
	private boolean root = true;

	/** The Graphics2D made by a constructor that this one was created from (itself for that one, 2026-11-30). */
	private BridgeGraphics2D rootGraphics = this;

	protected final GraphicsConfiguration config;

	protected static final AffineTransform DEFAULT_TRANSFORM = new AffineTransform();

	protected AffineTransform transform = new AffineTransform();

	/**
	 * Transform at the most recent {@link GC#begin()} call for this Graphics2D.
	 * <p>
	 * {@link GC#resetState()} returns to the most recent {@code begin()},
	 * not to the construction of BridgeGraphics2D. When restoring an absolute transform
	 * in a child context, apply only the difference from this base transform to GC.
	 * </p>
	 */
	protected AffineTransform baseTransform = new AffineTransform();

	protected Shape clip = null;

	protected Composite composite = AlphaComposite.SrcOver;

	/** The alphas the GC had when this Graphics2D was made, under that of the {@link #composite}. */
	private final float strokeAlpha, fillAlpha;

	protected java.awt.Paint paint = Color.black;

	protected Color foreground = Color.BLACK;

	protected Color background = Color.WHITE;

	protected Stroke stroke = new BasicStroke();

	protected RenderingHints hints = new RenderingHints(null);

	protected Font font = new Font("serif", Font.PLAIN, 12);

	/** Applies the caller's PDF font policy to text originating from Java2D as well. */
	protected FontPolicyList fontPolicy = BRIDGE_FONT_POLICY;

	public BridgeGraphics2D(final GC gc, final GraphicsConfiguration config) {
		this.gc = gc;
		this.config = config;
		this.strokeAlpha = gc.getStrokeAlpha();
		this.fillAlpha = gc.getFillAlpha();
	}

	public BridgeGraphics2D(final GC gc) {
		this(gc, null);
	}

	/**
	 * @return the GC, with this Graphics2D's state the current one ({@link #current()}): what is drawn on it directly
	 *         takes this Graphics2D's clip and transform
	 */
	public GC getGC() {
		return this.current();
	}

	/**
	 * The GC, with this Graphics2D's state the current one (2026-11-30): the states of the children created after this
	 * one and still open are closed first, and this one's, if the use of an older one closed it, is opened again on
	 * top. The Graphics2Ds Batik gets are independent of one another, as AWT's are, but all of them draw through one
	 * GC, which restores only its newest state. Batik 1.19 does not dispose the child it creates for the clip of a node
	 * it paints offscreen (a group with both a clip-path and an opacity, a filter or a mask:
	 * {@code AbstractGraphicsNode.paint} overwrites {@code baseG2d} with that child and disposes only the one it
	 * creates from it), so the clip stayed on the GC and cut off the node's later siblings: a logo lost its letters,
	 * drawn after a translucent, clipped shadow layer.
	 *
	 * @return the GC, null once disposed
	 */
	protected final GC current() {
		if (this.gc == null) {
			return null;
		}
		if (this.root) {
			this.closeNewerChildren(null);
		} else if (this.gcState != null) {
			this.closeNewerChildren(this);
		} else {
			this.reopen();
		}
		return this.gc;
	}

	/** Closes the GC states of the children open on top of {@code self}'s (all of them for null, the root). */
	private void closeNewerChildren(final BridgeGraphics2D self) {
		while (!this.openChildren.isEmpty() && this.openChildren.peek() != self) {
			final BridgeGraphics2D child = this.openChildren.pop();
			child.gcState.close();
			child.gcState = null;
		}
	}

	/**
	 * Opens this child's GC state again on top of the current one, which the use of an older Graphics2D closed, and
	 * puts back its transform, clip, stroke, paint and alpha. The GC's transform is the one of the Graphics2D whose
	 * state is on top (the root's under all children).
	 */
	private void reopen() {
		final BridgeGraphics2D top = this.openChildren.isEmpty() ? this.rootGraphics : this.openChildren.peek();
		this.baseTransform = new AffineTransform(top.transform);
		this.gcState = this.gc.begin();
		this.openChildren.push(this);
		this.restoreState();
	}

	/**
	 * Resets GC to the most recent {@link GC#begin()} and restores this Graphics2D's absolute state. Its paint and alpha
	 * too (2026-12-26): Batik sets the transform right before it draws what it has rasterized, and a masked SVG element
	 * with an opacity came out opaque.
	 * Since {@code resetState()} does not return to the state at construction,
	 * applies the transform as a difference from the saved state ({@code baseTransform^-1 * transform}).
	 */
	private void restoreState() {
		this.current().resetState();
		this.setPaint(this.paint);
		this.setComposite(this.composite);
		this.setStroke(this.stroke);
		final AffineTransform relativeTransform;
		if (this.baseTransform.equals(this.transform)) {
			relativeTransform = new AffineTransform();
		} else {
			try {
				relativeTransform = this.baseTransform.createInverse();
			} catch (NoninvertibleTransformException e) {
				// Nothing is seen through a transform without an area, whatever is set after it
				this.current().clip(new Rectangle2D.Double());
				return;
			}
			relativeTransform.concatenate(this.transform);
		}
		this.current().transform(relativeTransform);
		if (this.clip != null) {
			Shape s = this.clip;
			if (this.transform != null) {
				try {
					s = this.transform.createInverse().createTransformedShape(s);
				} catch (NoninvertibleTransformException e) {
					// null is no clip, and no output but PDF took it: an SVG with a scale(0) failed (2026-12-27)
					s = new Rectangle2D.Double();
				}
			}
			this.current().clip(s);
		}
	}

	public GraphicsConfiguration getDeviceConfiguration() {
		return this.config;
	}

	public void setRenderingHint(final Key key, final Object value) {
		this.hints.put(key, value);
	}

	public Object getRenderingHint(final Key key) {
		return this.hints.get(key);
	}

	@SuppressWarnings("unchecked")
	public void setRenderingHints(final Map<?, ?> hints) {
		this.hints = new RenderingHints((Map<RenderingHints.Key, ?>) hints);
	}

	public void addRenderingHints(final Map<?, ?> hints) {
		this.hints.putAll(hints);
	}

	/**
	 * A copy, as Graphics2D's contract has it (2026-11-26). Batik saves the hints with this before it adds a node's
	 * own (shape-rendering, text-rendering) and puts the saved ones back after the node; with the live map the saved
	 * ones took the node's in too, so a node's crispEdges stayed on its later siblings (codex).
	 */
	public RenderingHints getRenderingHints() {
		return (RenderingHints) this.hints.clone();
	}

	public void transform(final AffineTransform at) {
		this.transform.concatenate(at);
		this.current().transform(at);
	}

	/**
	 * Device pixels per unit of this Graphics2D's own space (2026-11-26; 1 by default). Batik rasterizes a filter, a
	 * mask and the like at the resolution {@link #getTransform()} reports; it was this space itself, so an SVG drawn at
	 * 1.86pt a unit had its filtered text at 39 dpi. {@link #getTransform()} reports the transform scaled by it and
	 * {@link #setTransform(AffineTransform)} takes it back off, so what is drawn keeps its place and size.
	 */
	protected double deviceScale = 1;

	/** Sets {@link #deviceScale} (before anything is drawn). */
	public void setDeviceScale(final double deviceScale) {
		if (!(deviceScale > 0) || !Double.isFinite(deviceScale)) {
			throw new IllegalArgumentException("device scale " + deviceScale);
		}
		this.deviceScale = deviceScale;
	}

	public double getDeviceScale() {
		return this.deviceScale;
	}

	public void setTransform(final AffineTransform at) {
		if (this.deviceScale == 1) {
			this.transform = new AffineTransform(at);
		} else {
			this.transform = AffineTransform.getScaleInstance(1 / this.deviceScale, 1 / this.deviceScale);
			this.transform.concatenate(at);
		}
		this.restoreState();
	}

	public AffineTransform getTransform() {
		if (this.deviceScale == 1) {
			return new AffineTransform(this.transform);
		}
		final AffineTransform device = AffineTransform.getScaleInstance(this.deviceScale, this.deviceScale);
		device.concatenate(this.transform);
		return device;
	}

	public void setPaint(final java.awt.Paint paint) {
		if (paint == null) {
			return;
		}
		this.paint = paint;
		if (paint instanceof final Color c) {
			this.foreground = c;
		}
		final var spaint = G2DUtils.fromAwtPaint(paint);
		if (spaint != null) {
			this.current().setStrokePaint(spaint);
			this.current().setFillPaint(spaint);
		}
	}

	public java.awt.Paint getPaint() {
		return this.paint;
	}

	public void setComposite(final Composite composite) {
		this.composite = composite;
		if (composite instanceof final AlphaComposite ac) {
			final var alpha = ac.getAlpha();
			this.current().setFillAlpha(this.fillAlpha * alpha);
			this.current().setStrokeAlpha(this.strokeAlpha * alpha);
		}
	}

	public Composite getComposite() {
		return this.composite;
	}

	public void setBackground(final Color background) {
		this.background = background;
	}

	public Color getBackground() {
		return this.background;
	}

	public void setStroke(final Stroke stroke) {
		this.stroke = stroke;
		if (stroke instanceof final BasicStroke bs) {
			this.current().setLineWidth(bs.getLineWidth());
			final var da = bs.getDashArray();
			if (da != null) {
				final var dda = new double[da.length];
				for (var i = 0; i < da.length; ++i) {
					dda[i] = da[i];
				}
				this.current().setLinePattern(dda, bs.getDashPhase());
			} else {
				this.current().setLinePattern(null);
			}
			this.current().setLineCap(G2DUtils.decodeLineCap((short) bs.getEndCap()));
			this.current().setLineJoin(G2DUtils.decodeLineJoin((short) bs.getLineJoin()));
			this.current().setMiterLimit(bs.getMiterLimit());
		}
	}

	public Stroke getStroke() {
		return this.stroke;
	}

	public Color getColor() {
		return this.foreground;
	}

	public void setColor(final Color color) {
		this.setPaint(color);
	}

	@Override
	public void clip(final Shape clip) {
		var s = clip;
		if (s != null) {
			s = this.transform.createTransformedShape(s);
		}
		if (this.clip != null) {
			final var newClip = new Area(this.clip);
			newClip.intersect(new Area(s));
			this.clip = new GeneralPath(newClip);
		} else {
			this.clip = s;
		}

		this.current().clip(clip);
	}

	@Override
	public void clipRect(final int x, final int y, final int width, final int height) {
		this.clip(new Rectangle(x, y, width, height));
	}

	public void setClip(final Shape clip) {
		int reported = -1;
		if (clip != null && this.reportedClips != null) {
			for (int i = 0; i < REPORTED; ++i) {
				if (this.reportedClips[i] == clip) {
					reported = i;
					break;
				}
			}
		}
		if (reported >= 0) {
			// a clip getClip() reported, put back: the clip it stood for, without the raster bounds
			this.clip = this.reportedFor[reported];
		} else {
			this.clip = (clip != null) ? this.transform.createTransformedShape(clip) : null;
		}
		this.restoreState();
	}

	public void setClip(final int x, final int y, final int width, final int height) {
		this.setClip(new Rectangle(x, y, width, height));
	}

	/**
	 * Where rasterizing is of use, in the coordinates {@link #clip} is kept in (2026-11-26), or null for anywhere. It is
	 * no clip of the drawing: {@link #getClip()} reports it, intersected with the clip, and Batik rasterizes a filter, a
	 * mask or a clip path only where that area meets it. With {@link #deviceScale} a filter region much larger than the
	 * image (userSpaceOnUse, overflow: visible) would otherwise be rasterized whole at the fine scale (codex: 625M
	 * pixels).
	 */
	protected Shape rasterBounds = null;

	/** Sets {@link #rasterBounds}, given in the current user space. */
	public void setRasterBounds(final Shape bounds) {
		this.rasterBounds = bounds == null ? null : this.transform.createTransformedShape(bounds);
	}

	/**
	 * The last shapes {@link #getClip()} reported with {@link #rasterBounds} in them, and the clips they stood for (a
	 * ring, nested saves included): Batik saves the clip with getClip() and puts it back with setClip(), and that must
	 * not turn the raster bounds into a clip of the drawing.
	 */
	private Shape[] reportedClips = null, reportedFor = null;

	private int reportedNext = 0;

	private static final int REPORTED = 32;

	/**
	 * The clip of the drawing in the current user space, without the {@link #rasterBounds} {@link #getClip()} reports in
	 * it, or null for none (2026-12-12): what a transparency group may leave out.
	 */
	public Shape getDrawingClip() {
		if (this.clip == null) {
			return null;
		}
		try {
			return this.transform.createInverse().createTransformedShape(this.clip);
		} catch (NoninvertibleTransformException e) {
			return null;
		}
	}

	public Shape getClip() {
		Shape clip = this.clip;
		if (this.rasterBounds != null) {
			if (clip == null) {
				clip = this.rasterBounds;
			} else {
				final Area area = new Area(clip);
				area.intersect(new Area(this.rasterBounds));
				clip = area;
			}
		}
		try {
			Shape reported = transform.createInverse().createTransformedShape(clip);
			if (this.rasterBounds != null) {
				// a GeneralPath: Batik's TextNode sets any other clip again as one (a JDK 1.2 work-around), which would
				// make the raster bounds a clip of the drawing
				reported = new GeneralPath(reported);
				if (this.reportedClips == null) {
					this.reportedClips = new Shape[REPORTED];
					this.reportedFor = new Shape[REPORTED];
				}
				this.reportedClips[this.reportedNext] = reported;
				this.reportedFor[this.reportedNext] = this.clip;
				this.reportedNext = (this.reportedNext + 1) % REPORTED;
			}
			return reported;
		} catch (NoninvertibleTransformException e) {
			return null;
		}
	}

	/**
	 * Returns the current paint for an area, when it depends on it.
	 *
	 * @param area the area that is painted, in user space
	 * @return the paint, or {@code null} when it is the same everywhere
	 */
	protected net.zamasoft.pdfg2d.gc.paint.Paint paintFor(final Rectangle2D area) {
		return G2DUtils.fromAwtPaint(this.paint, area);
	}

	private void setPaintFor(final Shape shape, final double margin) {
		final var area = shape.getBounds2D();
		area.setRect(area.getX() - margin, area.getY() - margin, area.getWidth() + margin * 2,
				area.getHeight() + margin * 2);
		final var spaint = this.paintFor(area);
		if (spaint != null) {
			final var gc = this.current();
			final var fill = gc.getFillAlpha();
			final var stroke = gc.getStrokeAlpha();
			gc.setStrokePaint(spaint);
			gc.setFillPaint(spaint);
			gc.setFillAlpha(fill);
			gc.setStrokeAlpha(stroke);
		}
	}

	public void draw(final Shape shape) {
		if (this.stroke instanceof final BasicStroke bs) {
			this.setPaintFor(shape, bs.getLineWidth());
			this.current().draw(shape);
		} else {
			this.fill(this.stroke.createStrokedShape(shape));
		}
	}

	public void fill(final Shape shape) {
		this.setPaintFor(shape, 0);
		this.current().fill(shape);
	}

	@Override
	public FontRenderContext getFontRenderContext() {
		var antialiasingHint = this.hints.get(RenderingHints.KEY_TEXT_ANTIALIASING);
		var isAntialiased = true;
		if (antialiasingHint != RenderingHints.VALUE_TEXT_ANTIALIAS_ON
				&& antialiasingHint != RenderingHints.VALUE_TEXT_ANTIALIAS_DEFAULT) {
			if (antialiasingHint != RenderingHints.VALUE_TEXT_ANTIALIAS_OFF) {
				antialiasingHint = this.hints.get(RenderingHints.KEY_ANTIALIASING);
				if (antialiasingHint != RenderingHints.VALUE_ANTIALIAS_ON
						&& antialiasingHint != RenderingHints.VALUE_ANTIALIAS_DEFAULT) {
					if (antialiasingHint == RenderingHints.VALUE_ANTIALIAS_OFF) {
						isAntialiased = false;
					}
				}
			} else {
				isAntialiased = false;
			}
		}

		final var useFractionalMetrics = this.hints
				.get(RenderingHints.KEY_FRACTIONALMETRICS) != RenderingHints.VALUE_FRACTIONALMETRICS_OFF;
		return new FontRenderContext(DEFAULT_TRANSFORM, isAntialiased, useFractionalMetrics);
	}

	public Font getFont() {
		return this.font;
	}

	public void setFont(Font font) {
		this.font = font;

	}

	public FontPolicyList getFontPolicy() {
		return this.fontPolicy;
	}

	public void setFontPolicy(final FontPolicyList fontPolicy) {
		if (fontPolicy == null) {
			throw new NullPointerException("fontPolicy");
		}
		this.fontPolicy = fontPolicy;
	}

	class MyFontMetrics extends FontMetrics {
		private static final long serialVersionUID = 1L;

		MyFontMetrics(Font font) {
			super(font);
		}

		public int stringWidth(String text) {
			SimpleLayoutGlyphHandler lgh = new SimpleLayoutGlyphHandler();
			drawString(lgh, new AttributedString(text, this.getFont().getAttributes()).getIterator());
			return (int) lgh.getAdvance();
		}
	}

	public FontMetrics getFontMetrics(final Font font) {
		return new MyFontMetrics(font);
	}

	public void drawString(final String text, final int x, final int y) {
		this.drawString(text, (float) x, (float) y);
	}

	public void drawString(final String text, final float x, final float y) {
		this.drawString(new AttributedString(text, this.font.getAttributes()).getIterator(), x, y);
	}

	public void drawString(final AttributedCharacterIterator aci, final int x, final int y) {
		this.drawString(aci, (float) x, (float) y);
	}

	/**
	 * Maps AWT fonts to this library's font system.
	 * Does not use {@link Font#getFamily()}: AWT replaces nonexistent font names
	 * (e.g. OkapiBarcode's default "Helvetica") with logical fonts,
	 * so getFamily() returns an <b>AWT logical name</b> such as "SansSerif".
	 * Resolving that directly as a family name finds no matching font, making even digits
	 * appear as missing-glyph boxes (2026-08-07, found in the human-readable line of a barcode).
	 * Honors the requested name ({@link Font#getName()}) and maps only AWT logical names
	 * to CSS generic families.
	 */
	private static String toFamilyName(final Font font) {
		final String name = font.getName();
		switch (name) {
		case Font.SERIF:
			return "serif";
		case Font.SANS_SERIF:
		case Font.DIALOG:
		case Font.DIALOG_INPUT:
			return "sans-serif";
		case Font.MONOSPACED:
			return "monospace";
		default:
			return name;
		}
	}

	/**
	 * Font policy for text bridged from AWT.
	 * {@link TextLayoutHandler#DEFAULT_FONT_POLICY} does not include {@code CORE},
	 * so it could not reach Core 14 fonts such as "Helvetica", and all glyphs
	 * became missing-glyph boxes under every profile (2026-08-07,
	 * found in the human-readable line of a barcode). Adds CORE to the end
	 * of the default priority order as a final fallback.
	 */
	private static final FontPolicyList BRIDGE_FONT_POLICY = new FontPolicyList(
			new FontPolicyList.FontPolicy[] {
					FontPolicyList.FontPolicy.CID_KEYED,
					FontPolicyList.FontPolicy.EMBEDDED,
					FontPolicyList.FontPolicy.CID_IDENTITY,
					FontPolicyList.FontPolicy.CORE });

	private void drawString(final GlyphHandler gh, final AttributedCharacterIterator aci) {
		try (final var tlf = new TextLayoutHandler(this.gc, TextBreakingRulesBundle.getRules("ja"), gh)) {
			final var atts = this.font.getAttributes();
			tlf.setFontFamilies(FontFamilyList.create(toFamilyName(this.font)));
			tlf.setFontPolicy(this.fontPolicy);
			final var style = this.font.getStyle();
			tlf.setFontWeight(TextUtils.toFontWeight((Float) atts.get(TextAttribute.WEIGHT),
					(style & Font.BOLD) != 0 ? Weight.W_600 : Weight.W_400));
			tlf.setFontSize(this.font.getSize2D());
			tlf.setFontStyle(TextUtils.toFontStyle((Float) atts.get(TextAttribute.POSTURE),
					(style & Font.ITALIC) != 0 ? Style.ITALIC : Style.NORMAL));
			tlf.characters(aci);
		}
	}

	@Override
	public void drawString(final AttributedCharacterIterator aci, final float x, final float y) {
		try (final var gcState = this.current().begin()) {
			this.current().transform(AffineTransform.getTranslateInstance(x, y));

			final var lgh = new SimpleLayoutGlyphHandler();
			lgh.setGC(this.gc);
			this.drawString(lgh, aci);

		}
	}

	@Override
	public void drawGlyphVector(final GlyphVector gv, final float x, final float y) {
		this.current().fill(gv.getOutline(x, y));
	}

	protected void drawBufferedImage(final BufferedImage image, final AffineTransform at) {
		try (final var gcState = this.current().begin()) {
			this.current().transform(at);
			this.current().drawImage(new RasterImageImpl(image));
		}
	}

	@Override
	public void drawRenderedImage(final RenderedImage image, final AffineTransform at) {
		final var bimage = (image instanceof final BufferedImage bi) ? bi
				: new BufferedImage(image.getColorModel(), image.copyData(null),
						image.getColorModel().isAlphaPremultiplied(), new Hashtable<>());
		this.drawBufferedImage(bimage, at);
	}

	@Override
	public void drawRenderableImage(final RenderableImage image, final AffineTransform at) {
		this.drawRenderedImage(image.createDefaultRendering(), at);
	}

	@Override
	public void drawImage(BufferedImage image, final BufferedImageOp op, final int x, final int y) {
		final var at = AffineTransform.getTranslateInstance(x, y);
		if (op != null) {
			image = op.createCompatibleDestImage(image, image.getColorModel());
		}
		this.drawRenderedImage(image, at);
	}

	@Override
	public boolean drawImage(final Image image, final AffineTransform at, final ImageObserver obs) {
		if (image instanceof final RenderedImage ri) {
			this.drawRenderedImage(ri, at);
		} else if (image instanceof final RenderableImage rai) {
			this.drawRenderableImage(rai, at);
		} else {
			final var bimage = new BufferedImage(image.getWidth(obs), image.getHeight(obs),
					BufferedImage.TYPE_INT_ARGB);
			bimage.getGraphics().drawImage(image, 0, 0, null);
			this.drawBufferedImage(bimage, at);
		}
		return true;
	}

	@Override
	public boolean drawImage(final Image image, final int x, final int y, final ImageObserver obs) {
		return this.drawImage(image, x, y, image.getWidth(null), image.getHeight(null), obs);
	}

	@Override
	public boolean drawImage(final Image image, final int x, final int y, final int width, final int height,
			final ImageObserver obs) {
		final var at = new AffineTransform((double) width / image.getWidth(null), 0, 0,
				(double) height / image.getHeight(null), x, y);
		return this.drawImage(image, at, obs);
	}

	@Override
	public boolean drawImage(final Image image, final int x, final int y, final Color color,
			final ImageObserver obs) {
		return this.drawImage(image, x, y, image.getWidth(null), image.getHeight(null), obs);
	}

	@Override
	public boolean drawImage(final Image image, final int x, final int y, final int width, final int height,
			final Color color, final ImageObserver obs) {
		final var p = this.getPaint();
		this.setPaint(color);
		this.fillRect(x, y, width, height);
		this.setPaint(p);
		return this.drawImage(image, x, y, width, height, obs);
	}

	@Override
	public boolean drawImage(final Image image, final int dx1, final int dy1, final int dx2, final int dy2,
			final int sx1, final int sy1, final int sx2, final int sy2, final ImageObserver obs) {
		final var w = dx2 - dx1;
		final var h = dy2 - dy1;
		final var bimage = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		bimage.getGraphics().drawImage(image, 0, 0, w, h, sx1, sy1, sx2, sy2, null);
		return this.drawImage(bimage, dx1, dy1, obs);
	}

	@Override
	public boolean drawImage(final Image image, final int dx1, final int dy1, final int dx2, final int dy2,
			final int sx1, final int sy1, final int sx2, final int sy2, final Color color,
			final ImageObserver obs) {
		if (color != null) {
			final var p = this.getPaint();
			this.setPaint(color);
			this.fillRect(dx1, dy1, dx2 - dx1, dy2 - dy1);
			this.setPaint(p);
		}
		return this.drawImage(image, dx1, dy1, dx2, dy2, sx1, sy1, sx2, sy2, obs);
	}

	public Graphics create() {
		try {
			BridgeGraphics2D g = (BridgeGraphics2D) this.clone();
			// Save the GC state so dispose() can restore child state changes (especially the clip)
			// (see the comment on the gcState field).
			g.baseTransform = new AffineTransform(this.transform);
			g.root = false;
			g.gcState = this.current().begin();
			this.openChildren.push(g);
			return g;
		} catch (CloneNotSupportedException e) {
			throw new RuntimeException(e);
		}
	}

	public void setPaintMode() {
		this.setComposite(AlphaComposite.SrcOver);
	}

	public void setXORMode(final Color color) {
		this.setComposite(AlphaComposite.Xor);
	}

	public Rectangle getClipBounds() {
		final var c = this.getClip();
		return (c == null) ? null : c.getBounds();
	}

	public boolean hit(final Rectangle rect, final Shape shape, final boolean onStroke) {
		throw new UnsupportedOperationException();
	}

	public void translate(final int x, final int y) {
		this.translate((double) x, (double) y);
	}

	public void translate(final double x, final double y) {
		this.transform(AffineTransform.getTranslateInstance(x, y));
	}

	public void rotate(final double theta) {
		this.transform(AffineTransform.getRotateInstance(theta));
	}

	public void rotate(final double theta, final double x, final double y) {
		this.transform(AffineTransform.getRotateInstance(theta, x, y));
	}

	public void scale(final double sx, final double sy) {
		this.transform(AffineTransform.getScaleInstance(sx, sy));
	}

	public void shear(final double shx, final double shy) {
		this.transform(AffineTransform.getShearInstance(shx, shy));
	}

	public void copyArea(final int x, final int y, final int width, final int height, final int dx, final int dy) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void drawLine(final int x1, final int y1, final int x2, final int y2) {
		this.current().fill(new Line2D.Float(x1, y1, x2, y2));
	}

	@Override
	public void drawRect(final int x, final int y, final int width, final int height) {
		this.draw(new Rectangle(x, y, width, height));
	}

	@Override
	public void fillRect(final int x, final int y, final int width, final int height) {
		this.current().fill(new Rectangle(x, y, width, height));
	}

	@Override
	public void clearRect(final int x, final int y, final int width, final int height) {
		final var bg = G2DUtils.fromAwtColor(this.getBackground());
		final var fg = G2DUtils.fromAwtColor(this.getColor());
		this.current().setFillPaint(bg);
		this.current().fill(new Rectangle(x, y, width, height));
		this.current().setStrokePaint(fg);
	}

	@Override
	public void drawRoundRect(final int x, final int y, final int width, final int height, final int rx, final int ry) {
		this.draw(new RoundRectangle2D.Float(x, y, width, height, rx, ry));
	}

	@Override
	public void fillRoundRect(final int x, final int y, final int width, final int height, final int rx, final int ry) {
		this.current().fill(new RoundRectangle2D.Float(x, y, width, height, rx, ry));
	}

	@Override
	public void drawOval(final int x, final int y, final int width, final int height) {
		this.draw(new Ellipse2D.Float(x, y, width, height));
	}

	@Override
	public void fillOval(final int x, final int y, final int width, final int height) {
		this.current().fill(new Ellipse2D.Float(x, y, width, height));
	}

	@Override
	public void drawArc(final int x, final int y, final int width, final int height, final int startAngle,
			final int arcAngle) {
		this.draw(new Arc2D.Float(x, y, width, height, startAngle, arcAngle, Arc2D.CHORD));
	}

	@Override
	public void fillArc(final int x, final int y, final int width, final int height, final int startAngle,
			final int arcAngle) {
		this.current().fill(new Arc2D.Float(x, y, width, height, startAngle, arcAngle, Arc2D.PIE));
	}

	@Override
	public void drawPolyline(final int[] xpoints, final int[] ypoints, final int npoints) {
		if (npoints <= 0) {
			return;
		}
		final var path = new GeneralPath();
		path.moveTo(xpoints[0], ypoints[0]);
		for (var i = 1; i < npoints; ++i) {
			path.lineTo(xpoints[i], ypoints[i]);
		}
		this.draw(path);
	}

	@Override
	public void drawPolygon(final int[] xpoints, final int[] ypoints, final int npoints) {
		this.draw(new Polygon(xpoints, ypoints, npoints));
	}

	@Override
	public void fillPolygon(final int[] xpoints, final int[] ypoints, final int npoints) {
		this.current().fill(new Polygon(xpoints, ypoints, npoints));
	}

	public void dispose() {
		if (this.root || this.openChildren.contains(this)) {
			// Children made after this one and never disposed hold the newer GC states: close them first, then this
			// one's (the root closes every child left open)
			while (!this.openChildren.isEmpty()) {
				final BridgeGraphics2D child = this.openChildren.pop();
				// Restore the GC state saved by create() (revert clip and transform).
				child.gcState.close();
				child.gcState = null;
				if (child == this) {
					break;
				}
			}
		}
		if (this.gc != null) {
			this.gc = null;
		}
	}

	/**
	 * Does nothing: {@link java.awt.Graphics#finalize()} disposes, which closed GC states on the finalizer thread
	 * (see {@link #openChildren}). A child that is never disposed is closed by the dispose of an earlier child or of
	 * the root, on the drawing thread.
	 */
	@Override
	@SuppressWarnings({ "deprecation", "removal" })
	public void finalize() {
		// nothing
	}

	protected Object clone() throws CloneNotSupportedException {
		BridgeGraphics2D clone = (BridgeGraphics2D) super.clone();
		clone.transform = new AffineTransform(clone.transform);
		clone.baseTransform = new AffineTransform(clone.baseTransform);
		// a child's hints are its own (a hint set on it does not reach the parent)
		clone.hints = (RenderingHints) clone.hints.clone();
		// Do not copy the GC state handle (the original instance is responsible for closing it).
		clone.gcState = null;
		return clone;
	}
}
