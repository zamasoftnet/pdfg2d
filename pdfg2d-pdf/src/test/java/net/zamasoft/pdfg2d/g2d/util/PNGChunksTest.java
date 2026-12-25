package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * PNG files with an ancillary chunk the ImageIO reader refuses the whole picture for (2026-12-25, COPPER 4,
 * touchtunes.com: an animated PNG with a tRNS chunk in an RGBA image). A browser ignores the chunk.
 */
class PNGChunksTest {
	private static final int W = 5, H = 3;

	private static BufferedImage picture(final int type) {
		final BufferedImage image = new BufferedImage(W, H, type);
		for (int y = 0; y < H; ++y) {
			for (int x = 0; x < W; ++x) {
				image.setRGB(x, y, 0xFF000000 | x * 50 << 16 | y * 100 << 8 | 0x30);
			}
		}
		return image;
	}

	/** The picture with a chunk of the given type and data between IHDR and the rest, then the bytes before it. */
	private static byte[] png(final BufferedImage image, final String type, final byte[] data) throws IOException {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		final byte[] plain = out.toByteArray();
		if (type == null) {
			return plain;
		}
		final byte[] name = type.getBytes(StandardCharsets.ISO_8859_1);
		final CRC32 crc = new CRC32();
		crc.update(name);
		crc.update(data);
		final byte[] chunk = ByteBuffer.allocate(12 + data.length).putInt(data.length).put(name).put(data)
				.putInt((int) crc.getValue()).array();
		// The signature (8), and IHDR: length (4), type (4), data (13), checksum (4)
		return ByteBuffer.allocate(plain.length + chunk.length).put(plain, 0, 33).put(chunk)
				.put(plain, 33, plain.length - 33).array();
	}

	private static ImageInputStream stream(final byte[] bytes) {
		return new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
	}

	@ParameterizedTest
	@CsvSource({ "tRNS, 6, true", "tRNS, 0, true", "tRNS, 6, false", "pHYs, 3, false", "tIME, 2, false",
			"cHRM, 5, false", "gAMA, 1, false", "zTXt, 1, false", "iTXt, 4, false", "sRGB, 0, false" })
	void ignoresAChunkTheReaderGivesUpAt(final String type, final int length, final boolean alpha) throws Exception {
		final BufferedImage image = picture(alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
		final byte[] bytes = png(image, type, new byte[length]);
		final ImageInputStream in = PNGChunks.readable(stream(bytes));
		assertEquals(0, in.getStreamPosition());
		final BufferedImage read = ImageIO.read(in);
		for (int y = 0; y < H; ++y) {
			for (int x = 0; x < W; ++x) {
				assertEquals(Integer.toHexString(image.getRGB(x, y)), Integer.toHexString(read.getRGB(x, y)),
						type + " " + x + "," + y);
			}
		}
	}

	/** The reader still refuses the file; once it does not, PNGChunks can go. */
	@Test
	void theReaderRefusesSuchAChunk() throws Exception {
		final byte[] bytes = png(picture(BufferedImage.TYPE_INT_ARGB), "tRNS", new byte[6]);
		assertThrows(IIOException.class, () -> ImageIO.read(stream(bytes)));
	}

	/** A file the reader reads is read as it is: a palette or a transparent color is not lost to a copy. */
	@Test
	void keepsTheStreamOfAReadableFile() throws Exception {
		for (final ImageInputStream in : new ImageInputStream[] {
				stream(png(picture(BufferedImage.TYPE_INT_RGB), null, null)),
				stream(png(picture(BufferedImage.TYPE_INT_RGB), "tRNS", new byte[] { 0, 0, 0, 0, 0, 0x30 })),
				stream("GIF89a, not a PNG file".getBytes(StandardCharsets.ISO_8859_1)), stream(new byte[3]),
				stream(new byte[0]) }) {
			assertSame(in, PNGChunks.readable(in));
			assertEquals(0, in.getStreamPosition());
		}
	}

	/** The copy keeps the chunks the colors need: here the transparent color, beside a date cut short. */
	@Test
	void keepsTheTransparentColorInTheCopy() throws Exception {
		final byte[] dated = png(picture(BufferedImage.TYPE_INT_RGB), "tIME", new byte[2]);
		final byte[] name = "tRNS".getBytes(StandardCharsets.ISO_8859_1);
		final byte[] color = { 0, 0, 0, 0, 0, 0x30 };
		final CRC32 crc = new CRC32();
		crc.update(name);
		crc.update(color);
		final byte[] chunk = ByteBuffer.allocate(18).putInt(6).put(name).put(color).putInt((int) crc.getValue()).array();
		final byte[] bytes = ByteBuffer.allocate(dated.length + 18).put(dated, 0, 33).put(chunk)
				.put(dated, 33, dated.length - 33).array();
		final BufferedImage read = ImageIO.read(PNGChunks.readable(stream(bytes)));
		assertEquals(0, read.getRGB(0, 0) >>> 24);
		assertEquals(255, read.getRGB(1, 0) >>> 24);
	}

	/** The stream is read from where it stands, and a file cut off in its image data is left to the reader. */
	@Test
	void readsFromThePositionOfTheStream() throws Exception {
		final byte[] png = png(picture(BufferedImage.TYPE_INT_ARGB), "tRNS", new byte[6]);
		final byte[] bytes = ByteBuffer.allocate(7 + png.length).position(7).put(png).array();
		final ImageInputStream in = stream(bytes);
		in.seek(7);
		assertEquals(W, ImageIO.read(PNGChunks.readable(in)).getWidth());
		assertEquals(7, in.getStreamPosition());
	}
}
