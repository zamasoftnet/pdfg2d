package net.zamasoft.pdfg2d.font.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reads through {@link BufferedRandomAccessFile} (2026-12-07, round 19, epa-offices-organization-chart). The read of
 * an array recursed once per buffer of 512 bytes, and Woff2Decoder reads a whole WOFF2 file at once: a font of a few
 * MB overflowed the stack and the conversion failed.
 */
public class BufferedRandomAccessFileTest {
	@TempDir
	File dir;

	private File write(final byte[] data) throws IOException {
		final File file = new File(this.dir, "data.bin");
		Files.write(file.toPath(), data);
		return file;
	}

	private static byte[] random(final int size) {
		final byte[] data = new byte[size];
		new Random(19).nextBytes(data);
		return data;
	}

	/** A whole file of 8 MB in one call on a thread with a small stack (16,384 buffers). */
	@Test
	public void readsALargeArrayWithoutDeepRecursion() throws Throwable {
		final byte[] data = random(8 << 20);
		final File file = this.write(data);
		final byte[] read = new byte[data.length];
		final Throwable[] error = new Throwable[1];
		final Thread thread = new Thread(null, () -> {
			try (final BufferedRandomAccessFile raf = new BufferedRandomAccessFile(file, "r")) {
				raf.readFully(read);
			} catch (final Throwable e) {
				error[0] = e;
			}
		}, "small-stack", 256 * 1024);
		thread.start();
		thread.join();
		if (error[0] != null) {
			throw error[0];
		}
		assertArrayEquals(data, read);
	}

	/** Reads that start inside the buffer, cross it, follow a seek, and run into the end of the file. */
	@Test
	public void readsAcrossBuffersSeeksAndTheEnd() throws IOException {
		final byte[] data = random(5000);
		try (final BufferedRandomAccessFile raf = new BufferedRandomAccessFile(this.write(data), "r")) {
			assertEquals(data[0] & 0xFF, raf.read());
			final byte[] b = new byte[1200];
			assertEquals(1200, raf.read(b, 0, 1200));
			assertArrayEquals(Arrays.copyOfRange(data, 1, 1201), b);
			assertEquals(1201, raf.getFilePointer());
			raf.seek(4000);
			assertEquals(0, raf.read(b, 0, 0));
			assertEquals(1000, raf.read(b, 100, 1100));
			assertArrayEquals(Arrays.copyOfRange(data, 4000, 5000), Arrays.copyOfRange(b, 100, 1100));
			assertEquals(5000, raf.getFilePointer());
			assertEquals(-1, raf.read(b, 0, 10));
		}
	}
}
