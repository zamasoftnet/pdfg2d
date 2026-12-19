package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

class PDFGCBlurCacheTest {
	private static final class CountingWriter extends PDFWriterImpl {
		int generated;

		CountingWriter(final StreamFragmentedOutput builder) throws IOException {
			super(builder, PDFParams.createDefault().withBlurRasterDpi(72)
					.withCompression(PDFParams.Compression.NONE));
		}

		@Override
		public Image addGeneratedImage(final BufferedImage image) throws IOException {
			++this.generated;
			return super.addGeneratedImage(image);
		}
	}

	private static RoundRectangle2D bar(final double x, final double arc) {
		return new RoundRectangle2D.Double(x, 40, 80, 12, arc, arc);
	}

	@Test
	void reusesOneImageButDrawsItOnEveryPage() throws IOException {
		final var bytes = new ByteArrayOutputStream();
		try (final var builder = new StreamFragmentedOutput(bytes);
				final var pdf = new CountingWriter(builder)) {
			for (int page = 0; page < 3; ++page) {
				try (final var gc = new PDFGC(pdf.nextPage(200, 100))) {
					gc.setFillPaint(RGBAColor.create(0, 0, 0, 0.52f));
					assertTrue(gc.tryFillBlurred(bar(20.25, 8), 3));
				}
			}
			assertEquals(1, pdf.generated);
		}

		final var draws = Pattern.compile("/(\\w+)\\s+Do\\b")
				.matcher(bytes.toString(StandardCharsets.ISO_8859_1)).results()
				.map(match -> match.group(1)).toList();
		assertEquals(3, draws.size());
		assertEquals(1, draws.stream().distinct().count());
	}

	@Test
	void distinguishesPixelInputsWithTheSameLayerSize() throws IOException {
		try (final var builder = new StreamFragmentedOutput(new ByteArrayOutputStream());
				final var pdf = new CountingWriter(builder);
				final var gc = new PDFGC(pdf.nextPage(200, 100))) {
			gc.setFillPaint(RGBAColor.create(0, 0, 0, 0.52f));
			assertTrue(gc.tryFillBlurred(bar(20.25, 8), 3));
			assertTrue(gc.tryFillBlurred(bar(55.25, 8), 3));
			assertEquals(1, pdf.generated, "integer pixel translation only changes placement");

			assertTrue(gc.tryFillBlurred(bar(20.5, 8), 3));
			assertEquals(2, pdf.generated, "subpixel offset");
			assertTrue(gc.tryFillBlurred(bar(20.25, 4), 3));
			assertEquals(3, pdf.generated, "different corners");
			assertTrue(gc.tryFillBlurred(bar(20.25, 8), 2.875));
			assertEquals(4, pdf.generated, "different sigma with the same kernel radius");
			gc.setFillAlpha(0.25f);
			assertTrue(gc.tryFillBlurred(bar(20.25, 8), 3));
			assertEquals(5, pdf.generated, "effective alpha");
		}
	}

	@Test
	void evictsTheLeastRecentlyUsedShadowWithinOneDocument() throws IOException {
		final var shape = bar(20, 8);
		try (final var builder = new StreamFragmentedOutput(new ByteArrayOutputStream());
				final var pdf = new CountingWriter(builder);
				final var gc = new PDFGC(pdf.nextPage(200, 100))) {
			// A narrow blur exercises the solid-color fast path.
			for (int i = 0; i < 64; ++i) {
				gc.setFillPaint(RGBAColor.create(i / 255f, 0, 0, 0.5f));
				assertTrue(gc.tryFillBlurred(shape, 1));
			}
			assertEquals(64, pdf.generated);
			gc.setFillPaint(RGBAColor.create(0, 0, 0, 0.5f));
			assertTrue(gc.tryFillBlurred(shape, 1));
			assertTrue(gc.tryFillBlurred(bar(20, 4), 1));
			assertTrue(gc.tryFillBlurred(shape, 1));
			assertEquals(65, pdf.generated, "the refreshed first entry survives");
			gc.setFillPaint(RGBAColor.create(1 / 255f, 0, 0, 0.5f));
			assertTrue(gc.tryFillBlurred(shape, 1));
			assertEquals(66, pdf.generated, "the second entry was evicted");
		}

		try (final var builder = new StreamFragmentedOutput(new ByteArrayOutputStream());
				final var pdf = new CountingWriter(builder);
				final var gc = new PDFGC(pdf.nextPage(200, 100))) {
			gc.setFillPaint(RGBAColor.create(0, 0, 0, 0.5f));
			assertTrue(gc.tryFillBlurred(shape, 1));
			assertEquals(1, pdf.generated, "a new document needs its own image");
		}
	}
}
