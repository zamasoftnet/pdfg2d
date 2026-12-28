package net.zamasoft.pdfg2d.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;

import org.apache.batik.gvt.CompositeGraphicsNode;
import org.junit.jupiter.api.Test;
import org.w3c.dom.svg.SVGPreserveAspectRatio;

import net.zamasoft.pdfg2d.gc.NoOpGC;
import net.zamasoft.pdfg2d.gc.RecorderGC;
import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.image.Image.Intrinsic;
import net.zamasoft.pdfg2d.gc.image.util.TransformedImage;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;

class ViewportPaintTest {

	private static SVGImage svg(Intrinsic intrinsic) {
		var box = new SVGImage.ViewBox(0, 0, 20, 10, SVGPreserveAspectRatio.SVG_PRESERVEASPECTRATIO_XMIDYMID, false);
		return new SVGImage(new CompositeGraphicsNode(), 20, 10, intrinsic, box);
	}

	/** A wider slice leaked outside the new viewport (2026-12-28). */
	@Test
	void slice() throws Exception {
		var fitted = assertInstanceOf(SVGImage.Fitted.class, svg(Intrinsic.RATIO).viewport(10, 10));
		assertEquals(-5, fitted.at().getTranslateX(), "Expected a centered horizontal crop");
		var recorder = new RecorderGC(null);
		fitted.drawTo(recorder);
		assertTrue(recorder.getPage().commands().stream().anyMatch(cmd -> cmd instanceof RecorderGC.Clip clip
				&& clip.shape().getBounds2D().equals(new Rectangle2D.Double(0, 0, 10, 10))),
				"Slice missed the viewport clip");
	}

	/** A zero-size SVG lost the ratio available from its viewBox (2026-12-28). */
	@Test
	void emptyRatio() throws Exception {
		Image image = svg(Intrinsic.EMPTY);
		assertFalse(image.keepsLengths(), "A viewBox scales its contents");
		var fitted = assertInstanceOf(SVGImage.Fitted.class, image.viewport(30, 30));
		assertEquals(Intrinsic.EMPTY, fitted.getIntrinsic(), "Sizing invented a natural width");
		assertEquals(3, fitted.at().getScaleX(), "Slice must use the viewBox height");
	}

	/** A wrapper forgot that a sizeless image needs layout at the destination size (2026-12-28). */
	@Test
	void absoluteLengths() throws Exception {
		var svg = new SVGImage(new CompositeGraphicsNode(), 300, 150, Intrinsic.NONE);
		var image = new TransformedImage(svg, AffineTransform.getScaleInstance(2, 2));
		assertTrue(image.keepsLengths(), "Lost fixed lengths inside scaled SVG");
	}

	/** An SVG stroke showed only one period of its reflected gradient (2026-12-28). */
	@Test
	void strokeGradient() throws Exception {
		var gc = new NoOpGC(null);
		var g = new SVGBridgeGraphics2D(gc);
		try {
			g.setPaint(new org.apache.batik.ext.awt.LinearGradientPaint(0, 0, 2, 0,
					new float[] { 0, 1 }, new Color[] { Color.RED, Color.BLUE },
					org.apache.batik.ext.awt.MultipleGradientPaint.REFLECT));
			g.draw(new Line2D.Double(0, 1, 10, 1));
			var ramp = assertInstanceOf(LinearGradient.class, gc.getStrokePaint());
			assertEquals(SpreadMethod.REFLECT, ramp.spread(), "Lost reflected stroke periods");
		} finally {
			g.dispose();
		}
	}

	/** A rounded SVG outline lost the dash offset on replay (2026-12-28). */
	@Test
	void roundedDash() throws Exception {
		var recorder = new RecorderGC(null);
		var g = new SVGBridgeGraphics2D(recorder);
		try {
			g.setStroke(new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10,
					new float[] { 2, 3 }, 1.5f));
			g.drawRoundRect(0, 0, 20, 10, 4, 4);
		} finally {
			g.dispose();
		}
		var phases = new java.util.ArrayList<Double>();
		recorder.getPage().drawTo(new NoOpGC(null) {
			@Override
			public void draw(java.awt.Shape shape) {
				if (shape instanceof RoundRectangle2D) {
					phases.add(getLinePhase());
				}
			}
		});
		assertEquals(java.util.List.of(1.5), phases, "Replay lost rounded outline or dash phase");
	}
}
