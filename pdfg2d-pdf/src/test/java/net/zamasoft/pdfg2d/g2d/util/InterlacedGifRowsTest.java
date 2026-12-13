package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.junit.jupiter.params.ParameterizedTest;
import org.w3c.dom.Node;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The rows of an interlaced GIF of 2 to 4 rows (2026-12-12, www.jsnfs.or.jp: the 857 x 4 background of its text column
 * drew a red line every 3pt, the colour of palette index 0, across the text). The JDK reader puts them out of order and
 * leaves the last at index 0; {@link G2DUtils#loadImage} reads them in stored order and places them itself.
 */
public class InterlacedGifRowsTest {
	private static final int WHITE = 0xffffffff, GREEN = 0xff00ff00, BLUE = 0xff0000ff;

	/** Index 0 red, which no row uses, then white, green and blue. */
	private static final IndexColorModel PALETTE = new IndexColorModel(2, 4, new byte[] { -1, -1, 0, 0 },
			new byte[] { 0, -1, -1, 0 }, new byte[] { 0, -1, 0, -1 });

	private static final int[] ROWS = { WHITE, GREEN, BLUE, WHITE, GREEN, BLUE, WHITE, GREEN, BLUE };

	private static byte[] gif(final int height, final boolean interlaced) throws Exception {
		final BufferedImage image = new BufferedImage(16, height, BufferedImage.TYPE_BYTE_INDEXED, PALETTE);
		for (int y = 0; y < height; ++y) {
			for (int x = 0; x < 16; ++x) {
				image.setRGB(x, y, ROWS[y]);
			}
		}
		final ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
		final ImageWriteParam param = writer.getDefaultWriteParam();
		param.setProgressiveMode(interlaced ? ImageWriteParam.MODE_DEFAULT : ImageWriteParam.MODE_DISABLED);
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
			writer.setOutput(ios);
			writer.write(null, new IIOImage(image, null, null), param);
		} finally {
			writer.dispose();
		}
		return out.toByteArray();
	}

	private static BufferedImage load(final byte[] gif) throws Exception {
		try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(gif)) {
			@Override
			public void flushBefore(final long pos) {
				// Retain data so the input can be rewound, as in production
			}
		}) {
			final ImageReader reader = ImageIO.getImageReaders(in).next();
			return G2DUtils.loadImage(reader, in, 25_000_000L);
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 2, 3, 4, 5, 9 })
	public void rowsInPlace(final int height) throws Exception {
		final byte[] gif = gif(height, true);
		// The test means something only if the writer interlaced it
		assertEquals("TRUE", interlaceFlag(gif));
		final BufferedImage image = load(gif);
		assertEquals(height, image.getHeight());
		for (int y = 0; y < height; ++y) {
			assertEquals(Integer.toHexString(ROWS[y]), Integer.toHexString(image.getRGB(3, y)), "row " + y);
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 2, 4 })
	public void notInterlaced(final int height) throws Exception {
		final BufferedImage image = load(gif(height, false));
		for (int y = 0; y < height; ++y) {
			assertEquals(Integer.toHexString(ROWS[y]), Integer.toHexString(image.getRGB(3, y)), "row " + y);
		}
	}

	private static String interlaceFlag(final byte[] gif) throws Exception {
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(gif))) {
			final ImageReader reader = ImageIO.getImageReaders(in).next();
			reader.setInput(in);
			final Node root = reader.getImageMetadata(0).getAsTree("javax_imageio_gif_image_1.0");
			for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
				if (node.getNodeName().equals("ImageDescriptor")) {
					return node.getAttributes().getNamedItem("interlaceFlag").getNodeValue();
				}
			}
			return null;
		}
	}
}
