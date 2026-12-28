package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.stream.StreamSource;

class ImageSampleTest {

	private static BufferedImage gray() {
		var cm = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false,
				Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE);
		var image = new BufferedImage(cm, cm.createCompatibleWritableRaster(1, 1), false, null);
		image.getRaster().setPixel(0, 0, new int[] { 64, 128 });
		return image;
	}

	/** The display conversion brightened gray samples through the sRGB transfer curve (2026-12-28). */
	@Test
	void grayAlpha() throws Exception {
		assertEquals(0x80404040, G2DUtils.displayable(gray()).getRGB(0, 0), "Changed gray or coverage");
	}

	/** The color model divides a sample by its coverage; divided once more, a letter became too light (2026-12-28). */
	@Test
	void premultipliedGray() throws Exception {
		var cm = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), true, true,
				Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE);
		var image = new BufferedImage(cm, cm.createCompatibleWritableRaster(1, 1), true, null);
		image.getRaster().setPixel(0, 0, new int[] { 32, 128 });
		assertEquals(0x80404040, G2DUtils.displayable(image).getRGB(0, 0), "Changed gray or coverage");
	}

	private static byte[] encode(BufferedImage image, String format) throws IOException {
		var bytes = new ByteArrayOutputStream();
		try (var stream = new MemoryCacheImageOutputStream(bytes)) {
			ImageIO.write(image, format, stream);
		}
		return bytes.toByteArray();
	}

	private static byte[] linearGamma(BufferedImage image) throws IOException {
		byte[] png = encode(image, "png");
		var bytes = new ByteArrayOutputStream();
		var out = new DataOutputStream(bytes);
		out.write(png, 0, 33); // Signature and IHDR.
		out.writeInt(4);
		out.writeBytes("gAMA");
		out.writeInt(100000);
		var crc = new CRC32();
		crc.update(bytes.toByteArray(), 37, 8);
		out.writeInt((int) crc.getValue());
		out.write(png, 33, png.length - 33);
		return bytes.toByteArray();
	}

	/** A linear gray PNG underwent two gamma corrections (2026-12-28). */
	@Test
	void gamma() throws Exception {
		var opaque = new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY);
		opaque.getRaster().setSample(0, 0, 0, 64);
		for (var image : new BufferedImage[] { opaque, gray() }) {
			try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(linearGamma(image)))) {
				var reader = ImageIO.getImageReadersByFormatName("png").next();
				int pixel = G2DUtils.loadImage(reader, input).getRGB(0, 0);
				assertEquals(136, pixel & 255, 1, "Expected one gamma correction of sample 64");
				assertEquals(image == opaque ? 255 : 128, pixel >>> 24, "Gamma changed alpha");
			}
		}
	}

	private static StreamSource source(String name, byte[] data, String format) {
		return new StreamSource(URI.create("memory:/" + name), new ByteArrayInputStream(data), format, data.length);
	}

	/** Identical images at different addresses took two PDF resources (2026-12-28). */
	@Test
	void sharedBytes() throws Exception {
		var image = new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY);
		try (var out = new StreamFragmentedOutput(new ByteArrayOutputStream()); var writer = new PDFWriterImpl(out)) {
			byte[] data = encode(image, "png");
			var a = writer.loadImage(source("a", data, "image/png"));
			var b = writer.loadImage(source("b", data.clone(), "image/png"));
			assertSame(a, b, "Duplicate PNG despite matching contents");
			image.getRaster().setSample(0, 0, 0, 255);
			assertNotSame(a, writer.loadImage(source("c", encode(image, "png"), "image/png")), "Merged different pixels");
		}
	}

	/** An empty alpha plane could be rewritten as if it contained samples (2026-12-28). */
	@Test
	void truncatedAlpha() throws Exception {
		byte[] file = "RIFF\016\0\0\0WEBPALPH\1\0\0\0\0\0".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
		try (var in = WebPInputStream.of(new MemoryCacheImageInputStream(new ByteArrayInputStream(file)))) {
			assertEquals(0, in.getStreamPosition(), "Probe consumed the start of the file");
			in.seek(file.length);
			assertEquals(-1, in.read(), "Truncated ALPH acquired synthetic payload");
		}
	}

	/** The PDF encoder brightened gray samples or lost the separate coverage plane (2026-12-28). */
	@Test
	void pdfGray() throws Exception {
		var bytes = new ByteArrayOutputStream();
		var opaque = new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY);
		opaque.getRaster().setSample(0, 0, 0, 64);
		try (var out = new StreamFragmentedOutput(bytes); var writer = new PDFWriterImpl(out)) {
			writer.addImage(opaque);
			writer.addImage(gray());
		}
		var raw = bytes.toString(java.nio.charset.StandardCharsets.ISO_8859_1);
		var images = java.util.regex.Pattern.compile("<<([^>]*?/Subtype\\s*/Image[^>]*?)>>\\s*stream\r?\n").matcher(raw);
		var samples = new java.util.ArrayList<Integer>();
		while (images.find()) {
			assertTrue(images.group(1).contains("/DeviceGray"), "A gray sample became RGB");
			try (var data = new java.util.zip.InflaterInputStream(
					new ByteArrayInputStream(bytes.toByteArray(), images.end(), bytes.size() - images.end()))) {
				samples.add(data.read());
			}
		}
		assertEquals(java.util.List.of(64, 64, 128), samples, "Expected raw gray, raw gray, then alpha");
	}
}
