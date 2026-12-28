package net.zamasoft.pdfg2d.pdf.font.cid.embedded;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.FontMetricsImpl;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.text.TextImpl;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.font.PDFFont;
import net.zamasoft.pdfg2d.pdf.gc.PDFGC;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

class SearchableGlyphTest {

	private static final File ICONS = new File("../pdfg2d-demo/src/main/resources/ligature-icons.ttf");

	private interface Drawing {
		void draw(PDFWriterImpl writer, PDFGC gc) throws Exception;
	}

	private static String render(Drawing drawing) throws Exception {
		var bytes = new ByteArrayOutputStream();
		var params = PDFParams.createDefault().withCompression(PDFParams.Compression.NONE);
		try (var out = new StreamFragmentedOutput(bytes); var writer = new PDFWriterImpl(out, params)) {
			try (var gc = new PDFGC(writer.nextPage(100, 100))) {
				drawing.draw(writer, gc);
			}
		}
		return bytes.toString(StandardCharsets.ISO_8859_1).replaceAll("\\s+", " ");
	}

	/** A long ligature used only the first character in its ToUnicode destination (2026-12-28). */
	@Test
	void iconName() throws Exception {
		String pdf = render((writer, gc) -> {
			var source = new OpenTypeEmbeddedCIDFontSource(ICONS, 0, Direction.LTR);
			var font = (OpenTypeEmbeddedCIDFont) writer.useFont(source);
			long result = font.getLongLigature(font.toGID('a'), "bc".toCharArray(), 0, 2, FontFeatureSet.EMPTY);
			assertEquals(3, (int) result, "Fixture must form the abc icon");
			var page = gc.getPDFGraphicsOutput();
			page.useResource("Font", font.getName());
			page.writeOperator("BT");
			page.writeName(font.getName());
			page.writeInt(12);
			page.writeOperator("Tf");
			page.writeBytes16((int) (result >>> 32));
			page.writeOperator("Tj");
			page.writeOperator("ET");
		});
		assertTrue(pdf.contains("<006100620063>"), "ToUnicode omitted the suffix of abc");
	}

	// Stand in for a layered glyph without installing a color font.
	private static OpenTypeEmbeddedCIDFontSource colors() throws Exception {
		return new OpenTypeEmbeddedCIDFontSource(ICONS, 0, Direction.LTR) {
			@Override
			public PDFFont createFont(String name, ObjectRef ref, OpenTypeEmbeddedCIDFontSubset subset) {
				return new OpenTypeEmbeddedCIDFont(this, name, ref, subset) {
					@Override
					public boolean isColorGlyph(int gid) {
						return true;
					}

					@Override
					public void drawColorGlyph(GC gc, int gid, AffineTransform at) {
						gc.fill(new Rectangle2D.Double(0, 0, 2, 2));
					}
				};
			}
		};
	}

	/** A color glyph lost its search text or exposed it twice with a shadow (2026-12-28). */
	@Test
	void colorShadow() throws Exception {
		String pdf = render((writer, gc) -> {
			var text = letter(writer, colors());
			try (var shadow = gc.beginArtifactScope()) {
				gc.drawText(text, 6, 16);
			}
			gc.drawText(text, 5, 15);
		});
		assertEquals(1, pdf.split("BT 3 Tr ", -1).length - 1, "Expected one invisible copy of the painted letter");
	}

	private static TextImpl letter(PDFWriterImpl writer, OpenTypeEmbeddedCIDFontSource source) throws Exception {
		var style = new FontStyleImpl(FontFamilyList.SERIF, 12, Style.NORMAL, Weight.W_400, Direction.LTR,
				new FontPolicyList(new FontPolicyList.FontPolicy[] { FontPolicyList.FontPolicy.EMBEDDED }));
		var metrics = new FontMetricsImpl(writer, source, style);
		var text = new TextImpl(0, style, metrics);
		text.appendGlyph(new char[] { 'a' }, 0, (byte) 1, metrics.getFont().toGID('a'));
		text.pack();
		return text;
	}

	/** A dormant transparent stroke clipped filled letters (2026-12-28). */
	@Test
	void textMask() throws Exception {
		String pdf = render((writer, gc) -> {
			gc.setStrokePaint(new LinearGradient(0, 0, 5, 0, new double[] { 0, 1 },
					new Color[] { RGBAColor.create(0, 0, 0, 0), RGBColor.BLACK }, new AffineTransform()));
			gc.drawText(letter(writer, new OpenTypeEmbeddedCIDFontSource(ICONS, 0, Direction.LTR)), 10, 20);
		});
		assertTrue(pdf.contains(" BT "), "Expected visible text");
		assertFalse(pdf.contains("/SMask <<"), "An unused gradient masked text");
	}

	/** Moving the text origin also moved the page gradient (2026-12-28). */
	@Test
	void textGradient() throws Exception {
		var canvas = new java.awt.image.BufferedImage(50, 30, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		var graphics = canvas.createGraphics();
		try (var out = new StreamFragmentedOutput(new ByteArrayOutputStream()); var writer = new PDFWriterImpl(out)) {
			var gc = new net.zamasoft.pdfg2d.g2d.gc.G2DGC(graphics, null);
			gc.setFillPaint(new LinearGradient(0, 0, 20, 0, new double[] { 0, 1 },
					new Color[] { RGBColor.BLACK, RGBColor.create(1, 1, 1) }, new AffineTransform()));
			var source = new OpenTypeEmbeddedCIDFontSource(
					new File("../pdfg2d-demo/src/main/resources/ipaexm.ttf"), 0, Direction.LTR);
			gc.drawText(letter(writer, source), 25, 20);
		} finally {
			graphics.dispose();
		}
		int[] pixels = canvas.getRGB(0, 0, 50, 30, null, 0, 50);
		assertTrue(java.util.Arrays.stream(pixels).anyMatch(p -> p == 0xffffffff),
				"Letter beyond the last stop should be white");
	}
}
