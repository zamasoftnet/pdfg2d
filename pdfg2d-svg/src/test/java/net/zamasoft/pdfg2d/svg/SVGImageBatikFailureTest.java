package net.zamasoft.pdfg2d.svg;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** {@link SVGImage#isBatikFailure} (2026-12-26): a picture is given up for what Batik throws, the document for the rest. */
class SVGImageBatikFailureTest {
	private static RuntimeException thrownBy(final String... classes) {
		final var e = new IllegalArgumentException();
		final var frames = new StackTraceElement[classes.length];
		for (int i = 0; i < classes.length; ++i) {
			frames[i] = new StackTraceElement(classes[i], "m", null, -1);
		}
		e.setStackTrace(frames);
		return e;
	}

	@Test
	void batikOrWhatItCallsOfJava() {
		final String batik = "org.apache.batik.ext.awt.image.rendered.DisplacementMapRed", here = "net.zamasoft.pdfg2d.svg.SVGImage";
		assertTrue(SVGImage.isBatikFailure(thrownBy(batik, here)));
		assertTrue(SVGImage.isBatikFailure(thrownBy("java.awt.image.ConvolveOp", "sun.awt.image.ImagingLib", "jdk.internal.X", batik, here)));
		assertTrue(SVGImage.isBatikFailure(thrownBy()));
	}

	@Test
	void theWriterCalledByBatik() {
		final String batik = "org.apache.batik.gvt.FillShapePainter", writer = "net.zamasoft.pdfg2d.pdf.gc.PDFGC";
		assertFalse(SVGImage.isBatikFailure(thrownBy(writer, batik)));
		assertFalse(SVGImage.isBatikFailure(thrownBy("java.util.ArrayList", writer, batik)));
	}
}
