package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.junit.jupiter.api.Test;

/** WebP files the TwelveMonkeys reader misreads; the expected colors are those of libwebp 1.6 (2026-12-27). */
class WebPFileTest {
	/** 32 x 8, over 16 colors in blocks of 4 x 1; the first 3 rows are transparent, which the table leaves out. */
	private static final String TABLE = "UklGRpgAAABXRUJQVlA4TIwAAAAvH8ABEI+AkI0k1Z/oUO7/B+VBFDKSJBXMPocyeAe4MAoaSXGWIuXEIAdxiOGL"
			+ "mPmPVaegRlIkKGDRnPyTAkFPAj4fNIPjSJIc5bRC47+3fDGgMqL/E/D9+w9cFczY8axe1QM71uqDO26YcOCNB5bqWy3VjrWCDTccGKtn"
			+ "9cGGq7rhgQ0/Q3Vgx1m9Kg==";
	/** 8 x 8, gray, with an alpha plane of random values that is not compressed. */
	private static final String ALPHA = "UklGRoAAAABXRUJQVlA4WAoAAAAQAAAABwAABwAAQUxQSEEAAAAAapj5g7jIABX9k8pr+amKlXem4JSsXaeO+BpR2pZC"
			+ "Ar88gbNaRWhuYZ1qmPs+B/irIXtPsCUUXjGVf870HHc2AABWUDggGAAAADABAJ0BKggACAABQCYlpAADcAD+90IAAA==";
	/** 5 x 90, all black, in 9 bytes. */
	private static final String FLAT = "UklGRhYAAABXRUJQVlA4TAkAAAAvBEAWAIiI/gcA";
	/** 30 x 10, two frames; the first is a red square of 6 x 6 at (20, 2). */
	private static final String ANIMATED = "UklGRoQAAABXRUJQVlA4WAoAAAACAAAAHQAACQAAQU5JTQYAAAAAAAAAAABBTk1GKAAAAAoAAAEAAAUAAAUAAGQAAANW"
			+ "UDhMDwAAAC8FQAEABxBFjv4HIqL/AQBBTk1GKAAAAAIAAAEAAAUAAAUAAGQAAABWUDhMDwAAAC8FQAEABxBFjv4HIqL/AQA=";

	private static ImageInputStream open(final String file) {
		return new MemoryCacheImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(file)));
	}

	private static BufferedImage read(final String file) throws IOException {
		try (ImageInputStream in = WebPInputStream.of(open(file))) {
			return G2DUtils.loadImage(ImageIO.getImageReaders(in).next(), in);
		}
	}

	@Test
	void testIndexBeyondTheTableIsTransparent() throws IOException {
		final BufferedImage image = read(TABLE);
		assertEquals(0, image.getRGB(0, 0));
		assertEquals(0, image.getRGB(31, 2));
		assertEquals(0xFF00B4D8, image.getRGB(0, 3));
		assertEquals(0xFF486C00, image.getRGB(12, 3));
		assertEquals(0xFF00B4D8, image.getRGB(31, 3));
	}

	@Test
	void testUncompressedAlpha() throws IOException {
		final BufferedImage image = read(ALPHA);
		assertEquals(106, image.getRGB(0, 0) >>> 24);
		assertEquals(152, image.getRGB(1, 0) >>> 24);
		assertEquals(249, image.getRGB(2, 0) >>> 24);
		assertEquals(0, image.getRGB(7, 7) >>> 24);
	}

	@Test
	void testDataShorterThanTheReadAhead() throws IOException {
		final BufferedImage image = read(FLAT);
		assertEquals(0xFF000000, image.getRGB(4, 89));
	}

	@Test
	void testFirstFrameIsOnItsCanvas() throws IOException {
		final BufferedImage image = read(ANIMATED);
		assertEquals(30, image.getWidth());
		assertEquals(10, image.getHeight());
		assertEquals(0, image.getRGB(19, 2));
		assertEquals(0xFFC80000, image.getRGB(20, 2));
		assertEquals(0xFFC80000, image.getRGB(25, 7));
		assertEquals(0, image.getRGB(26, 7));

		// The size alone, for the passes that do not draw
		try (ImageInputStream in = WebPInputStream.of(open(ANIMATED))) {
			final ImageReader reader = ImageIO.getImageReaders(in).next();
			reader.setInput(in);
			assertEquals(new Dimension(30, 10), G2DUtils.getSize(reader));
			reader.dispose();
		}
	}

	/** The bytes read well stay as they are. */
	@Test
	void testNothingToDo() throws IOException {
		for (final String file : new String[] { TABLE, ALPHA, FLAT }) {
			final byte[] again = WebPFile.of(open(file)).file();
			assertNull(WebPFile.of(new MemoryCacheImageInputStream(new ByteArrayInputStream(again))).file());
		}
	}
}
