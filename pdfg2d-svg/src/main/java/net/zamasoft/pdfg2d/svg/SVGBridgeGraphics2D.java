package net.zamasoft.pdfg2d.svg;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

import org.apache.batik.gvt.GraphicsNode;
import org.apache.batik.gvt.PatternPaint;

import net.zamasoft.pdfg2d.g2d.gc.BridgeGraphics2D;
import net.zamasoft.pdfg2d.g2d.util.G2DUtils;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GraphicsException;
import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;

/**
 * Graphics2D bridge implementation for SVG rendering.
 * 
 * <p>
 * This class extends {@link BridgeGraphics2D} to provide specialized handling
 * for Batik's {@link PatternPaint}, converting it to this library's
 * {@link Pattern}
 * for proper rendering in PDF output.
 * 
 * @since 1.0
 */
public class SVGBridgeGraphics2D extends BridgeGraphics2D {

	/**
	 * Creates a new SVG bridge graphics context.
	 *
	 * @param gc the underlying graphics context
	 * @throws GraphicsException if initialization fails
	 */
	public SVGBridgeGraphics2D(final GC gc) throws GraphicsException {
		super(gc, SVGGraphicsConfiguration.SHARED_INSTANCE);
	}

	/**
	 * Creates a new SVG bridge graphics context with the given device configuration (a transparency group drawn
	 * with the configuration of the context it is drawn on).
	 *
	 * @param gc     the underlying graphics context
	 * @param config the device configuration
	 * @throws GraphicsException if initialization fails
	 */
	SVGBridgeGraphics2D(final GC gc, final java.awt.GraphicsConfiguration config) throws GraphicsException {
		super(gc, config);
	}

	/**
	 * Sets the paint used for drawing operations.
	 * 
	 * <p>
	 * This method provides special handling for Batik's {@link PatternPaint},
	 * converting it to this library's {@link Pattern} type. For other paint types,
	 * delegates to the standard AWT paint conversion.
	 *
	 * @param paint the paint to use, or null to do nothing
	 */
	@Override
	public void setPaint(final java.awt.Paint paint) {
		if (paint == null) {
			return;
		}

		this.paint = paint;
		if (paint instanceof java.awt.Color) {
			this.foreground = (java.awt.Color) paint;
		}

		final Paint spaint = toPaint(paint, null);

		if (spaint != null) {
			this.current().setStrokePaint(spaint);
			this.current().setFillPaint(spaint);
		}
	}

	/**
	 * Returns this library's paint for one of Batik or AWT.
	 *
	 * @param paint the AWT paint
	 * @param area  the area that is painted, which a gradient that repeats is written out for, or {@code null} for one
	 *              period of it
	 * @return the paint, or {@code null} when it is of an unknown kind
	 */
	public static Paint toPaint(final java.awt.Paint paint, final Rectangle2D area) {
		if (paint instanceof final PatternPaint patternPaint) {
			return convertPatternPaint(patternPaint);
		}
		// Batik's own gradient classes first, then the standard AWT paints
		Paint spaint = null;
		if (area != null) {
			spaint = BatikPaintUtils.fromBatikPaint(paint, area);
			if (spaint == null) {
				spaint = G2DUtils.fromAwtPaint(paint, area);
			}
		}
		if (spaint == null) {
			spaint = BatikPaintUtils.fromBatikPaint(paint);
		}
		return spaint != null ? spaint : G2DUtils.fromAwtPaint(paint);
	}

	@Override
	protected Paint paintFor(final Rectangle2D area) {
		final Paint spaint = BatikPaintUtils.fromBatikPaint(this.paint, area);
		return spaint != null ? spaint : super.paintFor(area);
	}

	/**
	 * Converts a Batik PatternPaint to this library's Pattern type.
	 *
	 * @param patternPaint the Batik pattern paint to convert
	 * @return the converted pattern, or a clear colour for one whose transform leaves it no area
	 */
	static Paint convertPatternPaint(final PatternPaint patternPaint) {
		final Rectangle2D rect = patternPaint.getPatternRect();
		final Image image = new Tile(patternPaint.getGraphicsNode(), rect.getX(), rect.getY(), rect.getWidth(),
				rect.getHeight());

		// Create pattern transform including origin offset
		final var at = new AffineTransform(patternPaint.getPatternTransform());
		at.translate(rect.getX(), rect.getY());

		return at.getDeterminant() == 0 ? RGBAColor.create(0, 0, 0, 0) : new Pattern(image, at);
	}

	/**
	 * The tile of a pattern: the rectangle of the pattern's space that starts at {@code (x, y)}. The node keeps its own
	 * transform, which maps its content to that space (of patternContentUnits="objectBoundingBox", scaled to the size of
	 * the shape). The start of the tile was put into that transform, inside the scale and again at each use of the
	 * paint: a logo whose image fills a shape at x="0.08" was drawn 17 units to the left and lost its left end
	 * (2026-12-25, measured round 116 of COPPER 4, bloomnation.com).
	 */
	private record Tile(GraphicsNode node, double x, double y, double width, double height) implements Image {
		@Override
		public double getWidth() {
			return this.width;
		}

		@Override
		public double getHeight() {
			return this.height;
		}

		@Override
		public void drawTo(final GC gc) throws GraphicsException {
			SVGImage.draw(gc, this.node, this.width, this.height, this.x, this.y);
		}

		@Override
		public String getAltString() {
			return null;
		}
	}
}
