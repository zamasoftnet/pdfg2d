package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.paint.RadialGradient;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * The soft mask of a gradient with alpha lies where its colors do whatever transform is current when it is set
 * (2026-12-01). The mask's group is painted in the space in effect when the ExtGState is set; its shading pattern was
 * made for the default space, so the alpha moved with every {@code cm} before it (FolioJet's page margins moved the
 * transparent part of a radial gradient out of its circle). Its pattern now leaves the CTM out and its bounding box is
 * the page through the inverse of the CTM; it has no matrix of its own, which PDFBox does not apply to a soft mask.
 */
public class SoftMaskTransformTest {
	private static String render(final AffineTransform transform) throws Exception {
		final var bytes = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(bytes);
		final var pdf = new PDFWriterImpl(builder,
				PDFParams.createDefault().withCompression(PDFParams.Compression.NONE)
						.withVersion(PDFParams.Version.V_1_7));
		try (final var gc = new PDFGC(pdf.nextPage(300, 200))) {
			if (transform != null) {
				gc.transform(transform);
			}
			gc.setFillPaint(new RadialGradient(0, 0, 50, 0, 0, new double[] { 0, 1 },
					new Color[] { RGBAColor.create(1, 0, 0, 0), RGBColor.create(1, 0, 0) }, new AffineTransform()));
			gc.fill(new Rectangle2D.Double(0, 0, 100, 50));
		}
		pdf.close();
		builder.close();
		return new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);
	}

	/** The mask's group: its bounding box. */
	private static final Pattern GROUP_BBOX = Pattern
			.compile("/BBox\\s*\\[\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\]([\\s\\S]*?)/Group");

	/** The gray shading pattern of the mask: its matrix. */
	private static final Pattern GRAY_PATTERN = Pattern.compile(
			"/PatternType\\s+2\\s*/Matrix\\s*\\[([^\\]]*)\\]\\s*/Shading\\s+(\\d+)\\s+0\\s+R");

	@Test
	public void testTranslatedMaskLeavesTheTransformOut() throws Exception {
		final String raw = render(AffineTransform.getTranslateInstance(20, 30));
		final var m = GROUP_BBOX.matcher(raw);
		assertTrue(m.find(), raw);
		// translate(20, 30) top-left origin is translate(20, -30) in PDF space: the page through its inverse
		assertEquals("-20 30 280 230", m.group(1) + " " + m.group(2) + " " + m.group(3) + " " + m.group(4), raw);
		assertFalse(m.group(5).contains("/Matrix"), m.group(5));
		// the color's pattern takes the transform, the mask's does not
		final var p = GRAY_PATTERN.matcher(raw);
		final java.util.List<String> matrices = new java.util.ArrayList<>();
		while (p.find()) {
			matrices.add(p.group(1).trim().replaceAll("\\s+", " "));
		}
		assertEquals(java.util.Set.of("1 0 0 -1 20 170", "1 0 0 -1 0 200"), new java.util.HashSet<>(matrices), raw);
	}

	@Test
	public void testUntransformedMaskCoversThePage() throws Exception {
		final String raw = render(null);
		final var m = GROUP_BBOX.matcher(raw);
		assertTrue(m.find(), raw);
		assertEquals("0 0 300 200", m.group(1) + " " + m.group(2) + " " + m.group(3) + " " + m.group(4), raw);
	}
}
