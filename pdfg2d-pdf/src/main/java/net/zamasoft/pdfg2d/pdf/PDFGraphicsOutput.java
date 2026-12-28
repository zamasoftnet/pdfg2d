package net.zamasoft.pdfg2d.pdf;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

import net.zamasoft.pdfg2d.gc.paint.CMYKColor;
import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.Color.Type;
import net.zamasoft.pdfg2d.gc.paint.DeviceNColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.paint.SpotColor;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.util.ColorUtils;

/**
 * Abstract base for writing PDF graphics content to an output stream.
 * <p>
 * Provides typed write helpers for the most common PDF content-stream
 * constructs that deal with coordinate geometry and colour: positions,
 * rectangles, affine transforms, fill/stroke colours, and resource
 * references.
 * </p>
 * <p>
 * Coordinate system: pdfg2d uses a top-left origin internally, but PDF uses a
 * bottom-left origin.  The {@code write*} helpers in this class perform the
 * y-flip ({@code pdfY = height - javaY}) automatically.
 * </p>
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public abstract class PDFGraphicsOutput extends PDFOutput {
	protected final double width, height;

	private int coordinatePrecision;

	public int getCoordinatePrecision() {
		return this.coordinatePrecision;
	}

	public void setCoordinatePrecision(final int digits) {
		this.coordinatePrecision = digits;
	}

	/** Whether two coordinates are written as the same number. */
	public boolean same(final double a, final double b) {
		if (a == b) {
			return true;
		}
		final double unit = Math.pow(10, Math.max(this.getPrecision(), this.coordinatePrecision));
		return Math.round(a * unit) == Math.round(b * unit);
	}

	// At high zoom, subtracting tiny y values from the page height loses them in float readers (2026-12-27).
	public double getOriginY() {
		return this.originY(this.coordinatePrecision);
	}

	private double originY(final int digits) {
		return digits > this.getPrecision() ? 0 : this.height;
	}

	protected final PDFWriter pdfWriter;

	/**
	 * Constructs a PDFGraphicsOutput.
	 *
	 * @param pdfWriter the PDF writer that owns this output
	 * @param out       the underlying output stream
	 * @param width     the width of the graphics area in points
	 * @param height    the height of the graphics area in points
	 * @throws IOException if an I/O error occurs
	 */
	public PDFGraphicsOutput(final PDFWriter pdfWriter, final OutputStream out, final double width,
			final double height) throws IOException {
		super(out, pdfWriter.getParams().platformEncoding());
		final var params = pdfWriter.getParams();
		this.setPrecision(params.precision());
		this.width = width;
		this.height = height;
		this.pdfWriter = pdfWriter;
	}

	/** Graphics states saved in this stream and not restored yet. */
	private int savedStates;

	/** Writes q; returns how deep the states are nested. */
	public int saveState() throws IOException {
		this.writeOperator("q");
		return ++this.savedStates;
	}

	/** Writes Q. */
	public void restoreState() throws IOException {
		--this.savedStates;
		this.writeOperator("Q");
	}

	/** The states of the outermost {@code GC} state are restored here: a stream has to balance q and Q (2026-12-27). */
	@Override
	public void close() throws IOException {
		while (this.savedStates > 0) {
			this.restoreState();
		}
		super.close();
	}

	/**
	 * Returns the creating PDFWriter.
	 * 
	 * @return the PDFWriter
	 */
	public PDFWriter getPdfWriter() {
		return this.pdfWriter;
	}

	private CMYKColor toCMYK(final Color color) throws IOException {
		if (color.getColorType() == Type.CMYK) {
			return (CMYKColor) color;
		}
		final var cmyk = ((PDFWriterImpl) this.pdfWriter).colorConverter()
				.toCMYK(color.getRed(), color.getGreen(), color.getBlue());
		return CMYKColor.create(cmyk[CMYKColor.C], cmyk[CMYKColor.M], cmyk[CMYKColor.Y], cmyk[CMYKColor.K]);
	}

	/**
	 * Returns the width of the graphics area in PDF user units (points).
	 *
	 * @return the width in points
	 */
	public double getWidth() {
		return width;
	}

	/**
	 * Returns the height of the graphics area in PDF user units (points).
	 *
	 * @return the height in points
	 */
	public double getHeight() {
		return height;
	}

	/**
	 * Declares that a named resource of a given type is used in this content stream.
	 * The resource must have been registered with the PDF writer before use.
	 *
	 * @param type the PDF resource type (e.g., "Font", "XObject", "Pattern")
	 * @param name the resource name
	 * @throws IOException if an I/O error occurs
	 */
	public abstract void useResource(String type, String name) throws IOException;

	/**
	 * Opens a marked-content sequence for real content in a tagged PDF and
	 * returns its MCID. The base implementation (patterns, group images,
	 * untagged documents) does nothing and returns {@code -1}; page outputs
	 * of tagged documents override this.
	 *
	 * @param role the structure type used when no structure element is open
	 * @param alt  an alternate description (for figures), or {@code null}
	 * @return the MCID, or {@code -1} when no sequence was opened
	 * @throws IOException if an I/O error occurs
	 */
	public int beginMark(final String role, final String alt) throws IOException {
		return -1;
	}

	/** Whether what is drawn here has a place in the structure of the document. */
	public boolean isTagged() {
		return false;
	}

	/**
	 * Opens an element for a part of a line where the structure is now, until {@link #endStructPart()}.
	 *
	 * @param role the structure type, such as {@code "Ruby"}
	 */
	public void beginStructPart(final String role) {
	}

	/** Ends what {@link #beginStructPart} began. */
	public void endStructPart() {
	}

	/**
	 * Opens an artifact marked-content sequence (decorative content that is
	 * not part of the logical structure). Returns {@code false} when the
	 * document is not tagged.
	 *
	 * @return {@code true} when a sequence was opened
	 * @throws IOException if an I/O error occurs
	 */
	public boolean beginArtifact() throws IOException {
		return false;
	}

	/**
	 * Closes the innermost marked-content sequence opened by
	 * {@link #beginMark} or {@link #beginArtifact}.
	 *
	 * @throws IOException if an I/O error occurs
	 */
	public void endMark() throws IOException {
	}

	/**
	 * Opens a marked-content sequence whose enclosed content is semantically
	 * replaced by {@code actualText}. The value is serialized by the existing
	 * PDF text-string writer, including UTF-16 encoding when required.
	 *
	 * <p>
	 * Marked-content {@code ActualText} requires PDF 1.5 or later. For an older
	 * target version this method and the matching {@link #endActualText()} are
	 * no-ops rather than emitting invalid content.
	 * </p>
	 *
	 * @param actualText replacement text in logical reading order
	 * @throws IOException if an I/O error occurs
	 * @since 1.3
	 */
	public void beginActualText(final String actualText) throws IOException {
		if (this.pdfWriter.getParams().version().v < PDFParams.Version.V_1_5.v) {
			return;
		}
		final String replacement = Objects.requireNonNull(actualText, "actualText");
		this.writeName("Span");
		this.startHash();
		this.writeName("ActualText");
		this.writeText(replacement);
		this.endHash();
		this.writeOperator("BDC");
	}

	/**
	 * Closes the sequence opened by {@link #beginActualText(String)}. This is a
	 * no-op for target versions earlier than PDF 1.5.
	 *
	 * @throws IOException if an I/O error occurs
	 * @since 1.3
	 */
	public void endActualText() throws IOException {
		if (this.pdfWriter.getParams().version().v < PDFParams.Version.V_1_5.v) {
			return;
		}
		this.writeOperator("EMC");
	}

	/**
	 * Writes coordinates relative to the bottom-left origin of PDF.
	 * 
	 * @param x X coordinate (top-left origin)
	 * @param y Y coordinate (top-left origin)
	 * @throws IOException If an I/O error occurs
	 */
	public void writePosition(final double x, final double y) throws IOException {
		this.writeRealExact(x, this.coordinatePrecision);
		this.writeRealExact(this.getOriginY() - y, this.coordinatePrecision);
	}

	/**
	 * Writes a rectangle specified by two points.
	 * 
	 * @param x1 X1 coordinate
	 * @param y1 Y1 coordinate
	 * @param x2 X2 coordinate
	 * @param y2 Y2 coordinate
	 * @throws IOException If an I/O error occurs
	 */
	public void writeRectangle(final double x1, final double y1, final double x2, final double y2) throws IOException {
		this.startArray();
		this.writePosition(x1, y2);
		this.writePosition(x2, y1);
		this.endArray();
	}

	/**
	 * Writes a rectangle in 're' (rectangle) operator format: x, y, width, height.
	 * Note: PDF 're' operator uses bottom-left origin.
	 * 
	 * @param x      X coordinate (top-left origin)
	 * @param y      Y coordinate (top-left origin)
	 * @param width  Rectangle width
	 * @param height Rectangle height
	 * @throws IOException If an I/O error occurs
	 */
	public void writeRect(final double x, final double y, final double width, final double height) throws IOException {
		this.writePosition(x, y + height);
		this.writeRealExact(width, this.coordinatePrecision);
		this.writeRealExact(height, this.coordinatePrecision);
	}

	/**
	 * Writes an affine transformation matrix in PDF 'cm' operator format.
	 * 
	 * @param at The affine transform to write
	 * @throws IOException If an I/O error occurs
	 */
	public void writeTransform(final AffineTransform at) throws IOException {
		this.writeTransform(at, this.coordinatePrecision);
	}

	public void writeTransform(final AffineTransform at, final int digits) throws IOException {
		final var pdf = new AffineTransform(1, 0, 0, -1, 0, this.getOriginY());
		pdf.concatenate(at);
		pdf.concatenate(new AffineTransform(1, 0, 0, -1, 0, this.originY(digits)));
		this.writeMatrix(pdf.getScaleX(), pdf.getShearY(), pdf.getShearX(), pdf.getScaleY(),
				pdf.getTranslateX(), pdf.getTranslateY());
		this.coordinatePrecision = digits;
	}

	// Image matrices can exceed the page coordinate limit even for tiny visible sprites (2026-12-27).
	public void writeMatrix(final double a, final double b, final double c, final double d,
			final double e, final double f) throws IOException {
		writeMatrix(this, a, b, c, d, e, f, this.coordinatePrecision);
	}

	public static void writeMatrix(final PDFOutput out, final double[] matrix) throws IOException {
		writeMatrix(out, matrix[0], matrix[1], matrix[2], matrix[3], matrix[4], matrix[5], out.getPrecision());
	}

	private static void writeMatrix(final PDFOutput out, final double a, final double b, final double c,
			final double d, final double e, final double f, final int digits) throws IOException {
		out.writeRealCoefficient(a);
		out.writeRealCoefficient(b);
		out.writeRealCoefficient(c);
		out.writeRealCoefficient(d);
		out.writeRealExact(e, digits);
		out.writeRealExact(f, digits);
	}

	/**
	 * Writes the fill color (non-stroking color).
	 * 
	 * @param color The color to set
	 * @throws IOException If an I/O error occurs
	 */
	public void writeFillColor(final Color color) throws IOException {
		final var params = this.pdfWriter.getParams();
		// Spot/DeviceN colors are never converted; their alternates follow the
		// color mode inside the Separation/DeviceN color space instead.
		final var named = color.getColorType() == Type.SPOT || color.getColorType() == Type.DEVICEN;
		final var processedColor = named ? color : switch (params.effectiveColorMode()) {
			case GRAY -> (color.getColorType() != Type.GRAY) ? ColorUtils.toGray(color) : color;
			case CMYK -> this.toCMYK(color);
			default -> color;
		};

		switch (processedColor.getColorType()) {
			case GRAY -> {
				this.writeReal(processedColor.getComponent(0));
				this.writeOperator("g");
			}
			case RGB, RGBA -> {
				final var icc = this.pdfWriter.useICCBasedRGB();
				if (icc != null) {
					this.useResource("ColorSpace", icc);
					this.writeName(icc);
					this.writeOperator("cs");
					this.writeReal(processedColor.getComponent(RGBColor.R));
					this.writeReal(processedColor.getComponent(RGBColor.G));
					this.writeReal(processedColor.getComponent(RGBColor.B));
					this.writeOperator("scn");
				} else {
					this.writeReal(processedColor.getComponent(RGBColor.R));
					this.writeReal(processedColor.getComponent(RGBColor.G));
					this.writeReal(processedColor.getComponent(RGBColor.B));
					this.writeOperator("rg");
				}
			}
			case CMYK -> {
				this.writeReal(processedColor.getComponent(CMYKColor.C));
				this.writeReal(processedColor.getComponent(CMYKColor.M));
				this.writeReal(processedColor.getComponent(CMYKColor.Y));
				this.writeReal(processedColor.getComponent(CMYKColor.K));
				this.writeOperator("k");
			}
			case SPOT -> {
				final var spot = (SpotColor) processedColor;
				final var csName = this.pdfWriter.useSeparation(spot.name(), spot.alternate());
				this.useResource("ColorSpace", csName);
				this.writeName(csName);
				this.writeOperator("cs");
				this.writeReal(spot.tint());
				this.writeOperator("scn");
			}
			case DEVICEN -> {
				final var devn = (DeviceNColor) processedColor;
				final var csName = this.pdfWriter.useDeviceN(devn.colorants());
				this.useResource("ColorSpace", csName);
				this.writeName(csName);
				this.writeOperator("cs");
				for (final var tint : devn.tints()) {
					this.writeReal(tint);
				}
				this.writeOperator("scn");
			}
			default -> throw new IllegalStateException("Unsupported color type: " + processedColor.getColorType());
		}
	}

	/**
	 * Writes the stroke color.
	 * 
	 * @param color The color to set
	 * @throws IOException If an I/O error occurs
	 */
	public void writeStrokeColor(final Color color) throws IOException {
		final var params = this.pdfWriter.getParams();
		if (color.getColorType() == Type.SPOT) {
			final var spot = (SpotColor) color;
			final var csName = this.pdfWriter.useSeparation(spot.name(), spot.alternate());
			this.useResource("ColorSpace", csName);
			this.writeName(csName);
			this.writeOperator("CS");
			this.writeReal(spot.tint());
			this.writeOperator("SCN");
			return;
		}
		if (color.getColorType() == Type.DEVICEN) {
			final var devn = (DeviceNColor) color;
			final var csName = this.pdfWriter.useDeviceN(devn.colorants());
			this.useResource("ColorSpace", csName);
			this.writeName(csName);
			this.writeOperator("CS");
			for (final var tint : devn.tints()) {
				this.writeReal(tint);
			}
			this.writeOperator("SCN");
			return;
		}
		final var processedColor = switch (params.effectiveColorMode()) {
			case GRAY -> (color.getColorType() != Type.GRAY) ? ColorUtils.toGray(color) : color;
			case CMYK -> this.toCMYK(color);
			default -> color;
		};

		switch (processedColor.getColorType()) {
			case GRAY -> {
				this.writeReal(processedColor.getComponent(0));
				this.writeOperator("G");
			}
			case RGB, RGBA -> {
				final var icc = this.pdfWriter.useICCBasedRGB();
				if (icc != null) {
					this.useResource("ColorSpace", icc);
					this.writeName(icc);
					this.writeOperator("CS");
					this.writeReal(processedColor.getComponent(RGBColor.R));
					this.writeReal(processedColor.getComponent(RGBColor.G));
					this.writeReal(processedColor.getComponent(RGBColor.B));
					this.writeOperator("SCN");
				} else {
					this.writeReal(processedColor.getComponent(RGBColor.R));
					this.writeReal(processedColor.getComponent(RGBColor.G));
					this.writeReal(processedColor.getComponent(RGBColor.B));
					this.writeOperator("RG");
				}
			}
			case CMYK -> {
				this.writeReal(processedColor.getComponent(CMYKColor.C));
				this.writeReal(processedColor.getComponent(CMYKColor.M));
				this.writeReal(processedColor.getComponent(CMYKColor.Y));
				this.writeReal(processedColor.getComponent(CMYKColor.K));
				this.writeOperator("K");
			}
			default -> throw new IllegalStateException("Unsupported color type: " + processedColor.getColorType());
		}
	}
}
