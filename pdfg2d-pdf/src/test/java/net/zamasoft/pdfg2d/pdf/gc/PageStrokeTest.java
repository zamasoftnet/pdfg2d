package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BasicStroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.g2d.gc.BridgeGraphics2D;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

class PageStrokeTest {

	interface Drawing {
		void draw(PDFGC gc) throws Exception;
	}

	static String pdf(PDFParams params, Drawing drawing) throws Exception {
		var bytes = new ByteArrayOutputStream();
		try (var out = new StreamFragmentedOutput(bytes);
				var writer = new PDFWriterImpl(out, params.withCompression(PDFParams.Compression.NONE))) {
			try (var gc = new PDFGC(writer.nextPage(200, 200))) {
				drawing.draw(gc);
			}
		}
		return bytes.toString(StandardCharsets.ISO_8859_1).replaceAll("\\s+", " ");
	}

	static String pdf(Drawing drawing) throws Exception {
		return pdf(PDFParams.createDefault(), drawing);
	}

	private static String page(Drawing drawing) throws Exception {
		String pdf = pdf(drawing);
		var ref = java.util.regex.Pattern.compile("/Contents (\\d+) 0 R").matcher(pdf);
		assertTrue(ref.find(), "Missing page contents");
		int start = pdf.indexOf("stream ", pdf.indexOf(" " + ref.group(1) + " 0 obj"));
		return pdf.substring(start + 6, pdf.indexOf("endstream", start));
	}

	static Rectangle2D box() {
		return new Rectangle2D.Double(3, 5, 20, 10);
	}

	/** Dashed rectangles started at the bottom instead of the top (2026-12-28). */
	@Test
	void dashOrigin() throws Exception {
		for (boolean fill : new boolean[] { false, true }) {
			String ops = page(gc -> {
				gc.setLinePattern(new double[] { 3, 4 });
				if (fill) {
					gc.fillDraw(box());
				} else {
					gc.draw(box());
				}
			});
			assertTrue(ops.contains("3 195 m 23 195 l"), "Expected a rightward dash at the top left: " + ops);
		}
	}

	/** A viewer paired the last length with itself as a gap (2026-12-28). */
	@Test
	void oddDash() throws Exception {
		String ops = page(gc -> {
			gc.setLinePattern(new double[] { 1, 2, 3 });
			gc.draw(box());
		});
		assertTrue(ops.matches(".*\\[ *1 2 3 1 2 3 *\\] 0 d .*"), "Missing second half of dash cycle: " + ops);
	}

	private static String stroke(AffineTransform at) throws Exception {
		return page(gc -> {
			var g = new BridgeGraphics2D(gc);
			try {
				g.transform(at);
				g.setStroke(new BasicStroke(.01f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
						1, new float[] { .125f, .375f }, .25f));
				g.draw(box());
			} finally {
				g.dispose();
			}
		});
	}

	/** The default miter limit left pointed corners on a bevelled outline (2026-12-28). */
	@Test
	void thinMiter() throws Exception {
		String ops = stroke(new AffineTransform());
		assertTrue(ops.contains(" 1 M "), "Missing miter limit on thin outline: " + ops);
	}

	/** Rounding dash lengths before magnification moved the gaps (2026-12-28). */
	@Test
	void scaledDashes() throws Exception {
		for (var at : new AffineTransform[] { AffineTransform.getScaleInstance(80, 40),
				AffineTransform.getShearInstance(8, 0) }) {
			String ops = stroke(at);
			assertTrue(ops.matches(".*\\[ *0?\\.125 0?\\.375 *\\].*"), "Rounded dash lengths under " + at + ops);
		}
	}

	/** The bridge lost the starting offset of a dashed stroke (2026-12-28). */
	@Test
	void dashOffset() throws Exception {
		String ops = stroke(new AffineTransform());
		assertTrue(ops.matches(".*\\] 0?\\.25 d .*"), "Lost dash phase: " + ops);
	}

	/** The first square stroke inherited PDF's butt caps (2026-12-28). */
	@Test
	void caps() throws Exception {
		String ops = page(gc -> {
			assertEquals(GC.LineCap.BUTT, gc.getLineCap(), "Initial cap must match the PDF interpreter");
			gc.setLineCap(GC.LineCap.SQUARE);
			gc.draw(new Line2D.Double(1, 1, 2, 1));
		});
		assertTrue(ops.contains(" 2 J "), "Missing square cap: " + ops);
	}

	/** A zero length line lost its round dot (2026-12-28). */
	@Test
	void roundDot() throws Exception {
		String ops = page(gc -> {
			gc.setLineCap(GC.LineCap.ROUND);
			gc.draw(new Line2D.Double(4, 6, 4, 6));
		});
		assertTrue(ops.contains("4 194 m 4 194 l"), "Missing zero-length line for round cap: " + ops);
	}

	/** An empty clip without a path exposed hidden content (2026-12-28). */
	@Test
	void emptyClip() throws Exception {
		String ops = page(gc -> {
			gc.clip(new Path2D.Double());
			gc.fill(box());
		});
		assertTrue(ops.contains(" 0 0 re W n"), "Expected a zero-area path before W: " + ops);
	}

	/** Empty paths emitted painting operators with no current path (2026-12-28). */
	@Test
	void emptyPath() throws Exception {
		String ops = page(gc -> {
			var empty = new Path2D.Double();
			gc.draw(empty);
			gc.fill(empty);
			gc.fillDraw(empty);
		});
		assertFalse(ops.matches(".* (S|s|f|B|b)\\*? .*"), "Paint operator without a path: " + ops);
	}

	/** A sliver rounded to zero width became a viewer-dependent hairline (2026-12-28). */
	@Test
	void hairline() throws Exception {
		String ops = page(gc -> gc.fill(new Rectangle2D.Double(1, 2, .00001, 9)));
		assertFalse(ops.contains(" re "), "A zero-width fill must disappear: " + ops);
	}

	/** The outermost clip left a saved graphics state on the page (2026-12-28). */
	@Test
	void balance() throws Exception {
		String ops = page(gc -> {
			gc.clip(box());
			gc.fill(box());
		});
		int depth = 0;
		for (String token : ops.split(" ")) {
			depth += token.equals("q") ? 1 : token.equals("Q") ? -1 : 0;
			assertTrue(depth >= 0, "Unmatched Q: " + ops);
		}
		assertEquals(0, depth, "Unmatched q: " + ops);
	}
}
