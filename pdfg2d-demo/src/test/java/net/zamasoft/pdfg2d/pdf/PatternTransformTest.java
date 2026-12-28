package net.zamasoft.pdfg2d.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.FileOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.pdf.gc.PDFGC;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.test.TestOutputFiles;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * The tiles of a pattern stand where its transform puts them (2026-12-26): a turned or slanted pattern leaned to the
 * other side, as the y axis of a PDF page runs up.
 */
class PatternTransformTest {
	private static final int SIZE = 120, TILE = 24;
	private static final Color[] QUARTERS = { Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW };

	private static BufferedImage tile() {
		final var tile = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < TILE; ++y) {
			for (int x = 0; x < TILE; ++x) {
				tile.setRGB(x, y, color(x, y).getRGB());
			}
		}
		return tile;
	}

	private static Color color(final double x, final double y) {
		final double u = x - Math.floor(x / TILE) * TILE, v = y - Math.floor(y / TILE) * TILE;
		return QUARTERS[(u < TILE / 2 ? 0 : 1) + (v < TILE / 2 ? 0 : 2)];
	}

	private static void check(final String name, final AffineTransform at) throws Exception {
		final var file = TestOutputFiles.outputFile(PatternTransformTest.class, name + ".pdf");
		try (final var out = new FileOutputStream(file)) {
			final var builder = new StreamFragmentedOutput(out);
			final var pdf = new PDFWriterImpl(builder, PDFParams.createDefault());
			try (final var gc = new PDFGC(pdf.nextPage(SIZE, SIZE))) {
				gc.setFillPaint(new Pattern(pdf.addImage(tile()), at));
				gc.fill(new Rectangle2D.Double(0, 0, SIZE, SIZE));
			}
			pdf.close();
			builder.close();
		}
		final BufferedImage page;
		try (final var document = Loader.loadPDF(file)) {
			page = new PDFRenderer(document).renderImage(0, 2);
		}
		int seen = 0;
		for (double y = 5; y < SIZE; y += 7) {
			for (double x = 5; x < SIZE; x += 7) {
				final Point2D p = at.inverseTransform(new Point2D.Double(x, y), null);
				final double u = Math.abs((p.getX() / (TILE / 2.0)) - Math.rint(p.getX() / (TILE / 2.0))),
						v = Math.abs((p.getY() / (TILE / 2.0)) - Math.rint(p.getY() / (TILE / 2.0)));
				if (u < .15 || v < .15) {
					continue; // at an edge
				}
				++seen;
				final Color want = color(p.getX(), p.getY()), is = new Color(page.getRGB((int) (x * 2), (int) (y * 2)));
				assertEquals(want.getRed() > 128, is.getRed() > 128, name + " " + x + "," + y);
				assertEquals(want.getGreen() > 128, is.getGreen() > 128, name + " " + x + "," + y);
				assertEquals(want.getBlue() > 128, is.getBlue() > 128, name + " " + x + "," + y);
			}
		}
		assertEquals(true, seen > 80, name + " " + seen);
	}

	@Test
	void whereTheTransformPutsThem() throws Exception {
		check("plain", new AffineTransform());
		check("moved", AffineTransform.getTranslateInstance(7, 5));
		check("scaled", new AffineTransform(1.5, 0, 0, .75, 4, 9));
		check("quarter", new AffineTransform(0, 1, -1, 0, 3, 8));
		check("turned", new AffineTransform(.8, .6, -.6, .8, 11, 2));
		check("slanted", new AffineTransform(1, 0, .5, 1, 0, 0));
		check("mirrored", new AffineTransform(-1, 0, .25, 1, 30, 6));
	}
}
