package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.paint.RadialGradient;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.pdf.params.TaggedParams;

class PaintAndFormTest {

	private static final Color BLACK = RGBColor.BLACK;
	private static final Color WHITE = RGBColor.create(1, 1, 1);

	private static void layer(PDFGC gc) {
		var layer = gc.createGroupImage(31, 17);
		layer.fill(PageStrokeTest.box());
		gc.drawImage(layer.finish());
	}

	/** A PDF 1.3 layer failed instead of producing a plain form (2026-12-28). */
	@Test
	void plainForm() throws Exception {
		var params = PDFParams.createDefault().withVersion(PDFParams.Version.V_1_3);
		String pdf = PageStrokeTest.pdf(params, PaintAndFormTest::layer);
		assertTrue(pdf.contains("/Subtype /Form"), "Missing layer form");
		assertFalse(pdf.contains("/Transparency"), "Transparency is forbidden in PDF 1.3");
	}

	/** Scaling a layer to a unit square collapsed its pattern (2026-12-28). */
	@Test
	void layerScale() throws Exception {
		String pdf = PageStrokeTest.pdf(PaintAndFormTest::layer);
		assertTrue(pdf.contains("/Transparency"), "Missing transparency group");
		assertFalse(pdf.contains("/Matrix"), "A form must retain its local coordinate system");
		assertFalse(pdf.contains("31 0 0 17 0 183 cm"), "Layer was scaled like an image");
	}

	/** Loose text in a layer was announced as an image (2026-12-28). */
	@Test
	void layerText() throws Exception {
		String pdf = PageStrokeTest.pdf(PDFParams.createDefault().withTagged(TaggedParams.TAGGED),
				PaintAndFormTest::layer);
		assertTrue(pdf.contains("/S /P "), "Unlabelled layer should stay in a paragraph");
		assertFalse(pdf.contains("/S /Figure"), "Layer acquired a spurious image description");
	}

	/** Moving an external focus inside the circle covered the area outside the cone (2026-12-28). */
	@Test
	void radialFocus() throws Exception {
		String pdf = PageStrokeTest.pdf(gc -> {
			gc.setFillPaint(new RadialGradient(5, 6, 4, 12, 6, new double[] { 0, 1 },
					new Color[] { BLACK, WHITE }, new AffineTransform()));
			gc.fill(PageStrokeTest.box());
		});
		assertTrue(pdf.matches("(?s).*?/Coords \\[ *12 6 0 5 6 4 *\\].*"), "Focus was clamped to the circle");
	}

	private static String repeat(double[] stops, Color... colors) throws Exception {
		return PageStrokeTest.pdf(gc -> {
			gc.setFillPaint(new LinearGradient(0, 0, 4, 0, stops, colors, new AffineTransform(), SpreadMethod.REPEAT));
			gc.fill(PageStrokeTest.box());
		});
	}

	/** Only one period of a repeating ramp was shaded (2026-12-28). */
	@Test
	void ramp() throws Exception {
		String pdf = repeat(new double[] { 0, 1 }, BLACK, WHITE);
		assertTrue(pdf.contains("/PatternType 1") && pdf.contains("/ShadingType 2"), "Missing tiled axial shading");
	}

	/** Hard stops blurred into a sampled ramp (2026-12-28). */
	@Test
	void stripes() throws Exception {
		String pdf = repeat(new double[] { 0, .5, .5, 1 }, BLACK, BLACK, WHITE, WHITE);
		assertTrue(pdf.contains("/PatternType 1") && pdf.contains(" re f "), "Missing painted stripe tile");
		assertFalse(pdf.contains("/ShadingType"), "Hard edges should not be interpolated");
	}

	/** A transparent fill gradient masked an opaque stroke (2026-12-28). */
	@Test
	void idleMask() throws Exception {
		String pdf = PageStrokeTest.pdf(gc -> {
			gc.setFillPaint(new LinearGradient(0, 0, 4, 0, new double[] { 0, 1 },
					new Color[] { RGBAColor.create(0, 0, 0, 0), WHITE }, new AffineTransform()));
			gc.draw(PageStrokeTest.box());
		});
		assertFalse(pdf.contains("/SMask <<"),
				"An unused fill masked the stroke");
	}

	/** Rounding fractional tile steps shifted each successive copy (2026-12-28). */
	@Test
	void step() throws Exception {
		String pdf = PageStrokeTest.pdf(gc -> {
			try (var tile = gc.getPdfWriter().createTilingPattern(7.125, 5.375, 200, new AffineTransform())) {
				new PDFGC(tile).fill(PageStrokeTest.box());
			}
		});
		assertTrue(pdf.contains("/XStep 7.125 ") && pdf.contains("/YStep 5.375 "), "Fractional tile period changed");
	}

	/** Restoring a gradient stroke left the temporary color on the next rule (2026-12-28). */
	@Test
	void strokeRestore() throws Exception {
		String pdf = PageStrokeTest.pdf(gc -> {
			gc.setStrokePaint(new LinearGradient(0, 0, 4, 0, new double[] { 0, 1 },
					new Color[] { BLACK, WHITE }, new AffineTransform()));
			gc.draw(PageStrokeTest.box());
			try (var state = gc.begin()) {
				gc.setStrokePaint(WHITE);
				gc.draw(new Line2D.Double(0, 20, 20, 20));
			}
			gc.draw(new Line2D.Double(0, 30, 20, 30));
		});
		assertTrue(pdf.matches("(?s).*?/Pattern CS /(\\w+) SCN .*?/Pattern CS /\\1 SCN 0 170 m .*"),
				"Missing restored gradient before second rule");
	}
}
