package net.zamasoft.pdfg2d.pdf.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.awt.geom.AffineTransform;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * The tiling pattern's matrix when the pattern is turned a quarter (2026-11-28, Inkscape's filters.svg): with no
 * vertical scale the phase term was {@code pageHeight % 0}, NaN, written into the PDF (an assertion in the tests).
 */
public class TilingPatternMatrixTest {
	private static final Pattern MATRIX = Pattern.compile("/Matrix\\s*\\[([^\\]]*)\\]");

	private static double[] matrix(final AffineTransform at) throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(buff);
		final var pdf = new PDFWriterImpl(builder, PDFParams.createDefault().withCompression(PDFParams.Compression.NONE));
		pdf.nextPage(200, 300).close();
		pdf.createTilingPattern(2, 1, 300, at).close();
		pdf.close();
		builder.close();
		final var raw = new String(buff.toByteArray(), StandardCharsets.ISO_8859_1);
		final var m = MATRIX.matcher(raw);
		assertFalse(!m.find(), raw);
		final String[] parts = m.group(1).trim().split("\\s+");
		final double[] values = new double[parts.length];
		for (int i = 0; i < parts.length; ++i) {
			values[i] = Double.parseDouble(parts[i]);
		}
		return values;
	}

	@Test
	public void testQuarterTurnWritesTheMirroredTranslation() throws Exception {
		final double[] m = matrix(new AffineTransform(0, 0.5, -0.5, 0, 20, 15));
		assertEquals(6, m.length);
		assertEquals(0, m[3], 1e-9);
		// no vertical period: the plain mirror, page height less the translation
		assertEquals(300 - 15, m[5], 1e-3);
	}

	@Test
	public void testAxisAlignedKeepsThePhase() throws Exception {
		// a tile 1 high at scale 0.5: the period is 0.5, 300 % 0.5 = 0
		assertEquals(-15, matrix(new AffineTransform(0.5, 0, 0, 0.5, 20, 15))[5], 1e-3);
		// at scale 0.7: 300 % 0.7 = 0.4
		assertEquals(-15 + 300 % 0.7, matrix(new AffineTransform(0.7, 0, 0, 0.7, 20, 15))[5], 1e-3);
	}

	/**
	 * The scale is not rounded to 2 places (2026-12-08, real-site round 22, extension.unh.edu: 0.625 was written 0.63
	 * and a repeated SVG icon drifted from its phase by a third of a tile).
	 */
	@Test
	public void testScaleKeepsItsPrecision() throws Exception {
		final double[] m = matrix(new AffineTransform(0.625, 0, 0, 0.625, 20, 15));
		assertEquals(0.625, m[0], 1e-6);
		assertEquals(0.625, m[3], 1e-6);
	}
}
