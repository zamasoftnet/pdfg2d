package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.paint.CMYKColor;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * The overprint mode {@code /OPM} of the ExtGState (2026-12-14). An ExtGState is a partial dictionary, as with
 * {@code /BM} ({@link BlendModeTest}): only {@code /OPM 1} was written, so standard overprint after Illustrator's
 * kept mode 1, and a fill of Illustrator's mode wrote {@code /opm}, a key PDF does not have.
 */
public class OverprintModeTest {

	private static String render(final Paint... fills) throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(buff);
		final var pdf = new PDFWriterImpl(builder, PDFParams.createDefault().withCompression(PDFParams.Compression.NONE));
		final var page = pdf.nextPage(200, 200);
		try (final var gc = new PDFGC(page)) {
			int x = 0;
			for (final Paint fill : fills) {
				gc.setFillPaint(fill);
				gc.fill(new Rectangle2D.Double(x, 10, 20, 20));
				x += 30;
			}
		}
		pdf.close();
		builder.close();
		return new String(buff.toByteArray(), StandardCharsets.ISO_8859_1);
	}

	/** The /OPM values of the ExtGStates in the order they were written. */
	private static List<String> modes(final String raw) {
		final List<String> modes = new ArrayList<>();
		final Matcher m = Pattern.compile("/OPM ?(\\d)").matcher(raw);
		while (m.find()) {
			modes.add(m.group(1));
		}
		return modes;
	}

	private static CMYKColor cyan(final byte overprint) {
		return CMYKColor.create(1f, 0f, 0f, 0f, overprint);
	}

	@Test
	public void testStandardAfterIllustratorWritesModeZero() throws Exception {
		final String raw = render(cyan(CMYKColor.OVERPRINT_ILLUSTRATOR), cyan(CMYKColor.OVERPRINT_STANDARD));
		assertEquals(List.of("1", "0"), modes(raw), raw);
	}

	@Test
	public void testFillOfIllustratorModeWritesOpm() throws Exception {
		final String raw = render(cyan(CMYKColor.OVERPRINT_ILLUSTRATOR));
		assertFalse(raw.contains("/opm"), raw);
		assertEquals(List.of("1"), modes(raw), raw);
		assertTrue(raw.contains("/op true"), raw);
	}

	@Test
	public void testNoOverprintWritesNoMode() throws Exception {
		final String raw = render(cyan(CMYKColor.OVERPRINT_NONE), cyan(CMYKColor.OVERPRINT_STANDARD),
				cyan(CMYKColor.OVERPRINT_NONE));
		// standard overprint says mode 0; turning overprint off needs no mode (OP and op are false)
		assertEquals(List.of("0"), modes(raw), raw);
	}
}
