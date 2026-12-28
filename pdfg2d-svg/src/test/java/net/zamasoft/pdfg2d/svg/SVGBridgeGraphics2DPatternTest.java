package net.zamasoft.pdfg2d.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

import org.apache.batik.gvt.CompositeGraphicsNode;
import org.apache.batik.gvt.PatternPaint;
import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;

/** The transform of an SVG pattern (2026-12-26). */
class SVGBridgeGraphics2DPatternTest {
	private static Paint convert(final AffineTransform at) {
		return SVGBridgeGraphics2D.convertPatternPaint(
				new PatternPaint(new CompositeGraphicsNode(), new Rectangle2D.Double(2, 3, 16, 10), false, at));
	}

	/** A quarter turn has no scale in its matrix; it is a pattern as any other. */
	@Test
	void turnedAQuarter() {
		final Pattern pattern = assertInstanceOf(Pattern.class, convert(AffineTransform.getQuadrantRotateInstance(1)));
		assertEquals(new AffineTransform(0, 1, -1, 0, -3, 2), pattern.getTransform());
		assertEquals(16, pattern.getImage().getWidth());
	}

	/** One without an area paints nothing. */
	@Test
	void flattened() {
		for (final var at : new AffineTransform[] { AffineTransform.getScaleInstance(0, 1),
				AffineTransform.getScaleInstance(1, 0), new AffineTransform(1, 1, 1, 1, 0, 0) }) {
			assertEquals(0f, assertInstanceOf(RGBAColor.class, convert(at)).getAlpha(), at.toString());
		}
	}
}
