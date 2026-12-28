package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.junit.jupiter.api.Test;

/** What the WebP reader is shown of a file: the reserved bits cleared, in blocks, and of unknown length (2026-12-26). */
class WebPInputStreamTest {
	/** The size of the blocks read. */
	private static final int BLOCK = 8192;

	/** A file as large as two blocks and a half, whose bytes after the header are random but the same each time. */
	private static byte[] file(final String firstChunk) {
		final byte[] b = new byte[BLOCK * 2 + BLOCK / 2];
		new Random(20261226).nextBytes(b);
		System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, b, 0, 4);
		System.arraycopy(("WEBP" + firstChunk).getBytes(StandardCharsets.US_ASCII), 0, b, 8, 8);
		b[20] = (byte) 0xFF;
		b[21] = (byte) 0xE2;
		b[22] = 0x0C;
		b[23] = 0x58;
		return b;
	}

	/** The bytes of the file as the reader is to see them. */
	private static byte[] cleared(final byte[] file) {
		final byte[] b = file.clone();
		b[20] = 0x3E;
		b[21] = b[22] = b[23] = 0;
		return b;
	}

	/** Counts the reads of the stream underneath. */
	private static final class Counted extends MemoryCacheImageInputStream {
		private int reads = 0;

		Counted(final byte[] b) {
			super(new ByteArrayInputStream(b));
		}

		@Override
		public int read() throws IOException {
			++this.reads;
			return super.read();
		}

		@Override
		public int read(final byte[] b, final int off, final int len) throws IOException {
			++this.reads;
			return super.read(b, off, len);
		}
	}

	@Test
	void reservedBitsAreCleared() throws IOException {
		final byte[] file = file("VP8X"), want = cleared(file), got = new byte[file.length];
		final ImageInputStream in = WebPInputStream.of(new Counted(file));
		in.readFully(got);
		assertArrayEquals(want, got);
		assertEquals(-1, in.read());
		assertEquals(-1, in.read(got, 0, 1));
	}

	/** A block that starts within the reserved bytes, as after a seek, has the rest of them cleared. */
	@Test
	void reservedBitsAreClearedAfterSeeks() throws IOException {
		final byte[] file = file("VP8X"), want = cleared(file);
		for (final int from : new int[] { 19, 20, 21, 22, 23, 24 }) {
			final ImageInputStream in = WebPInputStream.of(new Counted(file));
			in.seek(file.length - 1);
			assertEquals(want[file.length - 1] & 0xFF, in.read());
			in.seek(from);
			for (int i = from; i < 28; ++i) {
				assertEquals(want[i] & 0xFF, in.read(), "byte " + i + " from " + from);
			}
		}
	}

	/** The simple formats have no such bits: what stands there is the image. */
	@Test
	void otherFormatsAreLeftAsTheyAre() throws IOException {
		for (final String chunk : new String[] { "VP8 ", "VP8L" }) {
			final byte[] file = file(chunk), got = new byte[file.length];
			WebPInputStream.of(new Counted(file)).readFully(got);
			assertArrayEquals(file, got);
		}
	}

	/** Reading byte by byte, as the reader does, asks the stream underneath once for a block. */
	@Test
	void bytesAreReadInBlocks() throws IOException {
		final byte[] file = file("VP8L");
		final Counted under = new Counted(file);
		final ImageInputStream in = WebPInputStream.of(under);
		under.reads = 0;
		for (int i = 0; i < file.length; ++i) {
			assertEquals(file[i] & 0xFF, in.read());
		}
		assertTrue(under.reads <= 6, "reads: " + under.reads);
	}

	@Test
	void positionsAndBits() throws IOException {
		final byte[] file = file("VP8L");
		final ImageInputStream in = WebPInputStream.of(new Counted(file));
		assertEquals(-1, in.length()); // the reader refuses plain grounds by the length
		final Random random = new Random(1);
		final byte[] got = new byte[300];
		for (int i = 0; i < 200; ++i) {
			final int at = random.nextInt(file.length - got.length);
			in.seek(at);
			in.readFully(got);
			assertArrayEquals(java.util.Arrays.copyOfRange(file, at, at + got.length), got, "from " + at);
			assertEquals(at + got.length, in.getStreamPosition());
		}
		in.seek(BLOCK - 1);
		assertEquals((file[BLOCK - 1] & 0xFF) << 8 | file[BLOCK] & 0xFF, in.readBits(16));
		assertEquals((file[BLOCK + 1] & 0xFF) >> 5, in.readBits(3));
		in.mark();
		assertEquals(file[BLOCK + 1], in.readByte()); // from the start of the byte whose bits were read
		in.reset();
		assertEquals((file[BLOCK + 1] & 0xFF) >> 2 & 7, in.readBits(3));
	}

	@Test
	void otherFilesAreLeftAlone() throws IOException {
		assertNull(WebPInputStream.of(null));
		for (final byte[] file : new byte[][] { {}, new byte[10], new byte[100],
				"RIFF0000WAVEfmt 0000".getBytes(StandardCharsets.US_ASCII) }) {
			final ImageInputStream in = new Counted(file);
			assertSame(in, WebPInputStream.of(in));
			assertEquals(0, in.getStreamPosition());
		}
	}
}
