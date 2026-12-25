package net.zamasoft.pdfg2d.pdf.impl;

import net.zamasoft.pdfg2d.util.ImageInputStreamProxy;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.DirectColorModel;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.DeflaterOutputStream;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.FileCacheImageInputStream;
import javax.imageio.stream.FileCacheImageOutputStream;
import javax.imageio.stream.FileImageInputStream;
import javax.imageio.stream.ImageInputStream;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.MetadataException;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.twelvemonkeys.imageio.plugins.jpeg.JPEGImageReader;

import net.zamasoft.pdfg2d.g2d.util.G2DUtils;
import net.zamasoft.pdfg2d.g2d.util.PNGChunks;
import net.zamasoft.pdfg2d.g2d.util.ImageTooLargeException;
import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.image.util.TransformedImage;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.PDFFragmentOutput;
import net.zamasoft.pdfg2d.pdf.gc.PDFImage;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.pdf.util.codec.ASCII85OutputStream;
import net.zamasoft.pdfg2d.pdf.util.codec.ASCIIHexOutputStream;
import net.zamasoft.pdfg2d.pdf.util.io.FastBufferedOutputStream;
import net.zamasoft.zstream.resolver.Source;
import net.zamasoft.pdfg2d.util.ColorUtils;

/**
 * Handles the loading, scaling, and serialization of image resources into PDF
 * XObjects.
 * Supports various formats (JPEG, PNG, etc.), color mode conversions, and EXIF
 * orientation.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
class ImageFlow {
	private static final String JDELI_CLASS = "com.idrsolutions.image.JDeli";

	private final Logger LOG = Logger.getLogger(ImageFlow.class.getName());

	private final PDFWriterImpl pdfWriter;

	private final Map<String, ObjectRef> nameToResourceRef;

	private final PDFFragmentOutputImpl objectsFlow;

	private final XRefImpl xref;

	private final PDFParams params;

	/** Mapping from image URI (String) to image (PDFImage). */
	private final Map<URI, Image> images = new HashMap<>();

	/** Mapping from BufferedImage instance to image (PDFImage). */
	private final Map<BufferedImage, Image> bufferedImages = new IdentityHashMap<>();

	/**
	 * Generated images use a separate cache because their encoding policy differs. Its keys are weak
	 * (BufferedImage keeps Object's identity equality): blurred shadows and filter layers are new images that are
	 * written at once and never come back, and holding them kept every shadow's pixels until the end of the
	 * document (65MB on Docusaurus, 2026-10-09).
	 */
	private final Map<BufferedImage, Image> generatedImages = new java.util.WeakHashMap<>();

	private int imageNumber = 0;

	private static final short DEVICE_GRAY = 1;
	private static final short DEVICE_RGB = 2;
	private static final short DEVICE_CMYK = 3;

	private static boolean isJpegStartOfFrame(final int marker) {
		return (marker >= 0xC0 && marker <= 0xC3) || (marker >= 0xC5 && marker <= 0xC7)
				|| (marker >= 0xC9 && marker <= 0xCB) || (marker >= 0xCD && marker <= 0xCF);
	}

	/**
	 * Returns the component count recorded in a JPEG frame header without decoding
	 * the image. ImageIO readers may expose a converted RGB image type for a CMYK
	 * source (or, conversely, a JPEG-capable reader class may handle both RGB and
	 * CMYK), so the source header is the authoritative value for raw embedding.
	 */
	private static int jpegComponentCount(final ImageInputStream in) throws IOException {
		final long originalPosition = in.getStreamPosition();
		try {
			in.seek(0);
			if (in.readUnsignedShort() != 0xFFD8) {
				return -1;
			}
			for (;;) {
				int prefix;
				do {
					prefix = in.read();
					if (prefix == -1) {
						return -1;
					}
				} while (prefix != 0xFF);

				int marker;
				do {
					marker = in.read();
					if (marker == -1) {
						return -1;
					}
				} while (marker == 0xFF);

				if (marker == 0xD9 || marker == 0xDA) {
					return -1;
				}
				if (marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
					continue;
				}

				final int length = in.readUnsignedShort();
				if (length < 2) {
					return -1;
				}
				if (isJpegStartOfFrame(marker)) {
					if (length < 8) {
						return -1;
					}
					in.readUnsignedByte(); // sample precision
					in.readUnsignedShort(); // height
					in.readUnsignedShort(); // width
					return in.readUnsignedByte();
				}
				in.seek(in.getStreamPosition() + length - 2L);
			}
		} finally {
			in.seek(originalPosition);
		}
	}

	/**
	 * Returns the Adobe APP14 color transform, or {@code -1} when no Adobe APP14
	 * marker is present. The stream position is restored before returning.
	 */
	private static int adobeApp14Transform(final ImageInputStream in) throws IOException {
		final long originalPosition = in.getStreamPosition();
		try {
			in.seek(0);
			if (in.readUnsignedShort() != 0xFFD8) {
				return -1;
			}
			for (;;) {
				int prefix;
				do {
					prefix = in.read();
					if (prefix == -1) {
						return -1;
					}
				} while (prefix != 0xFF);

				int marker;
				do {
					marker = in.read();
					if (marker == -1) {
						return -1;
					}
				} while (marker == 0xFF);

				if (marker == 0xD9 || marker == 0xDA) {
					return -1;
				}
				if (marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
					continue;
				}

				final int length = in.readUnsignedShort();
				if (length < 2) {
					return -1;
				}
				if (marker == 0xEE && length >= 14) {
					final byte[] identifier = new byte[5];
					in.readFully(identifier);
					if (identifier[0] == 'A' && identifier[1] == 'd' && identifier[2] == 'o'
							&& identifier[3] == 'b' && identifier[4] == 'e') {
						in.skipBytes(6);
						return in.readUnsignedByte();
					}
				}
				in.seek(in.getStreamPosition() + length - 2L
						- (marker == 0xEE && length >= 14 ? 5L : 0L));
			}
		} finally {
			in.seek(originalPosition);
		}
	}

	/**
	 * Encodes an opaque CMYK image as an Adobe-style four-component JPEG: inverted samples behind an APP14 marker
	 * with transform 0, the form Photoshop writes and pass-through CMYK JPEGs take (they get the same inverted
	 * {@code /Decode}). Before 2026-10-20 CMYK output always fell back to Flate, ignoring a JPEG request
	 * (a publishing report: a 132 MB CMYK book against 18.6 MB in gray).
	 *
	 * @param image  opaque CMYK image
	 * @param writer JPEG writer chosen for the request; replaced by one that accepts rasters if it does not
	 * @param param  write parameters (quality)
	 * @param out    destination of the JPEG bytes
	 */
	private static void writeAdobeCmykJpeg(final BufferedImage image, final ImageWriter writer,
			final ImageWriteParam param, final OutputStream out) throws IOException {
		final var cm = image.getColorModel();
		final var source = image.getRaster();
		final var width = image.getWidth();
		final var height = image.getHeight();
		final var raster = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, width, height, 4, null);
		final var pixel = source.getDataElements(0, 0, null);
		final var components = new float[cm.getNumComponents()];
		final var inverted = new int[4];
		for (var y = 0; y < height; ++y) {
			for (var x = 0; x < width; ++x) {
				source.getDataElements(x, y, pixel);
				cm.getNormalizedComponents(pixel, components, 0);
				for (var c = 0; c < 4; ++c) {
					inverted[c] = 255 - Math.round(components[c] * 255);
				}
				raster.setPixel(x, y, inverted);
			}
		}
		var rasterWriter = writer;
		if (!rasterWriter.canWriteRasters()) {
			rasterWriter = null;
			for (final var i = ImageIO.getImageWritersByFormatName("jpeg"); i.hasNext();) {
				final var candidate = i.next();
				if (candidate.canWriteRasters()) {
					rasterWriter = candidate;
					break;
				}
				candidate.dispose();
			}
			if (rasterWriter == null) {
				throw new IOException("No JPEG encoder that writes four-component rasters is available.");
			}
		}
		// The JDK writer writes a raster as is (no color conversion); its own APP14 is replaced below
		final var encoded = new java.io.ByteArrayOutputStream();
		try (final var ios = new javax.imageio.stream.MemoryCacheImageOutputStream(encoded)) {
			rasterWriter.setOutput(ios);
			rasterWriter.write(null, new IIOImage(raster, null, null), param);
		} finally {
			if (rasterWriter != writer) {
				rasterWriter.dispose();
			}
		}
		out.write(withAdobeApp14(encoded.toByteArray()));
	}

	/**
	 * Returns the JPEG with every APP14 segment before the scan removed and one Adobe APP14 (version 100, no flags,
	 * transform 0) inserted after SOI.
	 */
	static byte[] withAdobeApp14(final byte[] jpeg) {
		final var out = new java.io.ByteArrayOutputStream(jpeg.length + 16);
		out.write(jpeg, 0, 2);
		out.write(new byte[] { (byte) 0xFF, (byte) 0xEE, 0x00, 0x0E, 'A', 'd', 'o', 'b', 'e', 0x00, 0x64, 0x00, 0x00,
				0x00, 0x00, 0x00 }, 0, 16);
		var pos = 2;
		while (pos + 4 <= jpeg.length && (jpeg[pos] & 0xFF) == 0xFF) {
			final var marker = jpeg[pos + 1] & 0xFF;
			if (marker == 0xDA) {
				break;
			}
			final var length = ((jpeg[pos + 2] & 0xFF) << 8) | (jpeg[pos + 3] & 0xFF);
			if (marker != 0xEE) {
				out.write(jpeg, pos, length + 2);
			}
			pos += length + 2;
		}
		out.write(jpeg, pos, jpeg.length - pos);
		return out.toByteArray();
	}

	private static int imageColorComponents(final ImageReader reader) throws IOException {
		var type = reader.getRawImageType(0);
		if (type == null) {
			final var types = reader.getImageTypes(0);
			if (types != null && types.hasNext()) {
				type = types.next();
			}
		}
		return type == null ? -1 : type.getColorModel().getNumColorComponents();
	}

	/**
	 * Returns the color model when every pixel is one int sample of a DirectColorModel (TYPE_INT_RGB, TYPE_INT_ARGB,
	 * TYPE_INT_ARGB_PRE ...), so that rows can be read as int arrays and converted with its int overloads; null
	 * otherwise (2026-10-09). Subclasses are left out: they may override the Object overloads.
	 */
	private static DirectColorModel intPixels(final ColorModel cm, final Raster raster) {
		return cm instanceof DirectColorModel dcm && cm.getClass() == DirectColorModel.class
				&& raster.getTransferType() == DataBuffer.TYPE_INT
				&& raster.getNumDataElements() == 1 && raster.getMinX() == 0 && raster.getMinY() == 0 ? dcm : null;
	}

	/**
	 * Scales an image sample-wise (bilinear on the raster) without any color
	 * conversion, so CMYK plates stay separated.
	 */
	private static BufferedImage scaleComponents(final BufferedImage source, final int width, final int height) {
		final var cm = source.getColorModel();
		final var target = new BufferedImage(cm, cm.createCompatibleWritableRaster(width, height),
				cm.isAlphaPremultiplied(), null);
		final var op = new AffineTransformOp(AffineTransform.getScaleInstance((double) width / source.getWidth(),
				(double) height / source.getHeight()), AffineTransformOp.TYPE_BILINEAR);
		op.filter(source.getRaster(), target.getRaster());
		source.flush();
		return target;
	}

	/**
	 * Converts an image to 1-component gray (gray+alpha when the source has
	 * alpha) using the same luminance as {@link ColorUtils#toGray}. Samples are
	 * written raw, so no gamma conversion of {@code CS_GRAY} is involved.
	 */
	private static BufferedImage toGrayImage(final BufferedImage source) {
		final var width = source.getWidth();
		final var height = source.getHeight();
		final var cm = source.getColorModel();
		final var hasAlpha = cm.hasAlpha();
		final BufferedImage gray;
		if (hasAlpha) {
			final var grayModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false,
					Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE);
			gray = new BufferedImage(grayModel, grayModel.createCompatibleWritableRaster(width, height), false, null);
		} else {
			gray = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
		}
		final var raster = source.getRaster();
		final var out = gray.getRaster();
		final var pixel = raster.getDataElements(0, 0, null);
		final var sample = new int[hasAlpha ? 2 : 1];
		for (var y = 0; y < height; ++y) {
			for (var x = 0; x < width; ++x) {
				raster.getDataElements(x, y, pixel);
				final var gr = ColorUtils.toGray(cm.getRed(pixel) / 255f, cm.getGreen(pixel) / 255f,
						cm.getBlue(pixel) / 255f);
				sample[0] = (int) (gr * 255f);
				if (hasAlpha) {
					sample[1] = cm.getAlpha(pixel);
				}
				out.setPixel(x, y, sample);
			}
		}
		return gray;
	}

	/**
	 * Constructs a new ImageFlow.
	 *
	 * @param pdfWriter         the owning writer, used for shared document resources
	 * @param nameToResourceRef the map from resource name to object reference used
	 *                          by the PDF resource dictionary
	 * @param objectsFlow       the fragment output to which image XObjects are
	 *                          written
	 * @param xref              the cross-reference table used to allocate new object
	 *                          numbers
	 * @param params            the PDF generation parameters (compression, color
	 *                          mode, version, etc.)
	 * @throws IOException if an I/O error occurs during initialization
	 */
	public ImageFlow(final PDFWriterImpl pdfWriter, final Map<String, ObjectRef> nameToResourceRef,
			final PDFFragmentOutputImpl objectsFlow,
			final XRefImpl xref, final PDFParams params) throws IOException {
		this.pdfWriter = pdfWriter;
		this.xref = xref;
		this.nameToResourceRef = nameToResourceRef;
		this.objectsFlow = objectsFlow;
		this.params = params;
	}

	static boolean isJDeliAvailable() {
		try {
			Class.forName(JDELI_CLASS);
			return true;
		} catch (ClassNotFoundException e) {
			return false;
		}
	}

	static void writeJpeg2000WithJDeli(final BufferedImage image, final OutputStream out) throws IOException {
		try {
			final Class<?> jdeliClass = Class.forName(JDELI_CLASS);
			final Method writeMethod = jdeliClass.getMethod("write", BufferedImage.class, String.class, OutputStream.class);
			writeMethod.invoke(null, image, "jpx", out);
		} catch (ClassNotFoundException e) {
			throw new IOException("JDeli JPEG2000 encoder is not available on the classpath.", e);
		} catch (NoSuchMethodException e) {
			throw new IOException("JDeli was found but does not expose JDeli.write(BufferedImage, String, OutputStream).", e);
		} catch (IllegalAccessException e) {
			throw new IOException("JDeli JPEG2000 writer method is not accessible.", e);
		} catch (InvocationTargetException e) {
			final Throwable cause = e.getCause();
			if (cause instanceof IOException ioException) {
				throw ioException;
			}
			throw new IOException("JDeli JPEG2000 writer failed.", cause);
		}
	}

	/**
	 * Loads an image from the given {@link Source} and registers it as a PDF image
	 * XObject, caching the result by URI so that the same image file is encoded
	 * only once.
	 *
	 * @param source the image source to load
	 * @return the {@link Image} descriptor for the loaded image
	 * @throws IOException if the image cannot be read or encoded
	 */
	public Image loadImage(final Source source) throws IOException {
		final var uri = source.getURI();
		var pdfImage = this.images.get(uri);
		if (pdfImage != null) {
			return pdfImage;
		}
		// Wrap stream to prevent ImageIO from closing the underlying source too early
		final ImageInputStream in = source.isFile() ? new FileImageInputStream(source.getFile()) {
			@Override
			public void flushBefore(final long pos) throws IOException {
				// Prevent reloading issues
			}
		} : new FileCacheImageInputStream(source.getInputStream(), null) {
			@Override
			public void flushBefore(final long pos) throws IOException {
				// Prevent reloading issues
			}
		};

		try {
			pdfImage = this.addImage(in, null, false);
			this.images.put(uri, pdfImage);
			return pdfImage;
		} finally {
			in.close();
		}
	}

	/**
	 * Registers an in-memory {@link BufferedImage} as a PDF image XObject, caching
	 * the result by identity so that the same {@code BufferedImage} object is
	 * encoded only once.
	 *
	 * @param image the buffered image to encode
	 * @return the {@link Image} descriptor for the encoded image
	 * @throws IOException if the image cannot be encoded
	 */
	public Image addImage(final BufferedImage image) throws IOException {
		final var pdfImage = this.bufferedImages.get(image);
		if (pdfImage != null) {
			return pdfImage;
		}
		final var res = this.addImage(null, image, false);
		this.bufferedImages.put(image, res);
		return res;
	}

	/**
	 * Registers a renderer-generated image without applying normal image resizing
	 * or lossy compression settings.
	 */
	public Image addGeneratedImage(final BufferedImage image) throws IOException {
		final var pdfImage = this.generatedImages.get(image);
		if (pdfImage != null) {
			return pdfImage;
		}
		final var res = this.addImage(null, image, true);
		this.generatedImages.put(image, res);
		return res;
	}

	/**
	 * Core image-encoding routine.  Exactly one of {@code source} and
	 * {@code originalImage} must be non-{@code null}.
	 * <p>
	 * The method selects the best compression strategy based on
	 * {@link PDFParams}, reads EXIF orientation metadata when available,
	 * optionally scales the image to the configured maximum dimensions,
	 * converts color space when needed, and writes the resulting PDF Image
	 * XObject (plus a soft-mask object for transparent images) to the
	 * {@link #objectsFlow}.
	 * </p>
	 *
	 * @param source        an {@link ImageInputStream} wrapping the raw image file,
	 *                      or {@code null} when the caller has already decoded it
	 * @param originalImage a pre-decoded {@link BufferedImage}, or {@code null}
	 *                      when the raw stream should be decoded here
	 * @param generated     whether to force lossless, unscaled generated-image encoding
	 * @return the {@link Image} descriptor, possibly wrapped in a
	 *         {@link TransformedImage} to account for EXIF orientation
	 * @throws IOException if an I/O error occurs during reading or writing
	 */
	private Image addImage(final ImageInputStream source, final BufferedImage originalImage,
			final boolean generated) throws IOException {
		final ImageInputStream imageIn = source == null ? null : PNGChunks.readable(source);
		var image = originalImage;
		int orientation = 1;
		ImageReader ir = null;

		final long pixelLimit = generated ? -1L : this.params.imagePixelLimit();
		if (imageIn != null) {
			JPEGImageReader cir = null;
			ImageReader jdkJpeg = null;
			final var iri = ImageIO.getImageReaders(imageIn);
			while (iri.hasNext()) {
				final var reader = iri.next();
				reader.setInput(imageIn);
				// Check the pixel limit from header dimensions before inspecting ICC or image type
				// (2026-10-03). If the image is known to be too large, do not try other readers.
				// If a reader cannot read the dimensions, try the next one as before;
				// check again below with the selected reader.
				try {
					G2DUtils.checkPixelLimit(reader, pixelLimit);
				} catch (final ImageTooLargeException e) {
					if (e.getWidth() >= 0) {
						reader.dispose();
						if (cir != null) {
							cir.dispose();
						}
						if (jdkJpeg != null) {
							jdkJpeg.dispose();
						}
						throw e;
					}
				}
				imageIn.seek(0);
				try {
					final var iti = reader.getImageTypes(0);
					if (iti != null && iti.hasNext()) {
						imageIn.seek(0);
						if (reader instanceof final JPEGImageReader jr) {
							cir = jr;
							continue;
						}
						if (reader.getClass().getName().startsWith("com.sun.imageio.plugins.jpeg.")) {
							// Defer the standard JDK JPEG reader because it cannot read CMYK (four components).
							// ImageIO registry order varies by environment
							// (the JDK reader was observed first in the daemon), so guarantee
							// TwelveMonkeys priority regardless of order (2026-08-10).
							jdkJpeg = reader;
							continue;
						}
						ir = reader;
						break;
					}
				} catch (final IOException e) {
					// Ignore and try next reader
				}
				reader.dispose();
				imageIn.seek(0);
			}
			if (ir == null) {
				if (cir != null) {
					ir = cir;
				} else if (jdkJpeg != null) {
					ir = jdkJpeg;
				} else {
					throw new IOException("No readable images found in the stream.");
				}
			} else if (cir != null) {
				cir.dispose();
			}
			// Check with the selected reader. If dimensions cannot be read and a limit is set, reject the image.
			try {
				G2DUtils.checkPixelLimit(ir, pixelLimit);
			} catch (final ImageTooLargeException e) {
				ir.dispose();
				throw e;
			}
			imageIn.seek(0);
		}

		int width, height;
		final var name = "I" + this.imageNumber;
		PDFImage pdfImage = null;
		try {

			final PDFParams.ColorMode colorMode = this.params.effectiveColorMode();
			final PDFParams.Compression streamCompression = generated
					? PDFParams.Compression.BINARY
					: this.params.compression();
			final PDFParams.Version pdfVersion = this.params.version();
			final boolean softMaskSupport = pdfVersion.allowsTransparency();
			final boolean jpeg2000Support = pdfVersion.v >= PDFParams.Version.V_1_5.v;
			// JPXDecode needs PDF 1.5. Below that (PDF 1.4, PDF/X-1a, PDF/X-3) a
			// JPEG 2000 request falls back to JPEG for both pass-through and
			// recompression.
			final PDFParams.ImageCompression imageCompression = generated
					? PDFParams.ImageCompression.FLATE
					: !jpeg2000Support && this.params.imageCompression() == PDFParams.ImageCompression.JPEG2000
							? PDFParams.ImageCompression.JPEG
							: this.params.imageCompression();
			PDFParams.ImageCompression imageType = PDFParams.ImageCompression.FLATE;
			String sourceFormatName = null;

			if (ir != null) {
				sourceFormatName = ir.getFormatName();
			}
			if (sourceFormatName != null && colorMode == PDFParams.ColorMode.PRESERVE) {
				if (this.params.jpegImage() == PDFParams.JPEGImage.RAW) {
					// Detection of original image format
					if (sourceFormatName.equalsIgnoreCase("jpeg")) {
						imageType = PDFParams.ImageCompression.JPEG;
					} else if (jpeg2000Support) {
						if (sourceFormatName.equalsIgnoreCase("jpeg 2000")) {
							imageType = PDFParams.ImageCompression.JPEG2000;
						}
					}
				} else if (imageCompression == PDFParams.ImageCompression.JPEG
						&& sourceFormatName.equalsIgnoreCase("jpeg")) {
					imageType = PDFParams.ImageCompression.JPEG;
				} else if (imageCompression == PDFParams.ImageCompression.JPEG2000) {
					if (sourceFormatName.equalsIgnoreCase("jpeg 2000")) {
						imageType = PDFParams.ImageCompression.JPEG2000;
					}
				}
			}
			final int sourceJpegComponents = sourceFormatName != null
					&& sourceFormatName.equalsIgnoreCase("jpeg")
					? jpegComponentCount(imageIn)
					: -1;
			final int sourceColorComponents = sourceJpegComponents >= 0 ? sourceJpegComponents
					: (ir == null ? -1 : imageColorComponents(ir));
			final int adobeTransform = sourceJpegComponents == 4 ? adobeApp14Transform(imageIn) : -1;
			if (colorMode == PDFParams.ColorMode.CMYK && sourceJpegComponents == 4
					&& this.params.jpegImage() == PDFParams.JPEGImage.RAW) {
				// CMYK is already in the document process space; preserve the JPEG bytes.
				imageType = PDFParams.ImageCompression.JPEG;
			}
			if ((imageType == PDFParams.ImageCompression.JPEG && adobeTransform == 2)
					|| (imageType == PDFParams.ImageCompression.JPEG2000 && sourceColorComponents == 4)) {
				// YCCK needs ImageIO's conversion to CMYK. Four-component JPX is decoded
				// as well because its color interpretation cannot be checked safely here.
				// Both are re-encoded below like any decoded image.
				imageType = PDFParams.ImageCompression.FLATE;
			}

			boolean iccErrorHuck = false;
			boolean iccGray = false;
			final int maxWidth = generated ? 0 : this.params.maxImageWidth();
			final int maxHeight = generated ? 0 : this.params.maxImageHeight();

			if (image == null) {
				try {
					width = ir.getWidth(0);
					height = ir.getHeight(0);
				} catch (final RuntimeException e) {
					// Workaround for Invalid ICC Profile Data error in JDK 1.4
					LOG.log(Level.WARNING, "Error(Probably JVM bug?)", e);
					imageIn.seek(2);
					for (;;) {
						iccErrorHuck = true;
						final int code = (imageIn.readShort() & 0xFFFF);
						if ((code >> 8) != 0xFF) {
							throw e;
						}
						if ((code >= 0xFFC0 && code <= 0xFFC3) || (code >= 0xFFC5 && code <= 0xFFC7)
								|| (code >= 0xFFC9 && code <= 0xFFCB) || (code >= 0xFFCD && code <= 0xFFCF)) {
							// Frame
							imageIn.skipBytes(3);
							height = (imageIn.readShort() & 0xFFFF);
							width = (imageIn.readShort() & 0xFFFF);
							final byte comps = imageIn.readByte();
							iccGray = comps == 1;
							break;
						}
						final int length = (imageIn.readShort() & 0xFFFF);
						if (length <= 2) {
							throw e;
						}
						imageIn.skipBytes(length - 2);
					}
					imageIn.seek(0);
					try {
						final Metadata metadata = ImageMetadataReader.readMetadata(new ImageInputStreamProxy(imageIn));
						final Directory directory = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
						if (directory != null && directory.containsTag(ExifIFD0Directory.TAG_ORIENTATION)) {
							orientation = directory.getInt(ExifIFD0Directory.TAG_ORIENTATION);
						}
					} catch (final ImageProcessingException | MetadataException ex) {
						// ignore
					}
				}
			} else {
				width = image.getWidth();
				height = image.getHeight();
			}
			final boolean resize = (maxWidth > 0 && width > maxWidth) || (maxHeight > 0 && height > maxHeight);
			final double orgWidth = width;
			final double orgHeight = height;
			if (resize || imageType == PDFParams.ImageCompression.FLATE) {
				// Re-load image if we only had the reader
				if (ir != null) {
					imageIn.seek(0);
					// loadImage takes ownership of reader and disposes it in its own finally.
					// Without setting it to null here, this method's finally disposes it again,
					// causing the TwelveMonkeys JPEG reader to throw
					// IllegalStateException (use after dispose). Even though image data
					// had already been written, the entire load was treated as a failure
					// and the image was omitted (all JPEGs disappeared in recompression paths such as PDF/X;
					// 2026-08-18, observed in a book's title-page photograph).
					final ImageReader owned = ir;
					ir = null;
					image = G2DUtils.loadImage(owned, imageIn, pixelLimit);
				}
				if (resize) {
					final var type = image.getType();
					final var resizedColorModel = image.getColorModel();
					if (maxWidth > 0 && width > maxWidth)
						width = maxWidth;
					if (maxHeight > 0 && height > maxHeight)
						height = maxHeight;

					if (resizedColorModel.getNumColorComponents() == 4) {
						// Interpolate CMYK per component without passing through RGB. getScaledInstance changes plate composition
						// through an RGB round trip (K-only gray becomes four colors; codex review 2026-09-05).
						image = scaleComponents(image, width, height);
					} else {
						final var scaled = image.getScaledInstance(width, height, java.awt.Image.SCALE_SMOOTH);
						try {
							image.flush();
							image = switch (type) {
								case BufferedImage.TYPE_BYTE_BINARY, BufferedImage.TYPE_BYTE_INDEXED ->
									new BufferedImage(width, height, type, (IndexColorModel) resizedColorModel);
								case BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_4BYTE_ABGR,
										BufferedImage.TYPE_4BYTE_ABGR_PRE, BufferedImage.TYPE_INT_ARGB,
										BufferedImage.TYPE_INT_ARGB_PRE, BufferedImage.TYPE_INT_BGR,
										BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_USHORT_555_RGB,
										BufferedImage.TYPE_USHORT_565_RGB, BufferedImage.TYPE_BYTE_GRAY,
										BufferedImage.TYPE_USHORT_GRAY ->
									new BufferedImage(width, height, type);
								default -> new BufferedImage(resizedColorModel,
										resizedColorModel.createCompatibleWritableRaster(width, height),
										resizedColorModel.isAlphaPremultiplied(), null);
							};
							final var g2d = image.createGraphics();
							g2d.drawImage(scaled, 0, 0, null);
							g2d.dispose();
						} finally {
							scaled.flush();
						}
					}
					imageType = PDFParams.ImageCompression.FLATE;
				}

				// Apply grayscale filter if requested. The result is a 1-component
				// image so the XObject becomes /DeviceGray; graying the samples of
				// an RGB image in place left /DeviceRGB behind (a PDF/X violation)
				// and re-quantized indexed images to their colored palette
				if (colorMode == PDFParams.ColorMode.GRAY && image.getColorModel().getNumColorComponents() != 1) {
					final var converted = toGrayImage(image);
					image.flush();
					image = converted;
				}

				final var colorComponents = image.getColorModel().getNumColorComponents();
				if (colorMode == PDFParams.ColorMode.CMYK && colorComponents == 3) {
					final var converted = this.pdfWriter.colorConverter().toCMYKImage(image);
					image.flush();
					image = converted;
					imageType = PDFParams.ImageCompression.FLATE;
				} else if (colorMode == PDFParams.ColorMode.CMYK && colorComponents == 4) {
					imageType = PDFParams.ImageCompression.FLATE;
				}
			}
			final boolean pdfXPreservesRGB = pdfVersion.isPdfX()
					&& colorMode == PDFParams.ColorMode.PRESERVE;
			final int outputColorComponents = image == null ? sourceColorComponents
					: image.getColorModel().getNumColorComponents();
			ObjectRef imageRGBProfileRef = null;
			if (outputColorComponents == 3 && (pdfXPreservesRGB
					|| (generated && pdfVersion.v >= PDFParams.Version.V_1_3.v))) {
				// The recompression path writes values converted to sRGB by ColorModel's getRed/Green/Blue(),
				// so always tag them with the shared sRGB profile. Embedding the input image's own ICC profile
				// would mismatch pixels and tags, causing double conversion on display
				// (codex review 2026-09-05). Do not copy APP2 from pass-through JPEGs either (a D3 non-goal).
				imageRGBProfileRef = this.pdfWriter.useGeneratedImageRGBProfile();
			}
			pdfImage = new PDFImage(name, orgWidth, orgHeight);
			try {
				final var imageRef = this.xref.nextObjectRef();
				this.nameToResourceRef.put(name, imageRef);

				this.objectsFlow.startObject(imageRef);
				this.objectsFlow.startHash();

				this.objectsFlow.writeName("Type");
				this.objectsFlow.writeName("XObject");
				this.objectsFlow.breakBefore();

				this.objectsFlow.writeName("Subtype");
				this.objectsFlow.writeName("Image");
				this.objectsFlow.breakBefore();

				this.objectsFlow.writeName("Name");
				this.objectsFlow.writeName(name);
				this.objectsFlow.breakBefore();

				this.objectsFlow.writeName("Width");
				this.objectsFlow.writeInt(width);
				this.objectsFlow.breakBefore();

				this.objectsFlow.writeName("Height");
				this.objectsFlow.writeInt(height);
				this.objectsFlow.breakBefore();

				if (imageType != PDFParams.ImageCompression.FLATE) {
					// Output raw image data
					try {
						this.objectsFlow.writeName("BitsPerComponent");
						this.objectsFlow.writeInt(8);
						this.objectsFlow.breakBefore();

						final short deviceColor;
						if (sourceColorComponents == 1 || (iccErrorHuck && iccGray)) {
							deviceColor = DEVICE_GRAY;
						} else if (sourceColorComponents == 4) {
							deviceColor = DEVICE_CMYK;
						} else if (sourceColorComponents == 3) {
							deviceColor = DEVICE_RGB;
						} else {
							final Iterator<?> itr = ir.getImageTypes(0);
							final ImageTypeSpecifier its = (ImageTypeSpecifier) itr.next();
							final ColorModel cm = its.getColorModel();
							switch (cm.getNumColorComponents()) {
								case 1:
									deviceColor = DEVICE_GRAY;
									break;
								case 4:
									deviceColor = DEVICE_CMYK;
									break;
								default:
									deviceColor = DEVICE_RGB;
									break;
							}
						}

						this.objectsFlow.writeName("ColorSpace");
						switch (deviceColor) {
							case DEVICE_GRAY:
								this.objectsFlow.writeName("DeviceGray");
								break;
							case DEVICE_CMYK:
								this.objectsFlow.writeName("DeviceCMYK");
								break;
							default:
								if (imageRGBProfileRef != null) {
									this.objectsFlow.startArray();
									this.objectsFlow.writeName("ICCBased");
									this.objectsFlow.writeObjectRef(imageRGBProfileRef);
									this.objectsFlow.endArray();
								} else {
									this.objectsFlow.writeName("DeviceRGB");
								}
								break;
						}
						this.objectsFlow.breakBefore();

						if (deviceColor == DEVICE_CMYK && imageType == PDFParams.ImageCompression.JPEG
								&& adobeTransform == 0) {
							this.objectsFlow.writeName("Decode");
							this.objectsFlow.startArray();
							this.objectsFlow.writeInt(1);
							this.objectsFlow.writeInt(0);
							this.objectsFlow.writeInt(1);
							this.objectsFlow.writeInt(0);
							this.objectsFlow.writeInt(1);
							this.objectsFlow.writeInt(0);
							this.objectsFlow.writeInt(1);
							this.objectsFlow.writeInt(0);
							this.objectsFlow.endArray();
							this.objectsFlow.breakBefore();
						}

						this.objectsFlow.writeName("Filter");
						this.objectsFlow.startArray();
						switch (streamCompression) {
							case ASCII:
								this.objectsFlow.writeName("ASCII85Decode");
								break;
							case NONE:
								this.objectsFlow.writeName("ASCIIHexDecode");
								break;
							default:
								// ignore
						}
						switch (imageType) {
							case JPEG:
								this.objectsFlow.writeName("DCTDecode");
								break;
							case JPEG2000:
								this.objectsFlow.writeName("JPXDecode");
								break;
							default:
								throw new IllegalStateException();
						}
						this.objectsFlow.endArray();
						this.objectsFlow.breakBefore();

						OutputStream out = this.objectsFlow.startStreamFromHash(PDFFragmentOutput.Mode.RAW);
						try {
							switch (streamCompression) {
								case ASCII:
									out = new ASCII85OutputStream(out);
									break;
								case NONE:
									out = new ASCIIHexOutputStream(out);
									break;
								default:
									// ignore
							}
							imageIn.seek(0);
							final byte[] buff = this.objectsFlow.getBuffer();
							for (int len = imageIn.read(buff); len != -1; len = imageIn.read(buff)) {
								out.write(buff, 0, len);
							}
						} finally {
							out.close();
						}
					} finally {
						this.objectsFlow.endObject();
					}
				} else {
					// Recompress
					ObjectRef imageMaskRef;
					ColorModel cm;
					try {
						cm = image.getColorModel();

						if (!generated && (width + height) > this.params.imageCompressionLossless()) {
							imageType = imageCompression;
						}
						if (imageType != PDFParams.ImageCompression.FLATE && cm.hasAlpha()
								&& cm.getNumColorComponents() == 4) {
							// The alpha-stripped copy handed to the encoder is gray or RGB;
							// a /DeviceCMYK dictionary would not match a 3-channel JPEG
							imageType = PDFParams.ImageCompression.FLATE;
						}
						if (imageType == PDFParams.ImageCompression.JPEG2000 && cm.getNumColorComponents() == 4) {
							// Four-component JPX is not written (its reading is not checked either, see above);
							// a lossy CMYK request falls back to JPEG as below PDF 1.5
							imageType = PDFParams.ImageCompression.JPEG;
						}
						ImageWriter iw;
						ImageWriteParam iwParams;
						switch (imageType) {
							case FLATE:
								iw = null;
								iwParams = null;
								break;
							case JPEG: {
								final Iterator<?> i = ImageIO.getImageWritersByFormatName("jpeg");
								if (i == null || !i.hasNext()) {
									throw new IOException("JPEG output is not supported in this environment.");
								}
								iw = (ImageWriter) i.next();
								iwParams = iw.getDefaultWriteParam();
								iwParams.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
								iwParams.setCompressionQuality(.8f);
							}
								break;
							case JPEG2000:
								iw = null;
								iwParams = null;
								break;
							default:
								throw new IllegalStateException();
						}

						if (cm.hasAlpha()) {
							// Transparent GIF/PNG
							imageMaskRef = this.xref.nextObjectRef();
							if (softMaskSupport) {
								this.objectsFlow.writeName("SMask");
							} else {
								this.objectsFlow.writeName("Mask");
							}
							this.objectsFlow.writeObjectRef(imageMaskRef);
							this.objectsFlow.breakBefore();
						} else {
							// No mask
							imageMaskRef = null;
						}

						this.objectsFlow.writeName("BitsPerComponent");
						this.objectsFlow.writeInt(8);
						this.objectsFlow.breakBefore();

						final boolean deviceGray = cm.getNumColorComponents() == 1;
						final boolean deviceCMYK = cm.getNumColorComponents() == 4;
						this.objectsFlow.writeName("ColorSpace");
						if (deviceGray) {
							this.objectsFlow.writeName("DeviceGray");
						} else if (deviceCMYK) {
							this.objectsFlow.writeName("DeviceCMYK");
						} else if (imageRGBProfileRef != null) {
							this.objectsFlow.startArray();
							this.objectsFlow.writeName("ICCBased");
							this.objectsFlow.writeObjectRef(imageRGBProfileRef);
							this.objectsFlow.endArray();
						} else {
							this.objectsFlow.writeName("DeviceRGB");
						}
						this.objectsFlow.breakBefore();

						if (deviceCMYK && imageType == PDFParams.ImageCompression.JPEG) {
							// writeAdobeCmykJpeg stores inverted samples, as a pass-through Adobe CMYK JPEG
							this.objectsFlow.writeName("Decode");
							this.objectsFlow.startArray();
							for (var c = 0; c < 4; ++c) {
								this.objectsFlow.writeInt(1);
								this.objectsFlow.writeInt(0);
							}
							this.objectsFlow.endArray();
							this.objectsFlow.breakBefore();
						}

						this.objectsFlow.writeName("Filter");
						this.objectsFlow.startArray();
						switch (streamCompression) {
							case ASCII:
								this.objectsFlow.writeName("ASCII85Decode");
								if (imageType == PDFParams.ImageCompression.FLATE) {
									this.objectsFlow.writeName("FlateDecode");
								}
								break;
							case NONE:
								this.objectsFlow.writeName("ASCIIHexDecode");
								break;
							default:
								if (imageType == PDFParams.ImageCompression.FLATE) {
									this.objectsFlow.writeName("FlateDecode");
								}
								break;
						}
						switch (imageType) {
							case FLATE:
								break;
							case JPEG:
								this.objectsFlow.writeName("DCTDecode");
								break;
							case JPEG2000:
								this.objectsFlow.writeName("JPXDecode");
								break;
							default:
								throw new IllegalStateException();
						}
						this.objectsFlow.endArray();
						this.objectsFlow.breakBefore();

						OutputStream out = this.objectsFlow.startStreamFromHash(PDFFragmentOutput.Mode.RAW);
						switch (streamCompression) {
							case ASCII:
								out = new ASCII85OutputStream(out);
								if (imageType == PDFParams.ImageCompression.FLATE) {
									out = new DeflaterOutputStream(out);
								}
								break;
							case NONE:
								out = new ASCIIHexOutputStream(out);
								break;
							default:
								if (imageType == PDFParams.ImageCompression.FLATE) {
									out = new DeflaterOutputStream(out);
								}
								break;
						}
						switch (imageType) {
							case JPEG, JPEG2000 -> {
								if (deviceCMYK) {
									// Only JPEG reaches here for CMYK (no alpha, JPX fell back above)
									try {
										writeAdobeCmykJpeg(image, iw, iwParams, out);
									} finally {
										iw.dispose();
									}
									break;
								}
								var ximage = image;
								if (cm.hasAlpha()) {
									ximage = new BufferedImage(width, height,
											cm.getNumColorComponents() == 1 ? BufferedImage.TYPE_BYTE_GRAY
													: BufferedImage.TYPE_INT_RGB);
									final var g = ximage.createGraphics();
									g.drawImage(image, 0, 0, null);
									g.dispose();
								} else if (image.getType() == BufferedImage.TYPE_USHORT_GRAY) {
									ximage = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
									final var g = ximage.createGraphics();
									g.drawImage(image, 0, 0, null);
									g.dispose();
								}
								try {
									if (imageType == PDFParams.ImageCompression.JPEG2000 && isJDeliAvailable()) {
										writeJpeg2000WithJDeli(ximage, out);
									} else {
										if (iw == null) {
											final Iterator<?> i = ImageIO.getImageWritersByFormatName(
													imageType == PDFParams.ImageCompression.JPEG2000 ? "jpeg 2000" : "jpeg");
											if (i == null || !i.hasNext()) {
												throw new IOException(imageType == PDFParams.ImageCompression.JPEG2000
														? "No JPEG2000 encoder is available. Add JDeli or another ImageIO JPEG2000 writer to the classpath."
														: "No JPEG encoder is available.");
											}
											iw = (ImageWriter) i.next();
										}
										final var iout = new FileCacheImageOutputStream(out, null);
										try {
											iw.setOutput(iout);
											iw.write(null, new IIOImage(ximage, null, null), iwParams);
										} finally {
											iout.close();
											iw.dispose();
										}
									}
								} finally {
									if (ximage != image) {
										ximage.flush();
									}
								}
							}
							case FLATE -> {
								final var raster = image.getRaster();
								final var fastOut = new FastBufferedOutputStream(out, this.objectsFlow.getBuffer());
								final var pixel = raster.getDataElements(0, 0, null);
								if (deviceGray) {
									// getGreen() would map CS_GRAY through the linear->sRGB
									// LUT (128 -> 188, measured JDK 21); write the raw sample
									final var components = new float[cm.getNumComponents()];
									for (var y = 0; y < height; ++y) {
										for (var x = 0; x < width; ++x) {
											raster.getDataElements(x, y, pixel);
											cm.getNormalizedComponents(pixel, components, 0);
											fastOut.write(Math.round(components[0] * 255));
										}
									}
								} else if (deviceCMYK) {
									final var components = new float[cm.getNumComponents()];
									for (var y = 0; y < height; ++y) {
										for (var x = 0; x < width; ++x) {
											raster.getDataElements(x, y, pixel);
											cm.getNormalizedComponents(pixel, components, 0);
											fastOut.write(Math.round(components[0] * 255));
											fastOut.write(Math.round(components[1] * 255));
											fastOut.write(Math.round(components[2] * 255));
											fastOut.write(Math.round(components[3] * 255));
										}
									}
								} else if (intPixels(cm, raster) instanceof DirectColorModel dcm) {
									// One int per pixel (blurred shadows and filter layers): read a row at a time and
									// convert with the int overloads the Object ones delegate to, once per run of one
									// pixel value. The bytes are the same (2026-10-09).
									int[] row = null;
									int last = 0, red = dcm.getRed(0), green = dcm.getGreen(0), blue = dcm.getBlue(0);
									for (var y = 0; y < height; ++y) {
										row = (int[]) raster.getDataElements(0, y, width, 1, row);
										for (var x = 0; x < width; ++x) {
											final int p = row[x];
											if (p != last) {
												last = p;
												red = dcm.getRed(p);
												green = dcm.getGreen(p);
												blue = dcm.getBlue(p);
											}
											fastOut.write(red);
											fastOut.write(green);
											fastOut.write(blue);
										}
									}
								} else {
									for (var y = 0; y < height; ++y) {
										for (var x = 0; x < width; ++x) {
											raster.getDataElements(x, y, pixel);
											fastOut.write(cm.getRed(pixel));
											fastOut.write(cm.getGreen(pixel));
											fastOut.write(cm.getBlue(pixel));
										}
									}
								}
								fastOut.flush();
							}
							default -> throw new IllegalStateException();
						}
						out.close();
					} finally {
						this.objectsFlow.endObject();
					}

					if (imageMaskRef != null) {
						// Mask
						this.objectsFlow.startObject(imageMaskRef);
						try {
							this.objectsFlow.startHash();

							this.objectsFlow.writeName("Type");
							this.objectsFlow.writeName("XObject");
							this.objectsFlow.breakBefore();

							this.objectsFlow.writeName("Subtype");
							this.objectsFlow.writeName("Image");
							this.objectsFlow.breakBefore();

							if (!softMaskSupport) {
								this.objectsFlow.writeName("ImageMask");
								this.objectsFlow.writeBoolean(true);
								this.objectsFlow.breakBefore();
							}

							this.objectsFlow.writeName("Width");
							this.objectsFlow.writeInt(width);
							this.objectsFlow.breakBefore();

							this.objectsFlow.writeName("Height");
							this.objectsFlow.writeInt(height);
							this.objectsFlow.breakBefore();

							if (softMaskSupport) {
								this.objectsFlow.writeName("ColorSpace");
								this.objectsFlow.writeName("DeviceGray");
								this.objectsFlow.breakBefore();
							}

							this.objectsFlow.writeName("BitsPerComponent");
							this.objectsFlow.writeInt(softMaskSupport ? 8 : 1);
							this.objectsFlow.breakBefore();

							this.objectsFlow.writeName("Filter");
							this.objectsFlow.startArray();
							switch (streamCompression) {
								case ASCII:
									this.objectsFlow.writeName("ASCII85Decode");
									this.objectsFlow.writeName("FlateDecode");
									break;
								case NONE:
									this.objectsFlow.writeName("ASCIIHexDecode");
									break;
								default:
									this.objectsFlow.writeName("FlateDecode");
									break;
							}
							this.objectsFlow.endArray();
							this.objectsFlow.breakBefore();

							OutputStream out = this.objectsFlow.startStreamFromHash(PDFFragmentOutput.Mode.RAW);
							switch (streamCompression) {
								case ASCII:
									out = new DeflaterOutputStream(new ASCII85OutputStream(out));
									break;
								case NONE:
									out = new ASCIIHexOutputStream(out);
									break;
								default:
									out = new DeflaterOutputStream(out);
									break;
							}
							out = new FastBufferedOutputStream(out, this.objectsFlow.getBuffer());

							final Raster raster = image.getRaster();
							Object pixel = raster.getDataElements(0, 0, null);
							if (softMaskSupport && intPixels(cm, raster) instanceof DirectColorModel dcm) {
								// One int per pixel: a row at a time, as for the color samples (2026-10-09)
								int[] row = null;
								for (int y = 0; y < height; ++y) {
									row = (int[]) raster.getDataElements(0, y, width, 1, row);
									for (int x = 0; x < width; ++x) {
										out.write(dcm.getAlpha(row[x]) & 0xFF);
									}
								}
							} else if (softMaskSupport) {
								for (int y = 0; y < height; ++y) {
									for (int x = 0; x < width; ++x) {
										pixel = raster.getDataElements(x, y, pixel);
										out.write(cm.getAlpha(pixel) & 0xFF);
									}
								}
							} else {
								int b = 0;
								for (int y = 0; y < height; ++y) {
									for (int x = 0; x < width; ++x) {
										pixel = raster.getDataElements(x, y, pixel);
										int off = 7 - (x % 8);
										if ((cm.getAlpha(pixel) & 0xFF) <= 0x7F) {
											b |= 1 << off;
										}
										if (off == 0) {
											out.write(b);
											b = 0;
										}
									}
									if (width % 8 != 0) {
										out.write(b);
										b = 0;
									}
								}
							}
							out.close();
						} finally {
							this.objectsFlow.endObject();
						}
					}
				}
			} finally {
				if (image != null) {
					image.flush();
				}
			}
		} catch (final IOException e) {
			LOG.log(Level.WARNING, "I/O error during image generation", e);
			throw e;
		} catch (final RuntimeException e) {
			LOG.log(Level.SEVERE, "Unexpected error during image generation", e);
			throw e;
		} finally {
			if (ir != null) {
				try {
					ir.dispose();
				} catch (final RuntimeException e) {
					// Do not let dispose failures break already completed image output.
					LOG.log(Level.FINE, "ImageReader.dispose failed", e);
				}
			}
		}
		++this.imageNumber;
		final var at = switch (orientation) {
			case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
			case 3 -> AffineTransform.getRotateInstance(Math.PI, width / 2.0, height / 2.0);
			case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
			case 5 -> {
				final var res = AffineTransform.getRotateInstance(Math.PI / 2.0);
				res.scale(-1, 1);
				res.translate(0, -height);
				yield res;
			}
			case 6 -> {
				final var res = AffineTransform.getRotateInstance(Math.PI / 2.0);
				res.translate(0, -height);
				yield res;
			}
			case 7 -> {
				final var res = AffineTransform.getRotateInstance(-Math.PI / 2.0);
				res.scale(-1, 1);
				res.translate(-width, 0);
				yield res;
			}
			case 8 -> {
				final var res = AffineTransform.getRotateInstance(-Math.PI / 2.0);
				res.translate(-width, 0);
				yield res;
			}
			default -> null;
		};

		return (at == null) ? pdfImage : new TransformedImage(pdfImage, at);
	}
}
