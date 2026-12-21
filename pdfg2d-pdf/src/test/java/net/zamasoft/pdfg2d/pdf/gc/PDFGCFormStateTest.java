package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import net.zamasoft.pdfg2d.gc.font.FontPolicyList.FontPolicy;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.paint.BlendMode;
import net.zamasoft.pdfg2d.gc.paint.CMYKColor;
import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.GrayColor;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.text.TextImpl;
import net.zamasoft.pdfg2d.pdf.font.cid.embedded.OpenTypeEmbeddedCIDFontSource;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/** Graphics state inherited by Form XObjects at Do. */
public class PDFGCFormStateTest {
	@FunctionalInterface
	private interface Drawing {
		void draw(PDFGC page, TextImpl text) throws Exception;
	}

	private static String render(final Drawing drawing) throws Exception {
		final var bytes = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(bytes);
		final var pdf = new PDFWriterImpl(builder, PDFParams.createDefault().withCompression(PDFParams.Compression.NONE));
		try (final var page = new PDFGC(pdf.nextPage(200, 200))) {
			final var source = new OpenTypeEmbeddedCIDFontSource(
					new File("../pdfg2d-demo/src/main/resources/ipaexm.ttf"), 0, FontStyle.Direction.LTR);
			final var style = new FontStyleImpl(FontFamilyList.create(source.getFontName()), 12,
					FontStyle.Style.NORMAL, FontStyle.Weight.W_400, FontStyle.Direction.LTR,
					new FontPolicyList(new FontPolicy[] { FontPolicy.EMBEDDED }));
			final var metrics = new FontMetricsImpl(pdf, source, style);
			final var text = new TextImpl(0, style, metrics);
			for (final char c : "AB".toCharArray()) {
				text.appendGlyph(new char[] { c }, 0, (byte) 1, metrics.getFont().toGID(c, FontFeatureSet.EMPTY));
			}
			text.pack();
			drawing.draw(page, text);
		}
		pdf.close();
		builder.close();
		return bytes.toString(StandardCharsets.ISO_8859_1);
	}

	private static String pageStream(final String pdf) {
		final int paint = pdf.indexOf("/T0 Do");
		assertTrue(paint >= 0, "Missing form invocation");
		return pdf.substring(pdf.lastIndexOf("stream", paint) + 6, pdf.indexOf("endstream", paint))
				.trim().replaceAll("\\s+", " ");
	}

	private static void drawGroup(final PDFGC page, final TextImpl text) {
		final var group = page.createGroupImage(40, 20);
		text.setLetterSpacing(0);
		group.drawText(text, 0, 15);
		page.drawImage(group.finish());
	}

	@Test
	public void groupResetsLetterSpacingAndRestoresPageState() throws Exception {
		final String page = pageStream(render((gc, text) -> {
			text.setLetterSpacing(1.5);
			gc.drawText(text, 10, 20);
			drawGroup(gc, text);
			gc.drawText(text, 10, 50);
		}));
		assertTrue(page.matches(".*1\\.5 Tc .*ET q .*cm 0 Tc /T0 Do Q .*Tf 0 Tc .*ET.*"), page);
	}

	@Test
	public void groupTextStartsBlackAfterWhiteFill() throws Exception {
		final String page = pageStream(render((gc, text) -> {
			gc.setFillPaint(GrayColor.WHITE);
			gc.fill(new Rectangle2D.Double(0, 0, 40, 20));
			drawGroup(gc, text);
		}));
		assertTrue(page.contains("1 g ") && page.contains("cm 0 g /T0 Do Q"), page);
	}

	@Test
	public void unchangedStateNeedsOnlyPlacement() throws Exception {
		assertEquals("q 40 0 0 20 0 180 cm /T0 Do Q", pageStream(render(PDFGCFormStateTest::drawGroup)));
	}

	@Test
	public void deferredFormKeepsFillAndAlphaButResetsSpacing() throws Exception {
		final String page = pageStream(render((gc, text) -> {
			gc.setFillPaint(GrayColor.WHITE);
			gc.setFillAlpha(.5f);
			text.setLetterSpacing(1.5);
			gc.drawText(text, 10, 20);
			text.setLetterSpacing(0);
			gc.drawDeferredForm(40, 20, form -> {
				form.drawText(text, 0, 15);
				return null;
			});
		}));
		assertTrue(page.matches("1 g /\\w+ gs .*1\\.5 Tc .*ET q 1 0 0 1 0 180 cm 0 Tc /T0 Do Q"), page);
	}

	@Test
	public void groupResetsStrokeAndTextModeButKeepsTransparency() throws Exception {
		final String pdf = render((gc, text) -> {
			gc.setLineWidth(3);
			gc.setLineCap(GC.LineCap.ROUND);
			gc.setLineJoin(GC.LineJoin.BEVEL);
			gc.setLinePattern(new double[] { 3, 2 });
			gc.setStrokePaint(CMYKColor.create(1, 0, 0, 0, CMYKColor.OVERPRINT_STANDARD));
			gc.setStrokeAlpha(.25f);
			gc.setFillAlpha(.5f);
			gc.setBlendMode(BlendMode.MULTIPLY);
			gc.setTextMode(GC.TextMode.STROKE);
			gc.drawText(text, 10, 20);
			drawGroup(gc, text);
		});
		final String page = pageStream(pdf);
		assertTrue(page.matches(".*1 Tr .*cm 1 w 2 J 0 j \\[ ?\\] 0 d 0 G /\\w+ gs 0 Tr /T0 Do Q"), page);
		// The group's opacity and blend mode composite the whole group (the viewer resets them inside).
		assertTrue(pdf.contains("/BM /Multiply /OP false /op false"), "Expected the caller's blend mode, no overprint");
		assertTrue(!pdf.contains("/CA 1 /ca 1 /BM /Normal"), "Expected no reset of the group's transparency");
	}

	@Test
	public void deferredFormClearsSoftMaskButKeepsGradientAndFillAlpha() throws Exception {
		final String pdf = render((gc, text) -> {
			gc.setFillPaint(new LinearGradient(0, 0, 40, 0, new double[] { 0, 1 },
					new Color[] { RGBAColor.create(0, 0, 0, 0), GrayColor.BLACK }, new AffineTransform()));
			gc.setFillAlpha(.5f);
			gc.setBlendMode(BlendMode.MULTIPLY);
			gc.drawDeferredForm(40, 20, form -> {
				form.drawText(text, 0, 15);
				return null;
			});
		});
		final String page = pageStream(pdf);
		assertTrue(page.matches(".*scn /\\w+ gs /\\w+ gs q .*cm /\\w+ gs /\\w+ gs /T0 Do Q"), page);
		assertTrue(pdf.contains("/SMask /None"), "Expected a soft mask reset");
		assertTrue(pdf.contains("/CA 1 /ca 0.5 /BM /Normal"), "Expected the page's fill alpha");
	}
}
