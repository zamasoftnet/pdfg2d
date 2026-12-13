package net.zamasoft.pdfg2d.svg;

import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.IOException;

import org.apache.batik.gvt.GraphicsNode;
import org.apache.batik.gvt.filter.GraphicsNodeRable8Bit;

import net.zamasoft.pdfg2d.g2d.gc.BridgeGraphics2D;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.pdf.PDFGraphicsOutput;
import net.zamasoft.pdfg2d.pdf.gc.PDFGC;
import net.zamasoft.pdfg2d.pdf.gc.PDFGroupImage;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;

/**
 * A filter for rendering graphics nodes with transparency in PDF output.
 * 
 * <p>
 * This class wraps a graphics node and handles its rendering through a PDF
 * transparency group when the output supports it (PDF 1.4+). For unsupported
 * PDF versions or non-PDF outputs, it falls back to Batik's default
 * rasterization.
 * 
 * <p>
 * Transparency groups are required for correct rendering of partially
 * transparent elements in PDF documents.
 * 
 * @since 1.0
 */
class PDFTransparencyRable extends GraphicsNodeRable8Bit {

	/** Whether to force vector output regardless of PDF version. */
	private final boolean forceVector;

	/**
	 * Creates a new PDF graphics node filter.
	 *
	 * @param node        the graphics node to wrap
	 * @param forceVector true to force vector output (bypass version checks)
	 */
	PDFTransparencyRable(final GraphicsNode node, final boolean forceVector) {
		super(node);
		this.forceVector = forceVector;
	}

	/**
	 * Paints this node to the graphics context.
	 * 
	 * <p>
	 * If the graphics context is a PDF context with transparency support
	 * (PDF 1.4+, excluding PDF/A-1b and PDF/X-1a), the node is rendered
	 * through a transparency group. Otherwise, falls back to default rendering.
	 *
	 * @param g2d the graphics context to paint to
	 * @return true if painting was handled, false to use default rendering
	 */
	@Override
	public boolean paintRable(final Graphics2D g2d) {
		// Check if we're rendering to a PDF-capable context
		if (!(g2d instanceof final BridgeGraphics2D bridgeG2d)) {
			return super.paintRable(g2d);
		}

		final GC gc = bridgeG2d.getGC();
		if (!(gc instanceof final PDFGC pdfGc)) {
			return super.paintRable(g2d);
		}

		try {
			final PDFGraphicsOutput pdfOutput = pdfGc.getPDFGraphicsOutput();

			// Check PDF version for transparency support
			if (!this.forceVector) {
				final var pdfVersion = pdfOutput.getPdfWriter().getParams().version();
				if (!supportsTransparency(pdfVersion)) {
					// Fall back to rasterization for unsupported versions
					return super.paintRable(g2d);
				}
			}

			// Render through a transparency group
			renderWithTransparencyGroup(g2d, pdfOutput, gc);

		} catch (final IOException e) {
			throw new RuntimeException("Failed to render PDF transparency group", e);
		}

		return true;
	}

	/**
	 * Checks if the PDF version supports transparency groups.
	 *
	 * @param version the PDF version
	 * @return true if transparency is supported
	 */
	private boolean supportsTransparency(final PDFParams.Version version) {
		// PDF 1.4+ supports transparency, but PDF/A-1b, PDF/X-1a and PDF/X-3 do not
		return version.allowsTransparency();
	}

	/**
	 * Renders the graphics node through a PDF transparency group.
	 *
	 * @param g2d       the original graphics context
	 * @param pdfOutput the PDF output
	 * @param gc        the graphics context
	 * @throws IOException if an I/O error occurs
	 */
	private void renderWithTransparencyGroup(final Graphics2D g2d,
			final PDFGraphicsOutput pdfOutput, final GC gc) throws IOException {
		// The group spans where the node paints, in the node's own space (2026-12-12, the Anatomy figure of
		// ark-ui.com/docs/components/accordion). It spanned the page's size in that space: a translucent label in a
		// 1456-unit SVG was cut at 595 units and its arrows dropped, as was anything left of or above the origin.
		// Within the clip of the drawing, not the raster bounds the bridge reports with it (codex review: a translucent
		// shape past the right of an SVG of overflow: visible was cut where those bounds end)
		final Rectangle2D painted = groupArea(this.getBounds2D(),
				g2d instanceof BridgeGraphics2D bridge ? bridge.getDrawingClip() : g2d.getClip());
		if (painted == null) {
			return;
		}
		// widened by a unit on each side: the writer rounds the box and the placement
		final Rectangle2D area = new Rectangle2D.Double(painted.getX() - 1, painted.getY() - 1, painted.getWidth() + 2,
				painted.getHeight() + 2);
		try (final PDFGroupImage groupImage = pdfOutput.getPdfWriter()
				.createGroupImage(area.getWidth(), area.getHeight())) {

			final var gc2 = new PDFGC(groupImage);
			try (final var gcState = gc2.begin()) {

				// The SVG bridge, as SVGImage draws with: the plain one knows neither Batik's gradient classes nor its
				// pattern paint, and everything filled with them inside an element with opacity was painted black
				// (2026-12-07, the Inkscape logo's highlights)
				final BridgeGraphics2D g2d2 = new SVGBridgeGraphics2D(gc2, g2d.getDeviceConfiguration());
				// the group draws with the hints in force (antialiasing, as SVGImage sets it, 2026-11-26)
				g2d2.setRenderingHints(g2d.getRenderingHints());
				// The group is drawn in the space g2d draws in now: its device pixels per unit are what g2d's transform
				// (device scale included) gives, so that a filter inside rasterizes as finely (2026-11-26)
				final AffineTransform device = g2d.getTransform();
				final double scale = SVGImage.maxScale(device);
				if (scale > 0 && Double.isFinite(scale)) {
					g2d2.setDeviceScale(scale);
				}
				g2d2.translate(-area.getX(), -area.getY());
				final var gn = getGraphicsNode();

				try {
					if (getUsePrimitivePaint()) {
						gn.primitivePaint(g2d2);
					} else {
						gn.paint(g2d2);
					}
				} finally {
					// closes the GC states of the children Batik left open, before gcState closes its own
					// (BridgeGraphics2D no longer closes them from the finalizer, 2026-11-26)
					g2d2.dispose();
				}
			}
			try (final var placed = gc.begin()) {
				gc.transform(AffineTransform.getTranslateInstance(area.getX(), area.getY()));
				gc.drawImage(groupImage);
			}
		}
	}

	/**
	 * Where the group spans, in the node's space: its bounds, within the clip of the drawing. Null where nothing is
	 * painted.
	 */
	static Rectangle2D groupArea(final Rectangle2D bounds, final Shape clip) {
		if (bounds == null || bounds.isEmpty()) {
			return null;
		}
		Rectangle2D area = bounds;
		if (clip != null) {
			final Rectangle2D clipBounds = clip.getBounds2D();
			if (!clipBounds.intersects(bounds)) {
				return null;
			}
			area = bounds.createIntersection(clipBounds);
		}
		final double x = area.getX(), y = area.getY(), w = area.getWidth(), h = area.getHeight();
		if (!(w > 0) || !(h > 0) || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(w)
				|| !Double.isFinite(h)) {
			return null;
		}
		return area;
	}
}
