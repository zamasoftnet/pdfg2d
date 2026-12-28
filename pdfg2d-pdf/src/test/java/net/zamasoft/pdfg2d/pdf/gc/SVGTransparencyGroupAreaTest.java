package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.batik.anim.dom.SAXSVGDocumentFactory;
import org.apache.batik.bridge.BridgeContext;
import org.apache.batik.util.XMLResourceDescriptor;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.svg.PDFGVTBuilder;
import net.zamasoft.pdfg2d.svg.SVGDimension;
import net.zamasoft.pdfg2d.svg.SVGImage;
import net.zamasoft.pdfg2d.svg.SVGUserAgent;

/**
 * The transparency group an SVG element with opacity is drawn through spans where the element paints (2026-12-12, the
 * Anatomy figure of ark-ui.com/docs/components/accordion). It spanned the page's size in the element's own space: in a
 * 1456-unit SVG the translucent label was cut at 595 units and its arrows were dropped, and anything left of or above
 * the origin was lost too.
 */
class SVGTransparencyGroupAreaTest {
	private static final double PAGE_WIDTH = 595.28, PAGE_HEIGHT = 841.89;

	private static final Pattern OBJECT = Pattern.compile("(\\d+) 0 obj\\s*(.*?)endobj", Pattern.DOTALL);
	private static final Pattern STREAM = Pattern.compile("stream\\r?\\n(.*?)\\r?\\nendstream", Pattern.DOTALL);
	private static final Pattern NUMBERS = Pattern.compile("\\[\\s*([^\\]]*)\\]");
	private static final Pattern XOBJECT = Pattern.compile("/(T\\d+)\\s+(\\d+) 0 R");
	private static final Pattern TOKEN = Pattern.compile("[-+]?(?:\\d+\\.?\\d*|\\.\\d+)|/\\w+|[A-Za-z'\"*]+");

	@Test
	void aLabelPastThePageWidthInSvgUnits() throws Exception {
		// as on ark-ui.com: the text and the arrows (at 1100 to 1160) past 595 units
		assertCovered("""
				<svg xmlns="http://www.w3.org/2000/svg" width="500" height="140" viewBox="0 0 1400 400" fill="none">
				  <rect width="1400" height="400" fill="#222"/>
				  <path opacity="0.8" d="M500 100H800V150H500Z M1100 200L1130 170L1160 200" fill="white"
				        stroke="white" stroke-width="8"/>
				</svg>
				""", new Rectangle2D.Double(500, 100, 660, 100));
	}

	@Test
	void anElementLeftOfAndAboveTheOrigin() throws Exception {
		assertCovered("""
				<svg xmlns="http://www.w3.org/2000/svg" width="400" height="200" viewBox="-200 -100 400 200">
				  <rect x="-180" y="-90" width="100" height="50" opacity="0.5" fill="red"/>
				</svg>
				""", new Rectangle2D.Double(-180, -90, 100, 50));
	}

	/**
	 * Past the right of an SVG of overflow: visible: the group is not cut where the raster bounds of the image end, which
	 * the bridge reports in its clip (codex review: x 480 to 531pt of 480 to 580pt was left).
	 */
	@Test
	void pastAnSvgOfOverflowVisible() throws Exception {
		assertCovered("""
				<svg xmlns="http://www.w3.org/2000/svg" width="400" height="1200" viewBox="0 0 800 2400"
				     overflow="visible">
				  <rect x="960" y="40" width="200" height="60" opacity="0.5" fill="red"/>
				</svg>
				""", new Rectangle2D.Double(960, 40, 200, 60));
	}

	/**
	 * Draws the SVG at the page's origin and checks that a transparency group covers {@code shape} (in the SVG's user
	 * units) on the page.
	 */
	private static String assertCovered(final String svgText, final Rectangle2D shape)
			throws Exception {
		final SVGImage svg = loadSvg(svgText);
		final var bytes = new ByteArrayOutputStream();
		final var builder = new net.zamasoft.zstream.io.impl.StreamFragmentedOutput(bytes);
		final var pdf = new PDFWriterImpl(builder,
				PDFParams.createDefault().withCompression(PDFParams.Compression.NONE));
		try (final var gc = new PDFGC(pdf.nextPage(PAGE_WIDTH, PAGE_HEIGHT))) {
			gc.drawImage(svg);
		}
		pdf.close();
		builder.close();
		final String raw = new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);

		final List<AffineTransform> svgSpace = new ArrayList<>();
		final List<Rectangle2D> placed = placedGroups(raw, svgSpace);
		assertEquals(1, placed.size(), "one transparency group drawn");
		final Rectangle2D area = placed.get(0);
		// where the shape is on the page, in PDF space: through the transform the SVG is drawn in (the writer rounds
		// its coefficients) and the writer's flip of y
		final AffineTransform toPage = svgSpace.get(0);
		final Rectangle2D expected = new Rectangle2D.Double();
		expected.setFrameFromDiagonal(
				toPage.transform(new Point2D.Double(shape.getMinX(), PAGE_HEIGHT - shape.getMinY()), null),
				toPage.transform(new Point2D.Double(shape.getMaxX(), PAGE_HEIGHT - shape.getMaxY()), null));
		assertTrue(area.getMinX() <= expected.getMinX() + 1e-3 && area.getMinY() <= expected.getMinY() + 1e-3
				&& area.getMaxX() >= expected.getMaxX() - 1e-3 && area.getMaxY() >= expected.getMaxY() - 1e-3,
				"the group " + area + " covers the shape " + expected);
		return raw;
	}

	private record Group(Rectangle2D box, AffineTransform matrix) {
	}

	/** The transparency group forms by their object numbers. */
	private static Map<String, Group> groups(final String raw) {
		final Map<String, Group> groups = new HashMap<>();
		final Matcher m = OBJECT.matcher(raw);
		while (m.find()) {
			final String body = m.group(2);
			if (!body.contains("/Transparency") || !body.contains("/Form")) {
				continue;
			}
			final double[] box = numbers(body, "/BBox");
			// Its units are the page's: PDFium mistakes the matrix of a form in a nested pattern (2026-12-27)
			assertTrue(!body.contains("/Matrix"), body);
			groups.put(m.group(1), new Group(new Rectangle2D.Double(box[0], box[1], box[2] - box[0], box[3] - box[1]),
					new AffineTransform()));
		}
		return groups;
	}

	private static double[] numbers(final String body, final String key) {
		final int at = body.indexOf(key);
		assertTrue(at >= 0, key + " in " + body);
		final Matcher m = NUMBERS.matcher(body);
		assertTrue(m.find(at + key.length()), key);
		final String[] parts = m.group(1).trim().split("\\s+");
		final double[] values = new double[parts.length];
		for (int i = 0; i < parts.length; ++i) {
			values[i] = Double.parseDouble(parts[i]);
		}
		return values;
	}

	/**
	 * Interprets the page's content stream (q, Q, cm and Do) and returns, for each transparency group drawn, the bounds
	 * of its box on the page. The transform after the first cm, the one the SVG is drawn in, goes to {@code svgSpace}.
	 */
	private static List<Rectangle2D> placedGroups(final String raw, final List<AffineTransform> svgSpace) {
		final Map<String, Group> groups = groups(raw);
		// resource names of the groups: /T1 12 0 R
		final Map<String, Group> byName = new HashMap<>();
		final Matcher x = XOBJECT.matcher(raw);
		while (x.find()) {
			final Group group = groups.get(x.group(2));
			if (group != null) {
				byName.put(x.group(1), group);
			}
		}
		final List<Rectangle2D> placed = new ArrayList<>();
		final Matcher m = OBJECT.matcher(raw);
		while (m.find()) {
			final String body = m.group(2);
			if (body.contains("/Form")) {
				continue;
			}
			final Matcher s = STREAM.matcher(body);
			if (!s.find()) {
				continue;
			}
			AffineTransform ctm = new AffineTransform();
			final Deque<AffineTransform> saved = new ArrayDeque<>();
			final List<Double> operands = new ArrayList<>();
			String name = null;
			final Matcher t = TOKEN.matcher(s.group(1));
			while (t.find()) {
				final String token = t.group();
				if (token.startsWith("/")) {
					name = token.substring(1);
				} else if (Character.isDigit(token.charAt(token.length() - 1))) {
					operands.add(Double.parseDouble(token));
					continue;
				} else if (token.equals("q")) {
					saved.push(new AffineTransform(ctm));
				} else if (token.equals("Q")) {
					ctm = saved.pop();
				} else if (token.equals("cm")) {
					final int n = operands.size();
					ctm.concatenate(new AffineTransform(operands.get(n - 6), operands.get(n - 5), operands.get(n - 4),
							operands.get(n - 3), operands.get(n - 2), operands.get(n - 1)));
					if (svgSpace.isEmpty()) {
						svgSpace.add(new AffineTransform(ctm));
					}
				} else if (token.equals("Do") && byName.containsKey(name)) {
					final Group group = byName.get(name);
					final AffineTransform toPage = new AffineTransform(ctm);
					toPage.concatenate(group.matrix);
					final Rectangle2D box = group.box;
					final Rectangle2D area = new Rectangle2D.Double();
					area.setFrameFromDiagonal(toPage.transform(new Point2D.Double(box.getMinX(), box.getMinY()), null),
							toPage.transform(new Point2D.Double(box.getMaxX(), box.getMaxY()), null));
					placed.add(area);
				}
				operands.clear();
			}
		}
		return placed;
	}

	private static SVGImage loadSvg(final String svg) throws Exception {
		final var factory = new SAXSVGDocumentFactory(XMLResourceDescriptor.getXMLParserClassName());
		final Document document;
		try (final var in = new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8))) {
			document = factory.createDocument("memory:transparency-group.svg", in);
		}
		final var context = new BridgeContext(new SVGUserAgent(new SVGDimension(1, 1)));
		context.setDynamicState(BridgeContext.STATIC);
		final var root = new PDFGVTBuilder().build(context, document);
		final var size = context.getDocumentSize();
		return new SVGImage(root, size.getWidth(), size.getHeight());
	}
}
