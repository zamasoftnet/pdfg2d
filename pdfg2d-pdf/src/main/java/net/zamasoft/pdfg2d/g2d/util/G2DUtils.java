package net.zamasoft.pdfg2d.g2d.util;

import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.LinearGradientPaint;
import java.awt.MediaTracker;
import java.awt.MultipleGradientPaint;
import java.awt.RadialGradientPaint;
import java.awt.TexturePaint;
import java.awt.Toolkit;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.IndexColorModel;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import net.zamasoft.pdfg2d.g2d.gc.G2DGC;
import net.zamasoft.pdfg2d.g2d.image.RasterImageImpl;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GC.LineCap;
import net.zamasoft.pdfg2d.gc.GC.LineJoin;
import net.zamasoft.pdfg2d.gc.font.FontFamily;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.util.FontUtils;
import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.ConicGradient;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.paint.Pattern;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.paint.RadialGradient;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;

import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Utilities for converting between AWT and internal graphics objects.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public final class G2DUtils {
	private static final Logger LOGGER = Logger.getLogger(G2DUtils.class.getName());

	private G2DUtils() {
		// unused
	}

	/**
	 * Converts AWT Paint to internal Paint.
	 * 
	 * @param paint AWT Paint
	 * @return Internal Paint
	 */
	public static Paint fromAwtPaint(java.awt.Paint paint) {
		if (paint instanceof java.awt.Color) {
			return fromAwtColor((java.awt.Color) paint);
		}
		if (paint instanceof SpotPaint spot) {
			return spot.getSpotColor();
		}
		if (paint instanceof GradientPaint) {
			GradientPaint gpaint = (GradientPaint) paint;
			return new LinearGradient(gpaint.getPoint1().getX(), gpaint.getPoint1().getY(), gpaint.getPoint2().getX(),
					gpaint.getPoint2().getY(), new double[] { 0, 1 },
					new Color[] { fromAwtColor(gpaint.getColor1()), fromAwtColor(gpaint.getColor2()) },
					new AffineTransform());
		}
		// The standard java.awt multi-stop gradients and the Batik ones used by
		// the SVG bridge are distinct class hierarchies; both must be handled.
		if (paint instanceof LinearGradientPaint gpaint) {
			float[] fs = gpaint.getFractions();
			double[] fractions = new double[fs.length];
			for (int i = 0; i < fs.length; ++i) {
				fractions[i] = fs[i];
			}
			java.awt.Color[] cs = gpaint.getColors();
			Color[] colors = new Color[cs.length];
			for (int i = 0; i < cs.length; ++i) {
				colors[i] = fromAwtColor(cs[i]);
			}
			return new LinearGradient(gpaint.getStartPoint().getX(), gpaint.getStartPoint().getY(),
					gpaint.getEndPoint().getX(), gpaint.getEndPoint().getY(), fractions, colors,
					gpaint.getTransform());
		}
		if (paint instanceof RadialGradientPaint gpaint) {
			float[] fs = gpaint.getFractions();
			double[] fractions = new double[fs.length];
			for (int i = 0; i < fs.length; ++i) {
				fractions[i] = fs[i];
			}
			java.awt.Color[] cs = gpaint.getColors();
			Color[] colors = new Color[cs.length];
			for (int i = 0; i < cs.length; ++i) {
				colors[i] = fromAwtColor(cs[i]);
			}
			return new RadialGradient(gpaint.getCenterPoint().getX(), gpaint.getCenterPoint().getY(),
					gpaint.getRadius(), gpaint.getFocusPoint().getX(), gpaint.getFocusPoint().getY(), fractions,
					colors, gpaint.getTransform());
		}
		if (paint instanceof TexturePaint) {
			TexturePaint tpaint = (TexturePaint) paint;
			Rectangle2D r = tpaint.getAnchorRect();
			AffineTransform at = AffineTransform.getTranslateInstance(r.getX(), r.getY());
			BufferedImage image = tpaint.getImage();
			at.scale(r.getWidth() / image.getWidth(), r.getHeight() / image.getHeight());
			return new Pattern(new RasterImageImpl(image), at);
		}
		return null;
	}

	/**
	 * Converts a gradient that repeats, which PDF does not have, to one that shows the same colors over an area
	 * (2026-12-26). {@link #fromAwtPaint(java.awt.Paint)} gives one period of it.
	 *
	 * @param paint the AWT paint
	 * @param area  the area that is painted, in user space
	 * @return the converted paint, {@code null} for a paint that does not depend on the area
	 */
	public static Paint fromAwtPaint(final java.awt.Paint paint, final Rectangle2D area) {
		final boolean reflected;
		if (paint instanceof final GradientPaint gradient) {
			if (!gradient.isCyclic()) {
				return null;
			}
			reflected = true;
		} else if (paint instanceof final MultipleGradientPaint gradient) {
			switch (gradient.getCycleMethod()) {
				case REPEAT -> reflected = false;
				case REFLECT -> reflected = true;
				default -> {
					return null;
				}
			}
		} else {
			return null;
		}
		return RepeatedGradient.over(fromAwtPaint(paint), reflected, area);
	}

	/**
	 * Converts internal LinearGradient to AWT Paint.
	 * 
	 * @param gradient Internal LinearGradient
	 * @return AWT Paint
	 */
	public static java.awt.Paint toAwtPaint(LinearGradient gradient) {
		Color[] cs = gradient.colors();
		if (cs.length < 2 || gradient.fractions().length != cs.length
				|| gradient.x1() == gradient.x2() && gradient.y1() == gradient.y2()) {
			// AWT refuses a gradient of no length (SVG 1.1 §13.2.2: the last stop's color fills the area)
			return lastColor(cs);
		}
		float[] fractions = awtFractions(gradient.fractions());
		java.awt.Color[] colors = new java.awt.Color[cs.length];
		for (int i = 0; i < cs.length; ++i) {
			colors[i] = toAwtColor(cs[i]);
		}
		return new LinearGradientPaint(new Point2D.Double(gradient.x1(), gradient.y1()),
				new Point2D.Double(gradient.x2(), gradient.y2()), fractions, colors,
				toCycleMethod(gradient.spread()),
				MultipleGradientPaint.ColorSpaceType.SRGB,
				gradient.transform() != null ? gradient.transform() : new AffineTransform());
	}

	/**
	 * Maps {@link SpreadMethod} to Java2D cycle modes (2026-08-29).
	 * PAD -> NO_CYCLE, REPEAT -> REPEAT, REFLECT -> REFLECT.
	 */
	public static MultipleGradientPaint.CycleMethod toCycleMethod(final SpreadMethod spread) {
		if (spread == null) {
			return MultipleGradientPaint.CycleMethod.NO_CYCLE;
		}
		return switch (spread) {
			case REPEAT -> MultipleGradientPaint.CycleMethod.REPEAT;
			case REFLECT -> MultipleGradientPaint.CycleMethod.REFLECT;
			default -> MultipleGradientPaint.CycleMethod.NO_CYCLE;
		};
	}

	/**
	 * Converts to an AWT Paint that accurately renders a conic gradient (2026-08-29).
	 *
	 * @param gradient conic gradient
	 * @return AWT Paint
	 */
	public static java.awt.Paint toAwtPaint(final ConicGradient gradient) {
		return new ConicGradientPaint(gradient);
	}

	/**
	 * Converts internal RadialGradient to AWT Paint.
	 * 
	 * @param gradient Internal RadialGradient
	 * @return AWT Paint
	 */
	public static java.awt.Paint toAwtPaint(RadialGradient gradient) {
		Color[] cs = gradient.colors();
		if (cs.length < 2 || gradient.fractions().length != cs.length || !((float) gradient.radius() > 0)) {
			// AWT refuses a radius of 0, also one that is 0 as the float it takes (SVG 1.1 §13.2.3: the last stop's
			// color fills the area)
			return lastColor(cs);
		}
		if (Math.hypot(gradient.fx() - gradient.cx(), gradient.fy() - gradient.cy()) > gradient.radius() * 1.0001) {
			return new ConeGradientPaint(gradient);
		}
		float[] fractions = awtFractions(gradient.fractions());
		java.awt.Color[] colors = new java.awt.Color[cs.length];
		for (int i = 0; i < cs.length; ++i) {
			colors[i] = toAwtColor(cs[i]);
		}
		// Note: the focus point is (fx, fy); the previous Batik-based code
		// passed the coordinates swapped.
		return new RadialGradientPaint(new Point2D.Double(gradient.cx(), gradient.cy()),
				(float) gradient.radius(), new Point2D.Double(gradient.fx(), gradient.fy()), fractions, colors,
				toCycleMethod(gradient.spread()),
				MultipleGradientPaint.ColorSpaceType.SRGB,
				gradient.transform() != null ? gradient.transform() : new AffineTransform());
	}

	/** The last color of a gradient as a solid AWT paint (transparent when there is none). */
	private static java.awt.Paint lastColor(final Color[] colors) {
		return colors.length == 0 ? new java.awt.Color(0, 0, 0, 0) : toAwtColor(colors[colors.length - 1]);
	}

	/**
	 * Gradient stop positions as AWT accepts them: in [0, 1] and strictly increasing (2026-11-25). Two stops at the
	 * same position, a hard color change (CSS {@code red 50%, blue 50%}, SVG stops with the same offset), made
	 * {@code MultipleGradientPaint} throw and the conversion fail when an element with a filter was rasterized
	 * (web.dev). Each such stop moves past the one before it by the smallest float step, and stops pushed past 1 come
	 * back below it.
	 */
	static float[] awtFractions(final double[] fs) {
		final float[] f = new float[fs.length];
		for (int i = 0; i < fs.length; ++i) {
			float v = Double.isNaN(fs[i]) ? 0f : (float) Math.max(0, Math.min(1, fs[i]));
			if (i > 0 && v <= f[i - 1]) {
				v = Math.nextUp(f[i - 1]);
			}
			f[i] = v;
		}
		if (f.length > 0 && f[f.length - 1] > 1f) {
			f[f.length - 1] = 1f;
			for (int i = f.length - 2; i >= 0 && f[i] >= f[i + 1]; --i) {
				f[i] = Math.nextDown(f[i + 1]);
			}
		}
		return f;
	}

	/**
	 * Converts AWT Color to internal Color.
	 *
	 * @param color AWT Color
	 * @return Internal Color
	 */
	public static Color fromAwtColor(java.awt.Color color) {
		float r = (short) color.getRed() / 255f;
		float g = (short) color.getGreen() / 255f;
		float b = (short) color.getBlue() / 255f;
		if (color.getAlpha() == 255) {
			return RGBColor.create(r, g, b);
		}
		float a = (short) color.getAlpha() / 255f;
		return RGBAColor.create(r, g, b, a);
	}

	/**
	 * Converts internal Color to AWT Color.
	 * 
	 * @param color Internal Color
	 * @return AWT Color
	 */
	public static java.awt.Color toAwtColor(Color color) {
		return new java.awt.Color(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha());
	}

	private static final double MAX_TILE_PIXELS = 1 << 23;

	/**
	 * Converts internal Pattern to AWT Paint.
	 * 
	 * @param pattern Internal Pattern
	 * @param gc      Graphics Context
	 * @return AWT Paint
	 */
	public static java.awt.Paint toAwtPaint(Pattern pattern, GC gc) {
		Image image = pattern.getImage();
		double width = image.getWidth();
		double height = image.getHeight();
		BufferedImage bimage;
		if (image instanceof RasterImageImpl) {
			bimage = displayable(((RasterImageImpl) image).getImage());
		} else {
			// The pixels of the device, all of them drawn on (2026-12-27): with one pixel a unit the tiles were coarse at a
			// higher resolution, and the rest of the last pixel left a line of the ground between them
			final AffineTransform at = gc.getTransform() == null ? new AffineTransform() : new AffineTransform(gc.getTransform());
			if (pattern.getTransform() != null) {
				at.concatenate(pattern.getTransform());
			}
			double scale = gc.getRasterResolution() / 72
					* Math.max(Math.hypot(at.getScaleX(), at.getShearY()), Math.hypot(at.getShearX(), at.getScaleY()));
			scale = scale > 0 ? Math.min(scale, Math.sqrt(MAX_TILE_PIXELS / (width * height))) : 1;
			final int w = Math.max(1, (int) Math.ceil(width * scale - 1e-4));
			final int h = Math.max(1, (int) Math.ceil(height * scale - 1e-4));
			bimage = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			final Graphics2D bg = bimage.createGraphics();
			if (gc instanceof G2DGC g2d) {
				bg.setRenderingHints(g2d.getGraphics2D().getRenderingHints());
			}
			bg.scale(w / width, h / height);
			image.drawTo(new G2DGC(bg, gc.getFontManager()));
			bg.dispose();
		}
		return new TexturePaint(bimage, new Rectangle2D.Double(0, 0, width, height));
	}

	/**
	 * The picture as Java2D shows it in its own colors (2026-12-27). Java2D takes the gray of a color model of its own
	 * making, as a PNG of gray with an alpha channel gets, for linear light and lightens it: letters of the gray 128 on
	 * a ground of 188 were not seen.
	 *
	 * @param image the decoded picture
	 * @return the picture, or a copy of it in RGB
	 */
	public static BufferedImage displayable(final BufferedImage image) {
		if (image.getType() != BufferedImage.TYPE_CUSTOM
				|| !(image.getColorModel() instanceof final ComponentColorModel model)
				|| model.getNumColorComponents() != 1) {
			return image;
		}
		final int width = image.getWidth(), height = image.getHeight();
		final BufferedImage out = new BufferedImage(width, height,
				model.hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
		final int[] row = new int[width];
		Object pixel = null;
		float[] components = null;
		for (int y = 0; y < height; ++y) {
			for (int x = 0; x < width; ++x) {
				pixel = image.getRaster().getDataElements(x, y, pixel);
				components = model.getNormalizedComponents(pixel, components, 0);
				final float alpha = model.hasAlpha() ? components[1] : 1;
				// (The model has divided a premultiplied sample by the alpha)
				row[x] = Math.round(alpha * 255) << 24
						| Math.max(0, Math.min(255, Math.round(components[0] * 255))) * 0x010101;
			}
			out.setRGB(0, y, width, 1, row, 0, width);
		}
		return out;
	}

	/**
	 * Draws a BufferedImage with specified dimensions.
	 * 
	 * @param g     Graphics2D context
	 * @param image Image to draw
	 * @param x     X coordinate
	 * @param y     Y coordinate
	 * @param w     Width
	 * @param h     Height
	 */
	public static void drawImage(Graphics2D g, BufferedImage image, double x, double y, double w, double h) {
		g.drawImage(image, new AffineTransform(w / image.getWidth(), 0, 0, h / image.getHeight(), x, y), null);
	}

	/**
	 * Converts internal FontFamily to AWT font family name.
	 * 
	 * @param ffe Internal FontFamily
	 * @return AWT font family name
	 */
	public static final String toAwtFamilyName(FontFamily ffe) {
		switch (ffe.getGenericFamily()) {
			case CURSIVE:
				return "SansSerif";// AWT doesn't support logical font family
			// 'cursive'.
			case FANTASY:
				return "SansSerif";// AWT doesn't support logical font family
			// 'fantasy'.
			case MONOSPACE:
				return "Monospaced";
			case SANS_SERIF:
				return "SansSerif";
			case SERIF:
				return "Serif";

			default:
				return ffe.getName();
		}

	}

	/**
	 * Sets AWT TextAttributes based on FontStyle.
	 * 
	 * @param atts      Map to store attributes
	 * @param fontStyle From FontStyle
	 */
	public static final void setFontAttributes(Map<TextAttribute, Object> atts, FontStyle fontStyle) {
		atts.put(TextAttribute.SIZE, Float.valueOf((float) fontStyle.getSize()));

		Float weight;
		switch (fontStyle.getWeight()) {
			case W_100:
				weight = TextAttribute.WEIGHT_EXTRA_LIGHT;
				break;
			case W_200:
				weight = TextAttribute.WEIGHT_LIGHT;
				break;
			case W_300:
				weight = TextAttribute.WEIGHT_DEMILIGHT;
				break;
			case W_400:
				weight = TextAttribute.WEIGHT_REGULAR;
				break;
			case W_500:
				weight = TextAttribute.WEIGHT_SEMIBOLD;
				break;
			case W_600:
				weight = TextAttribute.WEIGHT_DEMIBOLD;
				break;
			case W_700:
				weight = TextAttribute.WEIGHT_BOLD;
				break;
			case W_800:
				weight = TextAttribute.WEIGHT_EXTRABOLD;
				break;
			case W_900:
				weight = TextAttribute.WEIGHT_ULTRABOLD;
				break;
			default:
				throw new IllegalStateException();
		}
		atts.put(TextAttribute.WEIGHT, weight);

		Float posture;
		switch (fontStyle.getStyle()) {
			case NORMAL:
				posture = TextAttribute.POSTURE_REGULAR;
				break;
			case ITALIC:
			case OBLIQUE:
				posture = TextAttribute.POSTURE_OBLIQUE;
				break;
			default:
				throw new IllegalStateException();
		}
		atts.put(TextAttribute.POSTURE, posture);
	}

	private static final class AwtFontNames {
		private static final Map<String, String> BY_NORMALIZED_NAME = load();

		private static Map<String, String> load() {
			final var names = new HashMap<String, String>();
			final var fonts = GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts();
			for (final var font : fonts) {
				final var name = font.getFontName();
				LOGGER.fine(name);
				names.put(FontUtils.normalizeName(name), name);
			}
			return Map.copyOf(names);
		}
	}

	/**
	 * Checks if a font is available in the local graphics environment.
	 * 
	 * @param fontName Font name to check
	 * @return True if available
	 */
	public static boolean isAvailable(final String fontName) {
		return AwtFontNames.BY_NORMALIZED_NAME.containsKey(FontUtils.normalizeName(fontName));
	}

	/**
	 * Gets the AWT font name for a normalized font name.
	 * 
	 * @param fontName Normalized font name
	 * @return AWT font name
	 */
	public static String toAwtFontName(final String fontName) {
		return AwtFontNames.BY_NORMALIZED_NAME.get(FontUtils.normalizeName(fontName));
	}

	/**
	 * Refuses an image whose pixel count, read from its header, exceeds a limit.
	 * The reader must already have its input set. Nothing is decoded.
	 * <p>
	 * For GIF the logical screen size counts as well: ImageIO decodes the first
	 * frame, but the AWT Toolkit fallback in {@link #loadImage} paints the whole
	 * logical screen. If the size cannot be read while a limit is in force, the
	 * image is refused too (an unreadable header would fail to decode anyway, and
	 * the fallback decoder would learn the size only after allocating it).
	 * </p>
	 *
	 * <p>
	 * The input stream and the reader are left as they were found: the stream at
	 * its position and the reader with a fresh input. A reader that has read the
	 * header remembers it; the JDK PNG reader then skipped the header again after
	 * a caller rewound the stream, read the signature as a chunk and failed, so
	 * every PNG without alpha was refused as unreadable once a limit was set
	 * (2026-10-04).
	 * </p>
	 *
	 * @param reader ImageReader with its input set
	 * @param limit  maximum width x height; negative means no limit
	 * @throws ImageTooLargeException if the image is larger than the limit
	 */
	public static void checkPixelLimit(final ImageReader reader, final long limit) throws ImageTooLargeException {
		if (limit < 0) {
			return;
		}
		final ImageInputStream input = reader
				.getInput() instanceof final ImageInputStream in ? in : null;
		long start = -1;
		if (input != null) {
			try {
				start = input.getStreamPosition();
			} catch (final IOException e) {
				// Unable to rewind; nothing more.
			}
		}
		long width, height;
		try {
			width = reader.getWidth(0);
			height = reader.getHeight(0);
			final WebPFile.Canvas canvas = canvas(reader);
			if (canvas != null) {
				width = Math.max(width, canvas.width());
				height = Math.max(height, canvas.height());
			}
		} catch (final IOException | RuntimeException e) {
			throw new ImageTooLargeException(-1, -1, limit, e);
		} finally {
			if (start >= 0) {
				try {
					input.seek(start);
					reader.setInput(input, reader.isSeekForwardOnly(), reader.isIgnoringMetadata());
				} catch (final IOException | IndexOutOfBoundsException e) {
					// Unable to rewind; nothing more.
				}
			}
		}
		if (width <= 0 || height <= 0) {
			throw new ImageTooLargeException(-1, -1, limit, null);
		}
		if (width * height > limit) {
			throw new ImageTooLargeException(width, height, limit, null);
		}
	}

	/**
	 * Returns the size of the image a reader has set: that of its canvas for a GIF or an animated WebP, whose first frame
	 * alone the reader tells (2026-12-27).
	 */
	public static Dimension getSize(final ImageReader reader) throws IOException {
		final WebPFile.Canvas canvas = canvas(reader);
		return canvas == null ? new Dimension(reader.getWidth(0), reader.getHeight(0))
				: new Dimension(canvas.width(), canvas.height());
	}

	/** Whether the reader returns the first frame alone, not the picture. */
	public static boolean hasCanvas(final ImageReader reader) throws IOException {
		return canvas(reader) != null;
	}

	/** Where the first frame of a GIF or of an animated WebP is, or null. */
	private static WebPFile.Canvas canvas(final ImageReader reader) throws IOException {
		if (reader.getInput() instanceof WebPInputStream webp) {
			return webp.canvas();
		}
		final long[] screen = gifLogicalScreen(reader);
		if (screen == null || screen[0] <= 0 || screen[1] <= 0) {
			return null;
		}
		final var metadata = reader.getImageMetadata(0);
		if (metadata != null) {
			final var root = metadata.getAsTree("javax_imageio_gif_image_1.0");
			for (var node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
				if ("ImageDescriptor".equals(node.getNodeName())) {
					final var attrs = node.getAttributes();
					return new WebPFile.Canvas((int) screen[0], (int) screen[1],
							Integer.parseInt(attrs.getNamedItem("imageLeftPosition").getNodeValue()),
							Integer.parseInt(attrs.getNamedItem("imageTopPosition").getNodeValue()));
				}
			}
		}
		return null;
	}

	/**
	 * Returns the GIF logical screen dimensions (null for non-GIF images).
	 */
	private static long[] gifLogicalScreen(final ImageReader reader) throws IOException {
		if (!"gif".equalsIgnoreCase(reader.getFormatName())) {
			return null;
		}
		final IIOMetadata stream = reader.getStreamMetadata();
		if (stream == null) {
			return null;
		}
		final Node root = stream.getAsTree("javax_imageio_gif_stream_1.0");
		for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
			if ("LogicalScreenDescriptor".equals(n.getNodeName())) {
				final NamedNodeMap attrs = n.getAttributes();
				return new long[] { Long.parseLong(attrs.getNamedItem("logicalScreenWidth").getNodeValue()),
						Long.parseLong(attrs.getNamedItem("logicalScreenHeight").getNodeValue()) };
			}
		}
		return null;
	}

	// ImageIO returns the first frame alone, losing the transparent margins (2026-12-27).
	private static BufferedImage onCanvas(final ImageReader reader, final BufferedImage frame) throws IOException {
		final WebPFile.Canvas canvas = canvas(reader);
		if (canvas == null || canvas.width() == frame.getWidth() && canvas.height() == frame.getHeight()) {
			return frame;
		}
		final var image = new BufferedImage(canvas.width(), canvas.height(), BufferedImage.TYPE_INT_ARGB);
		final var graphics = image.createGraphics();
		try {
			graphics.drawImage(frame, canvas.x(), canvas.y(), null);
		} finally {
			graphics.dispose();
		}
		return image;
	}

	/**
	 * Loads a BufferedImage from an ImageInputStream.
	 *
	 * @param reader  ImageReader
	 * @param imageIn ImageInputStream
	 * @return Loaded BufferedImage
	 * @throws IOException If an I/O error occurs
	 */
	public static BufferedImage loadImage(ImageReader reader, ImageInputStream imageIn) throws IOException {
		return loadImage(reader, imageIn, -1L);
	}

	/**
	 * Loads a BufferedImage from an ImageInputStream, refusing it before any
	 * decoding when it is larger than {@code pixelLimit}
	 * ({@link #checkPixelLimit}).
	 * <p>
	 * Errors of the virtual machine (out of memory, stack overflow) are not
	 * retried through another decoder: the AWT Toolkit fallback decodes on the
	 * JVM-wide "Image Fetcher" threads, so retrying an image that just
	 * exhausted the heap there stalls every other conversion's images as well.
	 * </p>
	 *
	 * @param reader     ImageReader
	 * @param imageIn    ImageInputStream
	 * @param pixelLimit maximum width x height; negative means no limit
	 * @return Loaded BufferedImage
	 * @throws IOException If an I/O error occurs, or {@link ImageTooLargeException}
	 */
	public static BufferedImage loadImage(ImageReader reader, ImageInputStream imageIn, final long pixelLimit)
			throws IOException {
		try {
			// Always read from the beginning: the caller may have just read metadata (EXIF) and advanced the position
			// (2026-10-05). Previously, rewinding occurred only with a limit; ImageIO failed to read GIFs from the middle
			// and fell back to AWT Toolkit. Toolkit advances animation in the background, so the frame depended on execution speed.
			imageIn.seek(0);
			if (pixelLimit >= 0) {
				reader.setInput(imageIn);
				checkPixelLimit(reader, pixelLimit);
				imageIn.seek(0);
			}
			BufferedImage buffer = null;
			if ("png".equalsIgnoreCase(reader.getFormatName())) {
				// PNG gAMA gamma correction (2026-08-01, replacing about 2,500 lines of the old custom JAI-based decoder).
				// ImageIO does not apply gAMA chunks during decoding, but browsers do.
				// Preserve behavior by applying the same "gamma LUT with display exponent 2.2" as the old decoder
				// to the ImageIO decoding result (fixed by the visual golden
				// 0115-z-index/000-ABSOLUTE, using order.png with gAMA 0.22727).
				try {
					buffer = decodePngWithGamma(reader, imageIn);
				} catch (VirtualMachineError e) {
					throw e;
				} catch (Throwable e) {
					buffer = null;
					imageIn.seek(0);
				}
			}
			if (buffer == null) {
				try {
					// Use ImageIO

					// Workaround for an ImageIO JPEG decoder defect: streams whose
					// SOI marker (FFD8) is immediately followed by DQT (FFDB) carry
					// no JFIF/EXIF/Adobe APPn segment, and ImageIO then guesses the
					// wrong color transform, producing inverted colors. Detect that
					// shape and bail out so decoding falls through to the AWT
					// Toolkit decoder below, which handles these files correctly.
					if ("JPEG".equalsIgnoreCase(reader.getFormatName())) {
						for (int i = 0; i < 100; ++i) {
							if (imageIn.read() == 0xFF) {
								if (imageIn.read() == 0xD8) {
									if (imageIn.read() == 0xFF) {
										if (imageIn.read() == 0xDB) {
											throw new Exception("Unreadable JPEG");
										}
									}
									break;
								}
							}
						}
						imageIn.seek(0);
					}

					reader.setInput(imageIn);
					buffer = reader.read(0);
					if ("gif".equalsIgnoreCase(reader.getFormatName())) {
						if (buffer.getHeight() <= 4) {
							final BufferedImage rows = readShortInterlacedGif(reader, imageIn);
							if (rows != null) {
								buffer = rows;
							}
						}
					}
					buffer = onCanvas(reader, buffer);
				} catch (VirtualMachineError e1) {
					throw e1;
				} catch (Throwable e1) {
					LOGGER.log(Level.FINE, "loadImage", e1);

					// Use Toolkit
					try {
						imageIn.seek(0);
						ByteArrayOutputStream out = new ByteArrayOutputStream();
						byte[] buff = new byte[8192];
						for (int len = imageIn.read(buff); len != -1; len = imageIn.read(buff)) {
							out.write(buff, 0, len);
						}
						java.awt.Image image = Toolkit.getDefaultToolkit().createImage(out.toByteArray());
						MediaTracker tracker = new MediaTracker(new Canvas());
						tracker.addImage(image, 0);
						tracker.waitForAll();
						buffer = new BufferedImage(image.getWidth(null), image.getHeight(null),
								BufferedImage.TYPE_INT_ARGB);
						buffer.getGraphics().drawImage(image, 0, 0, null);
					} catch (IOException ioe) {
						throw ioe;
					} catch (VirtualMachineError e2) {
						throw e2;
					} catch (Throwable e2) {
						IOException ioe = new IOException(e2.getMessage());
						ioe.initCause(e2);
						throw ioe;
					}
				}
			}
			return buffer;
		} finally {
			reader.dispose();
		}
	}

	/**
	 * Decodes the first frame of an interlaced GIF of up to 4 rows in stored order and puts each row where the four
	 * passes of the interlace place it, or returns null when the GIF is not interlaced or cannot be read so
	 * (2026-12-12, www.jsnfs.or.jp: the repeat-y background of its text column, 857 x 4 pixels, drew a red line every 3pt
	 * across the text and the menu). The JDK reader steps over one empty pass only: the second starts at row 4, past such
	 * an image, and took the row of the third, so the rows came out of order and the last stayed at palette index 0.
	 */
	static BufferedImage readShortInterlacedGif(final ImageReader reader, final ImageInputStream imageIn) {
		try {
			imageIn.seek(0);
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buff = new byte[8192];
			for (int len = imageIn.read(buff); len != -1; len = imageIn.read(buff)) {
				out.write(buff, 0, len);
			}
			final byte[] gif = out.toByteArray();
			// The header and the logical screen descriptor, then the global color table
			int pos = 13;
			if ((gif[10] & 0x80) != 0) {
				pos += 3 << ((gif[10] & 7) + 1);
			}
			// The extensions before the first image descriptor: an introducer, a label and data sub-blocks
			while ((gif[pos] & 0xff) == 0x21) {
				pos += 2;
				for (int length; (length = gif[pos] & 0xff) != 0;) {
					pos += length + 1;
				}
				++pos;
			}
			// The packed field of the image descriptor, its interlace flag
			if ((gif[pos] & 0xff) != 0x2c || (gif[pos + 9] & 0x40) == 0) {
				return null;
			}
			gif[pos + 9] &= ~0x40;
			reader.setInput(new MemoryCacheImageInputStream(new ByteArrayInputStream(gif)));
			final BufferedImage stored = reader.read(0);
			final WritableRaster rows = stored.getRaster().createCompatibleWritableRaster();
			final int[] starts = { 0, 4, 2, 1 }, steps = { 8, 8, 4, 2 };
			Object row = null;
			for (int pass = 0, from = 0; pass < starts.length; ++pass) {
				for (int y = starts[pass]; y < stored.getHeight(); y += steps[pass]) {
					row = stored.getRaster().getDataElements(0, from++, stored.getWidth(), 1, row);
					rows.setDataElements(0, y, stored.getWidth(), 1, row);
				}
			}
			return new BufferedImage(stored.getColorModel(), rows, stored.isAlphaPremultiplied(), null);
		} catch (VirtualMachineError e) {
			throw e;
		} catch (Throwable e) {
			LOGGER.log(Level.FINE, "readShortInterlacedGif", e);
			return null;
		}
	}

	/**
	 * Decodes PNG with ImageIO and, if a gAMA chunk is present, applies the same gamma LUT
	 * as the old JAI-based decoder (decoding exponent = 1 / (fileGamma × display exponent 2.2)).
	 * Ignores fallback gAMA when sRGB or iCCP is present (2026-12-27).
	 * Skips the LUT when effectively identity (standard gAMA=1/2.2).
	 */
	private static BufferedImage decodePngWithGamma(final ImageReader reader, final ImageInputStream imageIn)
			throws IOException {
		reader.setInput(imageIn);
		final BufferedImage image = reader.read(0);
		final double exponent = pngGammaExponent(reader);
		if (exponent == 1.0) {
			return image;
		}
		// getRGB converts CS_GRAY to sRGB first, so applying gAMA to it brightens gray twice (2026-12-27).
		final var raster = image.getRaster();
		final var model = image.getColorModel();
		final boolean indexed = model instanceof IndexColorModel;
		final boolean gray = model.getNumColorComponents() == 1;
		final int max = indexed ? 255 : (1 << raster.getSampleModel().getSampleSize(0)) - 1;
		final int[] lut = new int[max + 1];
		for (int i = 0; i <= max; ++i) {
			lut[i] = (int) (Math.pow((double) i / max, exponent) * 255.0 + 0.5);
		}
		final int w = image.getWidth(), h = image.getHeight();
		final BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		final int[] row = new int[w];
		for (int y = 0; y < h; ++y) {
			for (int x = 0; x < w; ++x) {
				if (indexed) {
					final int argb = model.getRGB(raster.getSample(x, y, 0));
					row[x] = (argb & 0xFF000000) | (lut[(argb >> 16) & 255] << 16)
							| (lut[(argb >> 8) & 255] << 8) | lut[argb & 255];
				} else {
					final int r = lut[raster.getSample(x, y, 0)];
					final int g = gray ? r : lut[raster.getSample(x, y, 1)];
					final int b = gray ? r : lut[raster.getSample(x, y, 2)];
					final int a = model.hasAlpha()
							? (raster.getSample(x, y, model.getNumColorComponents()) * 255 + max / 2) / max : 255;
					row[x] = (a << 24) | (r << 16) | (g << 8) | b;
				}
			}
			out.setRGB(0, y, w, 1, row, 0, w);
		}
		return out;
	}

	/**
	 * Returns the PNG gamma decoding exponent (1.0 if no correction is needed).
	 */
	private static double pngGammaExponent(final ImageReader reader) {
		try {
			final Node tree = reader.getImageMetadata(0).getAsTree("javax_imageio_png_1.0");
			Double fileGamma = null;
			for (Node node = tree.getFirstChild(); node != null; node = node.getNextSibling()) {
				if ("sRGB".equals(node.getNodeName()) || "iCCP".equals(node.getNodeName())) {
					// A color profile takes precedence over the fallback gamma (2026-12-27).
					return 1.0;
				}
				if ("gAMA".equals(node.getNodeName())) {
					final Node value = node.getAttributes().getNamedItem("value");
					fileGamma = Double.parseDouble(value.getNodeValue()) / 100000.0;
				}
			}
			if (fileGamma == null || fileGamma <= 0) {
				return 1.0;
			}
			final double exponent = 1.0 / (fileGamma * 2.2);
			// Standard sRGB-equivalent gamma (gAMA=45455) is identity: skip the LUT. Include the common 45000 (exponent 1.0101).
			// (2026-10-05: ±0.01 barely excluded it, enlarging a color-chart PNG by converting it to ARGB with almost no color change.)
			return Math.abs(exponent - 1.0) < 0.02 ? 1.0 : exponent;
		} catch (final Exception e) {
			return 1.0;
		}
	}

	/**
	 * Decodes internal line cap to LineCap enum.
	 *
	 * @param lineCap Line cap value
	 * @return LineCap enum
	 */
	public static LineCap decodeLineCap(final short lineCap) {
		switch (lineCap) {
			case 0:
				return LineCap.BUTT;
			case 1:
				return LineCap.ROUND;
			case 2:
				return LineCap.SQUARE;
			default:
				throw new IllegalStateException();
		}
	}

	/**
	 * Decodes internal line join to LineJoin enum.
	 *
	 * @param lineJoin Line join value
	 * @return LineJoin enum
	 */
	public static LineJoin decodeLineJoin(final short lineJoin) {
		switch (lineJoin) {
			case 0:
				return LineJoin.MITER;
			case 1:
				return LineJoin.ROUND;
			case 2:
				return LineJoin.BEVEL;
			default:
				throw new IllegalStateException();
		}
	}
}
