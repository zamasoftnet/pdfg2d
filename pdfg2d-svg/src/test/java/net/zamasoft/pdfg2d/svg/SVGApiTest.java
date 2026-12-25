package net.zamasoft.pdfg2d.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.awt.GraphicsDevice;
import java.awt.Color;
import java.awt.Transparency;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

import org.apache.batik.anim.dom.SAXSVGDocumentFactory;
import org.apache.batik.bridge.BridgeContext;
import org.apache.batik.gvt.FillShapePainter;
import org.apache.batik.gvt.GraphicsNode;
import org.apache.batik.gvt.PatternPaint;
import org.apache.batik.gvt.ShapeNode;
import org.apache.batik.util.XMLResourceDescriptor;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import net.zamasoft.pdfg2d.PDFGraphics2D;
import net.zamasoft.pdfg2d.gc.NoOpGC;
import net.zamasoft.pdfg2d.gc.RecorderGC;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.test.TestOutputFiles;

class SVGApiTest {
    @Test
    void testSvgDimensionIsMutableAndFormatsValues() {
        final var dimension = new SVGDimension(10, 20);
        dimension.setSize(15, 25);

        assertEquals(15.0, dimension.getWidth());
        assertEquals(25.0, dimension.getHeight());
        assertTrue(dimension.toString().contains("[15.0,25.0]"));
    }

    @Test
    void testSvgImageExposesDimensionsAndDrawsThroughBridgeGraphics2d() {
        final var shape = new Rectangle2D.Double(0, 0, 40, 20);
        final var node = new ShapeNode();
        node.setShape(shape);
        final var painter = new FillShapePainter(shape);
        painter.setPaint(Color.BLUE);
        node.setShapePainter(painter);

        final var image = new SVGImage(node, 40, 20);
        final var recorder = new RecorderGC(null);
        image.drawTo(recorder);

        final var page = recorder.getPage();
        assertEquals(node, image.getNode());
        assertEquals(40.0, image.getWidth());
        assertEquals(20.0, image.getHeight());
        assertNull(image.getAltString());
        assertTrue(page.commands().size() >= 3, "Drawing an SVG image should record graphics commands");
    }

    @Test
    void testSvgUserAgentAndGraphicsConfigurationExposeExpectedDefaults() {
        final var viewport = new SVGDimension(120, 80);
        final var userAgent = new SVGUserAgent(viewport);
        final var configuration = SVGGraphicsConfiguration.SHARED_INSTANCE;

        assertEquals(viewport, userAgent.getViewportSize());
        assertEquals(120.0, userAgent.getViewportSize().getWidth());
        assertEquals(80.0, userAgent.getViewportSize().getHeight());

        assertEquals(Transparency.TRANSLUCENT, configuration.createCompatibleImage(10, 10).getTransparency());
        assertEquals(Transparency.OPAQUE,
                configuration.createCompatibleImage(10, 10, Transparency.OPAQUE).getTransparency());
        assertEquals(2.0, configuration.getNormalizingTransform().getScaleX());
        assertTrue(configuration.getDevice() instanceof SVGGraphicsDevice);
        assertThrows(UnsupportedOperationException.class, () -> configuration.createCompatibleVolatileImage(1, 1));
    }

    @Test
    void testSvgGraphicsDeviceAndConfigurationExposePrinterLikeCharacteristics() {
        final var configuration = SVGGraphicsConfiguration.SHARED_INSTANCE;
        final var device = (SVGGraphicsDevice) configuration.getDevice();

        assertEquals(GraphicsDevice.TYPE_PRINTER, device.getType());
        assertEquals(configuration, device.getBestConfiguration(null));
        assertEquals(configuration, device.getDefaultConfiguration());
        assertEquals(1, device.getConfigurations().length);
        assertTrue(configuration.getDevice() instanceof SVGGraphicsDevice);
        assertTrue(device.getIDstring().contains("SVGGraphicsDevice"));
        assertNull(configuration.getBounds());
        assertEquals(Transparency.TRANSLUCENT, configuration.getColorModel().getTransparency());
        assertEquals(Transparency.OPAQUE, configuration.getColorModel(Transparency.OPAQUE).getTransparency());
        assertEquals(1.0, configuration.getDefaultTransform().getScaleX());
        assertThrows(UnsupportedOperationException.class,
                () -> configuration.createCompatibleVolatileImage(1, 1, Transparency.TRANSLUCENT));
    }

    @Test
    void testSvgBridgeGraphics2dConvertsColorAndPatternPaints() throws Exception {
        final var gc = new NoOpGC(null);
        final var bridge = new SVGBridgeGraphics2D(gc);

        bridge.setPaint(Color.RED);
        assertTrue(gc.getStrokePaint() instanceof RGBColor);
        assertEquals(Paint.Type.COLOR, gc.getFillPaint().getPaintType());

        final var tileShape = new Rectangle2D.Double(0, 0, 20, 10);
        final var node = new ShapeNode();
        node.setShape(tileShape);
        node.setTransform(new AffineTransform());
        final var painter = new FillShapePainter(tileShape);
        painter.setPaint(Color.GREEN);
        node.setShapePainter(painter);

        final var rect = new Rectangle2D.Double(5, 7, 20, 10);
        final var patternTransform = AffineTransform.getScaleInstance(2, 3);
        final var patternPaint = new PatternPaint(node, rect, false, patternTransform);
        bridge.setPaint(patternPaint);

        assertTrue(gc.getStrokePaint() instanceof Pattern);
        final var pattern = (Pattern) gc.getStrokePaint();
        assertEquals(Paint.Type.PATTERN, pattern.getPaintType());
        assertEquals(20.0, pattern.getImage().getWidth());
        assertEquals(10.0, pattern.getImage().getHeight());
        assertEquals(2.0, pattern.getTransform().getScaleX());
        assertEquals(21.0, pattern.getTransform().getTranslateY());
        // The node, shared by every use of the pattern, keeps its transform; the tile starts at the pattern's origin
        assertTrue(node.getTransform().isIdentity());
        final var tile = new RecorderGC(null);
        pattern.getImage().drawTo(tile);
        assertEquals(java.util.List.of(new Rectangle2D.Double(-5, -7, 20, 10)), fills(tile));

        bridge.setPaint(null);
        assertTrue(gc.getFillPaint() instanceof Pattern);
    }

    @Test
    void testBatikPatternSvgDrawsAsInternalPatternPaint() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <defs>
                    <pattern id="tile" x="0" y="0" width="10" height="10" patternUnits="userSpaceOnUse">
                      <rect x="0" y="0" width="10" height="10" fill="#00ff00"/>
                    </pattern>
                  </defs>
                  <rect x="0" y="0" width="40" height="20" fill="url(#tile)"/>
                </svg>
                """, new PDFGVTBuilder());

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);
        final var page = recorder.getPage();

        assertEquals(40.0, built.image().getWidth());
        assertEquals(20.0, built.image().getHeight());
        assertTrue(page.commands().stream()
                .filter(RecorderGC.SetFillPaint.class::isInstance)
                .map(RecorderGC.SetFillPaint.class::cast)
                .anyMatch(cmd -> cmd.paint() instanceof Pattern),
                "Batik pattern fills should be converted to internal Pattern paint");
        assertTrue(page.commands().stream().anyMatch(RecorderGC.Fill.class::isInstance),
                "Rendering the SVG should emit a fill command");
    }

    /** The bounds of the shapes a drawing fills. */
    private static java.util.List<Rectangle2D> fills(final RecorderGC gc) {
        final var saved = new java.util.ArrayDeque<AffineTransform>();
        final var fills = new java.util.ArrayList<Rectangle2D>();
        var transform = new AffineTransform();
        for (final var command : gc.getPage().commands()) {
            switch (command) {
            case RecorderGC.Begin begin -> saved.push(new AffineTransform(transform));
            case RecorderGC.End end -> transform = saved.pop();
            case RecorderGC.ResetState reset -> transform = new AffineTransform(saved.peek());
            case RecorderGC.Transform next -> transform.concatenate(next.at());
            case RecorderGC.Fill fill -> fills.add(transform.createTransformedShape(fill.shape()).getBounds2D());
            default -> { }
            }
        }
        return fills;
    }

    /**
     * A pattern scaled to its shape (patternContentUnits="objectBoundingBox") that starts at x="0.1", used by a fill
     * twice (2026-12-25, bloomnation.com): its start is taken off in the pattern's space, once, not in the content's
     * space and again with each use, so every tile draws the content at its start.
     */
    @Test
    void testPatternOfBoundingBoxUnitsStartsAtItsOrigin() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="400" height="100">
                  <defs>
                    <pattern id="tile" x="0.1" y="0" width="1" height="1" patternContentUnits="objectBoundingBox">
                      <rect x="0" y="0" width="0.5" height="1" fill="#00ff00"/>
                    </pattern>
                  </defs>
                  <rect width="200" height="100" fill="url(#tile)"/>
                  <rect width="200" height="50" fill="url(#tile)"/>
                </svg>
                """, new PDFGVTBuilder());
        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);
        built.image().drawTo(recorder);

        final var patterns = recorder.getPage().commands().stream()
                .filter(RecorderGC.SetFillPaint.class::isInstance)
                .map(command -> ((RecorderGC.SetFillPaint) command).paint())
                .filter(Pattern.class::isInstance)
                .map(Pattern.class::cast)
                .toList();
        assertTrue(patterns.size() >= 4, "patterns: " + patterns.size());
        assertEquals(20, patterns.get(0).getTransform().getTranslateX(), 0.001);
        for (final var pattern : patterns) {
            final var tile = new RecorderGC(null);
            pattern.getImage().drawTo(tile);
            final var areas = fills(tile);
            assertEquals(1, areas.size());
            // The content, half as wide as the 200 wide shape, starts where the tile does
            assertEquals(0, areas.get(0).getX(), 0.001);
            assertEquals(100, areas.get(0).getWidth(), 0.001);
        }
    }

    @Test
    void testBatikPatternTransformIsReflectedInInternalPatternPaint() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <defs>
                    <pattern id="tile" x="0" y="0" width="10" height="10"
                             patternUnits="userSpaceOnUse"
                             patternTransform="translate(3 4) scale(2 3)">
                      <rect x="0" y="0" width="10" height="10" fill="#00ff00"/>
                    </pattern>
                  </defs>
                  <rect x="0" y="0" width="40" height="20" fill="url(#tile)"/>
                </svg>
                """, new PDFGVTBuilder());

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);

        final var pattern = recorder.getPage().commands().stream()
                .filter(RecorderGC.SetFillPaint.class::isInstance)
                .map(RecorderGC.SetFillPaint.class::cast)
                .map(RecorderGC.SetFillPaint::paint)
                .filter(Pattern.class::isInstance)
                .map(Pattern.class::cast)
                .findFirst()
                .orElseThrow();

        assertEquals(2.0, pattern.getTransform().getScaleX(), 0.001);
        assertEquals(3.0, pattern.getTransform().getScaleY(), 0.001);
        assertEquals(3.0, pattern.getTransform().getTranslateX(), 0.001);
        assertEquals(4.0, pattern.getTransform().getTranslateY(), 0.001);
    }

    @Test
    void testPdfGvtBuilderWrapsOnlyTransparentNodes() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <g>
                    <rect x="0" y="0" width="10" height="10" fill="#ff0000" opacity="0.5"/>
                    <rect x="15" y="0" width="10" height="10" fill="#0000ff"/>
                  </g>
                </svg>
                """, new PDFGVTBuilder());

        assertEquals(1, countNodesWithFilterType(built.root(), PDFTransparencyRable.class),
                "Only partially transparent SVG nodes should be wrapped with PDFTransparencyRable");
    }

    @Test
    void testBatikLinearGradientSvgDrawsAsInternalLinearGradientPaint() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <defs>
                    <linearGradient id="grad" x1="0" y1="0" x2="40" y2="0">
                      <stop offset="0%" stop-color="#ff0000"/>
                      <stop offset="100%" stop-color="#0000ff"/>
                    </linearGradient>
                  </defs>
                  <rect x="0" y="0" width="40" height="20" fill="url(#grad)"/>
                </svg>
                """, new PDFGVTBuilder());

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);

        assertTrue(recorder.getPage().commands().stream()
                .filter(RecorderGC.SetFillPaint.class::isInstance)
                .map(RecorderGC.SetFillPaint.class::cast)
                .anyMatch(cmd -> cmd.paint() != null && cmd.paint().getPaintType() == Paint.Type.LINEAR_GRADIENT),
                "Batik linear gradients should be converted to internal LinearGradient paint");
    }

    @Test
    void testBatikRadialGradientSvgDrawsAsInternalRadialGradientPaint() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="40">
                  <defs>
                    <radialGradient id="grad" cx="20" cy="20" r="16" fx="16" fy="16">
                      <stop offset="0%" stop-color="#ffffff"/>
                      <stop offset="100%" stop-color="#000000"/>
                    </radialGradient>
                  </defs>
                  <circle cx="20" cy="20" r="16" fill="url(#grad)"/>
                </svg>
                """, new PDFGVTBuilder());

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);

        assertTrue(recorder.getPage().commands().stream()
                .filter(RecorderGC.SetFillPaint.class::isInstance)
                .map(RecorderGC.SetFillPaint.class::cast)
                .anyMatch(cmd -> cmd.paint() != null && cmd.paint().getPaintType() == Paint.Type.RADIAL_GRADIENT),
                "Batik radial gradients should be converted to internal RadialGradient paint");
    }

    @Test
    void testBatikClipPathProducesClipCommand() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <defs>
                    <clipPath id="clip">
                      <circle cx="10" cy="10" r="8"/>
                    </clipPath>
                  </defs>
                  <rect x="0" y="0" width="40" height="20" fill="#00ff00" clip-path="url(#clip)"/>
                </svg>
                """, new PDFGVTBuilder());

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);

        assertTrue(recorder.getPage().commands().stream().anyMatch(RecorderGC.Clip.class::isInstance),
                "Batik clipPath should be emitted as a clip command");
    }

    /**
     * Batik 1.19 paints a group with both a clip-path and an opacity offscreen and leaves the Graphics2D it created for
     * the clip undisposed (2026-11-30): the clip must not reach the group's later siblings. A logo lost its letters,
     * drawn after such a shadow layer.
     */
    @Test
    void testClippedTranslucentGroupDoesNotClipItsSiblings() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="300" height="100" viewBox="0 0 300 100">
                  <defs>
                    <clipPath id="c" clipPathUnits="userSpaceOnUse"><path d="M0 0h100v100H0z"/></clipPath>
                  </defs>
                  <g clip-path="url(#c)" opacity=".25"><rect x="10" y="10" width="200" height="80" fill="#000"/></g>
                  <rect x="150" y="10" width="100" height="80" fill="#40c2ff"/>
                </svg>
                """, new PDFGVTBuilder());

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);

        // the clips in force at the last fill, the sibling drawn after the group
        final java.util.Deque<java.util.List<java.awt.Shape>> clips = new java.util.ArrayDeque<>();
        clips.push(new java.util.ArrayList<>());
        java.util.List<java.awt.Shape> atLastFill = null;
        for (final var cmd : recorder.getPage().commands()) {
            if (cmd instanceof RecorderGC.Begin) {
                clips.push(new java.util.ArrayList<>(clips.peek()));
            } else if (cmd instanceof RecorderGC.End) {
                clips.pop();
            } else if (cmd instanceof final RecorderGC.Clip clip) {
                clips.peek().add(clip.shape());
            } else if (cmd instanceof RecorderGC.Fill) {
                atLastFill = new java.util.ArrayList<>(clips.peek());
            }
        }
        assertTrue(atLastFill != null, "the sibling is filled");
        for (final var clip : atLastFill) {
            assertTrue(clip.contains(200, 50), "the sibling is clipped by " + clip.getBounds2D());
        }
    }

    @Test
    void testTransparentSvgPaintsThroughRecordedGroupImage() throws Exception {
        final var built = buildSvg("""
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <rect x="0" y="0" width="20" height="20" fill="#ff0000" opacity="0.5"/>
                </svg>
                """, new PDFGVTBuilder(true));

        final var recorder = new RecorderGC(null);
        built.image().drawTo(recorder);

        assertTrue(recorder.getPage().commands().stream().anyMatch(RecorderGC.DrawImage.class::isInstance),
                "Transparent SVG content should render through a recorded group image when vector mode is forced");
    }

    @Test
    void testTransparentSvgUsesPdfTransparencyGroupOnlyWhenSupported() throws Exception {
        final var transparentSvg = """
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <rect x="0" y="0" width="20" height="20" fill="#ff0000" opacity="0.5"/>
                </svg>
                """;

        final var pdf14 = renderSvgToPdfBytes(transparentSvg, new PDFGVTBuilder(true),
                PDFParams.createDefault()
                        .withVersion(PDFParams.Version.V_1_4)
                        .withCompression(PDFParams.Compression.NONE));
        final var pdf13 = renderSvgToPdfBytes(transparentSvg, new PDFGVTBuilder(false),
                PDFParams.createDefault()
                        .withVersion(PDFParams.Version.V_1_3)
                        .withCompression(PDFParams.Compression.NONE));

        assertTrue(pdf14.contains("/Group"),
                "Transparent SVG should emit a transparency group when PDF transparency is supported");
        assertTrue(pdf14.contains("/Subtype /Form"),
                "Transparency-group output should use a Form XObject");
        assertTrue(!pdf13.contains("/Group"),
                "Transparent SVG should avoid transparency groups for PDF 1.3 fallback output");
    }

    /**
     * A gradient or a pattern inside an element with opacity is drawn in the transparency group with the SVG bridge
     * (2026-12-07): the plain bridge converted neither Batik's gradients nor its pattern paint, and filled them black
     * (the highlights of the Inkscape logo).
     */
    @Test
    void testGradientAndPatternInsideOpacityKeepTheirPaint() throws Exception {
        final var svg = """
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <defs>
                    <linearGradient id="g" x1="0" y1="0" x2="20" y2="0" gradientUnits="userSpaceOnUse">
                      <stop offset="0" stop-color="#00ff00"/>
                      <stop offset="1" stop-color="#0000ff"/>
                    </linearGradient>
                    <pattern id="p" width="4" height="4" patternUnits="userSpaceOnUse">
                      <rect width="2" height="2" fill="#ff0000"/>
                    </pattern>
                  </defs>
                  <rect x="0" y="0" width="20" height="20" fill="url(#g)" opacity="0.5"/>
                  <rect x="20" y="0" width="20" height="20" fill="url(#p)" opacity="0.5"/>
                </svg>
                """;

        final var pdf = renderSvgToPdfBytes(svg, new PDFGVTBuilder(true),
                PDFParams.createDefault()
                        .withVersion(PDFParams.Version.V_1_4)
                        .withCompression(PDFParams.Compression.NONE));

        assertTrue(pdf.contains("/Group"), "the elements with opacity are drawn in transparency groups");
        assertTrue(pdf.contains("/ShadingType 2"), "the gradient inside the group is drawn as an axial shading");
        assertTrue(pdf.contains("/PatternType 1"), "the pattern inside the group is drawn as a tiling pattern");
    }

    @Test
    void testSvgFillAndStrokeOpacityAreWrittenToSeparateExtGStateEntries() throws Exception {
        final var svg = """
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <rect x="0" y="0" width="12" height="12" fill="#ff0000" fill-opacity="0.4"/>
                  <line x1="20" y1="2" x2="38" y2="18" stroke="#0000ff" stroke-width="3" stroke-opacity="0.25"/>
                </svg>
                """;

        final var pdf = renderSvgToPdfBytes(svg, new PDFGVTBuilder(),
                PDFParams.createDefault()
                        .withVersion(PDFParams.Version.V_1_4)
                        .withCompression(PDFParams.Compression.NONE));

        assertTrue(pdf.contains("/ca 0.4") || pdf.contains("/ca 0.40"),
                "fill-opacity should be written as non-stroking alpha in ExtGState");
        assertTrue(pdf.contains("/CA 0.25"),
                "stroke-opacity should be written as stroking alpha in ExtGState");
    }

    private static BuiltSvg buildSvg(final String svg, final org.apache.batik.bridge.GVTBuilder builder) throws Exception {
        final var parser = XMLResourceDescriptor.getXMLParserClassName();
        final var factory = new SAXSVGDocumentFactory(parser);
        final Document document;
        try (final var in = new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8))) {
            document = factory.createDocument("memory:test.svg", in);
        }

        final var userAgent = new SVGUserAgent(new SVGDimension(1, 1));
        final var context = new BridgeContext(userAgent);
        context.setDynamicState(BridgeContext.STATIC);
        final var root = builder.build(context, document);
        final var size = context.getDocumentSize();
        return new BuiltSvg(new SVGImage(root, size.getWidth(), size.getHeight()), root);
    }

    private static int countNodesWithFilterType(final GraphicsNode node, final Class<?> filterType) {
        var count = 0;
        if (node.getFilter() != null && filterType.isInstance(node.getFilter())) {
            ++count;
        }
        if (node instanceof final Iterable<?> children) {
            for (final var child : children) {
                if (child instanceof final GraphicsNode graphicsNode) {
                    count += countNodesWithFilterType(graphicsNode, filterType);
                }
            }
        }
        return count;
    }

    private String renderSvgToPdfBytes(final String svg, final org.apache.batik.bridge.GVTBuilder builder,
            final PDFParams params) throws Exception {
        final var built = buildSvg(svg, builder);
        final var file = TestOutputFiles.outputFile(getClass(), "svg-" + System.nanoTime() + ".pdf");
        try (final var g2d = new PDFGraphics2D(file, built.image().getWidth(), built.image().getHeight(), params)) {
            built.root().paint(g2d);
        }
        return java.nio.file.Files.readString(file.toPath(), Charset.forName("ISO-8859-1"));
    }

    private record BuiltSvg(SVGImage image, GraphicsNode root) {
    }
}
