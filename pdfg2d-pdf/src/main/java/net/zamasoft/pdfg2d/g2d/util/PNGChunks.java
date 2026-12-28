package net.zamasoft.pdfg2d.g2d.util;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * PNG files with an ancillary chunk the ImageIO reader gives up at (2026-12-25, real-site round 124, touchtunes.com). A
 * decoder is to ignore such a chunk (PNG §13.1), and browsers do; the reader refuses the whole picture for a {@code tRNS}
 * in an image that has an alpha channel, which makers of animated PNGs write, and for a comment, a date or a density cut
 * short.
 */
public final class PNGChunks {
	private static final long SIGNATURE = 0x89504E470D0A1A0AL;

	/** An empty IDAT chunk and an IEND chunk. */
	private static final byte[] NO_IMAGE = HexFormat.of().parseHex("000000004944415435AF061E0000000049454E44AE426082");

	/** The most bytes of chunks before the image data that are looked at. */
	private static final int MAX_CHUNKS = 64 << 20;

	private PNGChunks() {
		// Utility class
	}

	/**
	 * Returns the stream itself, or a copy without the chunks the picture does not need if the stream is a PNG file whose
	 * chunks before the image data the ImageIO reader cannot read.
	 *
	 * @param in a stream at the beginning of the image; it is left there
	 * @return the stream to read the image from
	 * @throws IOException if the stream cannot be read
	 */
	public static ImageInputStream readable(final ImageInputStream in) throws IOException {
		final long start = in.getStreamPosition();
		if (!isPNG(in) || readsMetadata(in)) {
			in.seek(start);
			return in;
		}
		in.seek(start);
		final byte[] plain = withoutAncillary(in);
		in.seek(start);
		return new MemoryCacheImageInputStream(new ByteArrayInputStream(plain)) {
			@Override
			public void flushBefore(final long pos) {
				// The copy can be read again from its beginning, whatever the reader is done with.
			}
		};
	}

	private static boolean isPNG(final ImageInputStream in) throws IOException {
		final byte[] head = new byte[8];
		int n = 0;
		for (int r; n < head.length && (r = in.read(head, n, head.length - n)) > 0;) {
			n += r;
		}
		return n == head.length && ByteBuffer.wrap(head).getLong() == SIGNATURE;
	}

	/**
	 * Whether the ImageIO reader reads the chunks before the image data. It is given a copy of them with no image data:
	 * it discards what it has read of its stream, which could not go back to the beginning.
	 */
	private static boolean readsMetadata(final ImageInputStream in) throws IOException {
		final Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("png");
		if (!readers.hasNext()) {
			return true;
		}
		final ByteArrayOutputStream chunks = new ByteArrayOutputStream();
		chunks.writeBytes(ByteBuffer.allocate(8).putLong(SIGNATURE).array());
		final byte[] head = new byte[8];
		try {
			while (true) {
				in.readFully(head);
				final long length = (ByteBuffer.wrap(head).getInt() & 0xFFFFFFFFL) + 4;
				if (new String(head, 4, 4, StandardCharsets.ISO_8859_1).equals("IDAT")) {
					break;
				}
				if (chunks.size() + length > MAX_CHUNKS) {
					return true;
				}
				final byte[] data = new byte[(int) length];
				in.readFully(data);
				chunks.writeBytes(head);
				chunks.writeBytes(data);
			}
		} catch (final EOFException e) {
			return true;
		}
		chunks.writeBytes(NO_IMAGE);
		final ImageReader reader = readers.next();
		try (ImageInputStream copy = new MemoryCacheImageInputStream(new ByteArrayInputStream(chunks.toByteArray()))) {
			reader.setInput(copy);
			reader.getImageMetadata(0);
			return true;
		} catch (final IOException | RuntimeException e) {
			return false;
		} finally {
			reader.dispose();
		}
	}

	private static byte[] withoutAncillary(final ImageInputStream in) throws IOException {
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		final byte[] head = new byte[8];
		in.readFully(head);
		out.write(head);
		int colorType = -1;
		final Set<String> seen = new HashSet<>();
		final byte[] buffer = new byte[8192];
		try {
			for (String type = ""; !"IEND".equals(type);) {
				in.readFully(head);
				// (the data and the checksum after it)
				final long length = (ByteBuffer.wrap(head).getInt() & 0xFFFFFFFFL) + 4;
				type = new String(head, 4, 4, StandardCharsets.ISO_8859_1);
				if (!needed(type, length - 4, colorType) || !"IDAT".equals(type) && !seen.add(type)) {
					in.seek(in.getStreamPosition() + length);
					continue;
				}
				out.write(head);
				for (long rest = length; rest > 0;) {
					final int n = in.read(buffer, 0, (int) Math.min(buffer.length, rest));
					if (n <= 0) {
						throw new EOFException();
					}
					if ("IHDR".equals(type) && rest == length && n > 9) {
						colorType = buffer[9];
					}
					out.write(buffer, 0, n);
					rest -= n;
				}
			}
		} catch (final EOFException e) {
			// A file cut short: the reader draws the rows that are there.
		}
		return out.toByteArray();
	}

	/** Whether a decoder needs the chunk for the colors of the picture and may read it in an image of the color type. */
	private static boolean needed(final String type, final long length, final int colorType) {
		return switch (type) {
		case "IHDR", "IDAT", "IEND", "eXIf" -> true;
		case "PLTE" -> colorType == 2 || colorType == 3 || colorType == 6;
		case "tRNS" -> colorType == 0 && length == 2 || colorType == 2 && length == 6
				|| colorType == 3 && length <= 256;
		case "gAMA" -> length == 4;
		case "sRGB" -> length == 1;
		default -> false;
		};
	}
}
