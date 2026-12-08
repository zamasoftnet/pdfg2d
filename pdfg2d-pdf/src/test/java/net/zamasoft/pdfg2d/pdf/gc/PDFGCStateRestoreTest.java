package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.g2d.gc.BridgeGraphics2D;
import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * Reusable graphics-state snapshots (2026-12-08, round 20, Gradle Java platform compatibility:
 * the gradient elephant disappeared while the black lettering remained).
 */
public class PDFGCStateRestoreTest {
	private static final double PAGE_HEIGHT = 841.89;
	private static final Rectangle2D SHAPE = new Rectangle2D.Double(0, 0, 10, 10);

	@FunctionalInterface
	private interface Drawing {
		void draw(PDFGC gc) throws Exception;
	}

	private static String render(final Drawing drawing) throws Exception {
		final var bytes = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(bytes);
		final var pdf = new PDFWriterImpl(builder,
				PDFParams.createDefault().withCompression(PDFParams.Compression.NONE));
		try (final var gc = new PDFGC(pdf.nextPage(595.28, PAGE_HEIGHT))) {
			drawing.draw(gc);
		}
		pdf.close();
		builder.close();
		return new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);
	}

	@Test
	public void testRepeatedResetPreservesNonIdentityTransformAndNestedState() throws Exception {
		render(gc -> {
			final var base = new AffineTransform(.75, .125, -.25, .5, 46.5, 43.5);
			final var delta = new AffineTransform(.2, .05, .1, .3, 7, 11);
			final var expected = new AffineTransform(base);
			expected.concatenate(delta);
			gc.transform(base);
			try (final var outer = gc.begin()) {
				for (int i = 0; i < 4; ++i) {
					gc.resetState();
					assertEquals(base, gc.getTransform(), "reset " + i);
					gc.transform(delta);
					assertEquals(expected, gc.getTransform(), "transform " + i);
					if (i % 2 == 0) {
						try (final var inner = gc.begin()) {
							gc.resetState();
							gc.transform(AffineTransform.getScaleInstance(.4, .6));
							gc.fill(SHAPE);
							gc.resetState();
							assertEquals(expected, gc.getTransform(), "inner reset");
							gc.transform(AffineTransform.getTranslateInstance(19, 23));
						}
						assertEquals(expected, gc.getTransform(), "inner close");
					}
				}
			}
			assertEquals(base, gc.getTransform(), "outer close after an unflushed transform");
		});
	}

	@Test
	public void testNullTransformAndSolidDashRemainDefaults() throws Exception {
		render(gc -> {
			try (final var state = gc.begin()) {
				for (int i = 0; i < 3; ++i) {
					gc.transform(AffineTransform.getScaleInstance(.2, .3));
					gc.setLinePattern(new double[] { 3, 2 });
					gc.fill(SHAPE);
					gc.resetState();
					assertNull(gc.getTransform());
					assertArrayEquals(new double[0], gc.getLinePattern());
				}
			}
			assertNull(gc.getTransform());
		});
	}

	@Test
	public void testThreeBlackSiblingsDoNotShrinkTheGradientPatternMatrix() throws Exception {
		final double svgScale = 158 / 882.6;
		final String raw = render(gc -> {
			gc.transform(new AffineTransform(.75, 0, 0, .75, 46.5, 43.5));
			try (final var state = gc.begin()) {
				final var bridge = new BridgeGraphics2D(gc);
				try {
					final var svg = AffineTransform.getScaleInstance(svgScale, svgScale);
					for (int i = 0; i < 3; ++i) {
						bridge.setTransform(svg);
						bridge.setColor(java.awt.Color.BLACK);
						bridge.fill(new Rectangle2D.Double(300 + 80 * i, 40, 50, 140));
					}
					bridge.setTransform(svg);
					gc.setFillPaint(new LinearGradient(31.8, -96.3, 205.2, 140.3,
							new double[] { 0, 1 },
							new Color[] { RGBColor.create(32 / 255f, 155 / 255f, 196 / 255f),
									RGBColor.create(77 / 255f, 201 / 255f, 192 / 255f) },
							AffineTransform.getTranslateInstance(0, 73)));
					gc.fill(new Rectangle2D.Double(0, 0, 240, 182));
				} finally {
					bridge.dispose();
				}
			}
		});
		assertEquals(4, Pattern.compile(" re f\\b").matcher(raw).results().count(), raw);
		final var matrix = Pattern.compile("/PatternType\\s+2\\s*/Matrix\\s*\\[([^\\]]*)\\]").matcher(raw);
		assertTrue(matrix.find(), "the logo must have a shading pattern: " + raw);
		final double[] actual = Arrays.stream(matrix.group(1).trim().split("\\s+"))
				.mapToDouble(Double::parseDouble).toArray();
		final double scale = .75 * svgScale;
		assertArrayEquals(new double[] { scale, 0, 0, -scale, 46.5, PAGE_HEIGHT - 43.5 - scale * 73 },
				actual, .0051, "the pattern must retain the SVG scale at the existing two-decimal precision");
		assertFalse(matrix.find(), "only one gradient pattern is expected");
	}
}
