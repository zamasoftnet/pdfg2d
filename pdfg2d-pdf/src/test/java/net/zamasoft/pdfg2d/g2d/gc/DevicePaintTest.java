package net.zamasoft.pdfg2d.g2d.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.AlphaComposite;
import java.awt.TexturePaint;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.g2d.image.RasterImageImpl;
import net.zamasoft.pdfg2d.g2d.util.G2DUtils;
import net.zamasoft.pdfg2d.gc.NoOpGC;
import net.zamasoft.pdfg2d.gc.RecorderGC;
import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.paint.RadialGradient;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;

class DevicePaintTest {

	private final BufferedImage pixels = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
	private final G2DGC gc = new G2DGC(pixels.createGraphics(), null);
	private static final Color HALF = RGBAColor.create(1, 0, 0, .5f);
	private static final Rectangle2D BOX = new Rectangle2D.Double(0, 0, 16, 16);
	private static final Line2D LINE = new Line2D.Double(0, 8, 16, 8);

	@AfterEach
	void dispose() {
		gc.getGraphics2D().dispose();
	}

	private int alpha(int x, int y) {
		return pixels.getRGB(x, y) >>> 24;
	}

	/** The alpha in the paint darkened the explicit alpha again (2026-12-28). */
	@Test
	void alphaOverride() throws Exception {
		gc.setFillPaint(HALF);
		gc.setFillAlpha(.75f);
		gc.fill(BOX);
		assertEquals(191, alpha(4, 4), 1, "Fill alpha must replace paint alpha");
	}

	/** The recorder reported stale opacity after a change of paint (2026-12-28). */
	@Test
	void recordedAlpha() throws Exception {
		for (var target : new NoOpGC[] { new NoOpGC(null), new RecorderGC(null) }) {
			target.setStrokePaint(HALF);
			target.setFillPaint(HALF);
			assertEquals(.5f, target.getStrokeAlpha(), "Stale stroke alpha");
			assertEquals(.5f, target.getFillAlpha(), "Stale fill alpha");
			target.setFillPaint(RGBColor.BLACK);
			assertEquals(1f, target.getFillAlpha(), "Opaque fill inherited translucent alpha");
		}
	}

	/** The underlying pen kept the inner color after restore (2026-12-28). */
	@Test
	void restoredPaint() throws Exception {
		gc.setStrokePaint(RGBColor.create(1, 0, 0));
		try (var state = gc.begin()) {
			gc.setStrokePaint(RGBColor.BLACK);
			gc.draw(new Line2D.Double(0, 1, 16, 1));
		}
		gc.draw(LINE);
		assertEquals(0xffff0000, pixels.getRGB(4, 8), "Restored stroke should be red");
	}

	/** Replacing the transform lost the composite before the SVG was painted (2026-12-28). */
	@Test
	void bridgeReset() throws Exception {
		try (var state = gc.begin()) {
			var g = new BridgeGraphics2D(gc);
			try {
				g.setComposite(AlphaComposite.SrcOver.derive(.25f));
				g.setTransform(AffineTransform.getTranslateInstance(2, 1));
				g.fill(BOX);
				assertEquals(64, alpha(4, 4), 1, "Transform reset made the fill opaque");
			} finally {
				g.dispose();
			}
		}
	}

	private static Pattern tile(double scale) {
		var pixel = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
		pixel.setRGB(0, 0, 0xff00ff00);
		return new Pattern(new RasterImageImpl(pixel), AffineTransform.getScaleInstance(scale, scale));
	}

	/** The tile scale enlarged the pen and covered adjacent text (2026-12-28). */
	@Test
	void patternWidth() throws Exception {
		gc.setStrokePaint(tile(5));
		gc.setLineWidth(2);
		gc.draw(LINE);
		assertEquals(255, alpha(6, 8), "Missing pattern stroke");
		assertEquals(0, alpha(6, 5), "Pattern scale leaked into stroke width");
	}

	/** Fractional tiles left a clear edge when enlarged (2026-12-28). */
	@Test
	void deviceTile() throws Exception {
		var recorder = new RecorderGC.RecorderGroupImageGC(null, 2.25, 1.25);
		recorder.setFillPaint(RGBColor.BLACK);
		recorder.fill(new Rectangle2D.Double(0, 0, 2.25, 1.25));
		gc.transform(AffineTransform.getScaleInstance(2, 2));
		var paint = new Pattern(recorder.finish(), AffineTransform.getScaleInstance(2, 2));
		var image = ((TexturePaint) G2DUtils.toAwtPaint(paint, gc)).getImage();
		assertEquals(9, image.getWidth(), "Tile missed device or pattern scale");
		assertEquals(5, image.getHeight(), "Tile height lost device pixels");
		assertEquals(255, image.getRGB(8, 4) >>> 24, "Clear corner makes a seam");
	}

	/** Clipping before a filter lost the shadow cast into a box (2026-12-28). */
	@Test
	void filterSource() throws Exception {
		gc.clip(new Rectangle2D.Double(8, 0, 8, 16));
		var layer = gc.createFilterGroup(16, 16);
		layer.setFillPaint(RGBColor.BLACK);
		layer.fill(BOX);
		var image = layer.finish();
		assertFalse(gc.getGraphics2D().getClip().contains(2, 2), "Filter creation cleared the parent clip");
		gc.getGraphics2D().setClip(null);
		gc.drawImage(image);
		assertEquals(255, alpha(2, 2), "Filter source lost pixels outside the parent clip");
	}

	/** A focus outside the circle painted pixels behind the cone (2026-12-28). */
	@Test
	void outsideCone() throws Exception {
		gc.setFillPaint(new RadialGradient(10, 8, 3, 3, 8, new double[] { 0, 1 },
				new Color[] { RGBColor.BLACK, RGBColor.create(1, 1, 1) }, new AffineTransform()));
		gc.fill(BOX);
		assertEquals(255, alpha(10, 8), "Cone lost its center");
		assertEquals(0, alpha(1, 8), "Area behind the focus must be transparent");
		assertEquals(0, alpha(5, 1), "Area beside the cone must be transparent");
	}

	/** A glyph translation restarted the gradient at each letter (2026-12-28). */
	@Test
	void anchoredPaint() throws Exception {
		var own = AffineTransform.getScaleInstance(2, 3);
		var ramp = new LinearGradient(0, 0, 2, 0, new double[] { 0, 1 },
				new Color[] { RGBColor.BLACK, HALF }, own, SpreadMethod.REFLECT);
		var glyph = AffineTransform.getTranslateInstance(7, 3);
		var adjusted = (LinearGradient) ramp.under(glyph);
		var effective = new AffineTransform(glyph);
		effective.concatenate(adjusted.transform());
		assertEquals(own, effective, "Glyph placement moved the gradient");
		assertEquals(SpreadMethod.REFLECT, adjusted.spread(), "Adjustment dropped the repeat mode");
	}

	/** A singular SVG transform turned a finite clip into no clip (2026-12-28). */
	@Test
	void singularClip() throws Exception {
		try (var state = gc.begin()) {
			var g = new BridgeGraphics2D(gc);
			try {
				g.setClip(0, 0, 5, 5);
				g.setTransform(AffineTransform.getScaleInstance(0, 1));
				gc.getGraphics2D().setTransform(new AffineTransform());
				var clip = gc.getGraphics2D().getClip();
				assertTrue(clip != null && clip.getBounds2D().isEmpty(), "Collapsed clip should hide everything");
			} finally {
				g.dispose();
			}
		}
	}
}
