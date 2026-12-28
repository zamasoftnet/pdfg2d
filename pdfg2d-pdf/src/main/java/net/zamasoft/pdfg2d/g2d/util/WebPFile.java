package net.zamasoft.pdfg2d.g2d.util;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.IntStream;

import javax.imageio.stream.ImageInputStream;

/**
 * What the TwelveMonkeys reader has to be told of a WebP file to draw it as browsers do (2026-12-27).
 * <ul>
 * <li>An index beyond the color table of the lossless format is transparent black (RFC 9649 §4.4), so libwebp leaves that
 * color out when it would be the last one of the table. The reader takes the last color it finds instead: the ground of a
 * logo with 17 to 256 colors was filled with it, and a photo whose alpha is coded as differences had stripes all over
 * (lyrahealth.com). The table is written again with as many colors as an index can name; what follows it is copied bit by
 * bit.</li>
 * <li>An alpha plane that is not compressed (a small picture, or a noisy plane) was read as opaque: it is written in the
 * lossless format.</li>
 * <li>The reader takes 8 bytes at a time, and failed on a picture of one color, whose data are shorter.</li>
 * <li>The first frame of an animation has a place on its canvas. The reader returns the frame alone.</li>
 * </ul>
 *
 * @param file   the file written again, or null if the reader reads it well
 * @param canvas the place of the first frame of an animation, and the size of the canvas, or null
 * @author MIYABE Tatsuhiko
 */
record WebPFile(byte[] file, Canvas canvas) {
	/** Where the first frame of an animation is on its canvas. */
	record Canvas(int width, int height, int x, int y) {
	}

	/** More bytes than a table takes: 5 codes of 280 lengths at the most, and 256 colors. */
	private static final int TABLE_BYTES = 8192;
	/** The type of the transform that has a table. */
	private static final int COLOR_INDEXING = 3;
	/** The order the lengths of the code of the code lengths are written in. */
	private static final int[] LENGTH_ORDER = { 17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15 };
	/** The 120 pixels before the current one that have short distance codes, nearest first: {columns, rows} back. */
	private static final int[][] NEAR = IntStream.range(0, 8 * 16).mapToObj(i -> new int[] { i % 16 - 7, i / 16 })
			.filter(p -> p[1] > 0 || p[0] > 0)
			.sorted(Comparator.<int[]>comparingInt(p -> p[0] * p[0] + p[1] * p[1]).thenComparingInt(p -> Math.abs(p[0]))
					.thenComparingInt(p -> -p[0]))
			.toArray(int[][]::new);

	/** What the reader takes at a time. */
	private static final int READ_AHEAD = 8;

	/**
	 * Reads a WebP file.
	 *
	 * @param in a WebP file, from its beginning; it is left anywhere
	 */
	static WebPFile of(final ImageInputStream in) throws IOException {
		// The chunks around the image, the innermost last: a frame of an animation has a header before its chunks
		final long[] sizes = { 4, -1, -1 };
		int depth = 0;
		int width = 0;
		int height = 0;
		Canvas canvas = null;
		final byte[] head = new byte[8 + 12];
		for (long at = 12;;) {
			in.seek(at);
			if (readUpTo(in, head) < 8) {
				return new WebPFile(null, canvas);
			}
			final String tag = new String(head, 0, 4, StandardCharsets.ISO_8859_1);
			final long size = head[4] & 0xFFL | (head[5] & 0xFFL) << 8 | (head[6] & 0xFFL) << 16 | (head[7] & 0xFFL) << 24;
			if (at + size > Integer.MAX_VALUE - TABLE_BYTES) {
				// Damaged (the streams of ImageIO do not say the end at a position that far)
				return new WebPFile(null, canvas);
			}
			switch (tag) {
			case "ANMF" -> {
				// Only the first frame is drawn
				if (depth > 0) {
					return new WebPFile(null, canvas);
				}
				sizes[++depth] = at + 4;
				canvas = new Canvas(width, height, 2 * int24(head, 8), 2 * int24(head, 11));
				at += 8 + 16;
			}
			case "VP8L", "ALPH" -> {
				sizes[++depth] = at + 4;
				return new WebPFile(rewrite(in, at + 8, size, "VP8L".equals(tag), Arrays.copyOf(sizes, depth + 1)),
						canvas);
			}
			case "VP8 " -> {
				return new WebPFile(null, canvas);
			}
			case "VP8X" -> {
				width = int24(head, 12) + 1;
				height = int24(head, 15) + 1;
				at += 8 + size + (size & 1);
			}
			default -> at += 8 + size + (size & 1);
			}
		}
	}

	/** Returns the file with the data of its chunk in the lossless format written again, or null if they are well. */
	private static byte[] rewrite(final ImageInputStream in, final long start, final long size, final boolean lossless,
			final long[] sizes) throws IOException {
		in.seek(start);
		final byte[] begin = new byte[(int) Math.min(size, TABLE_BYTES)];
		if (readUpTo(in, begin) < begin.length || begin.length < 2) {
			return null;
		}
		// The signature and the size of the image, or the filter and the compression of the alpha plane
		final int header = lossless ? 5 : 1;
		final int compression = lossless ? 1 : begin[0] & 3;
		if (compression > 1) {
			return null;
		}
		int[] colors = {};
		int all = 0;
		final Bits read = new Bits(begin, header * 8L);
		if (compression == 1) {
			try {
				// (libwebp writes this transform first)
				if (read.read(1) == 1 && read.read(2) == COLOR_INDEXING) {
					colors = read.readRow(read.read(8) + 1);
					all = colors.length > 16 ? 256 : colors.length > 4 ? 16 : colors.length > 2 ? 4 : 2;
				}
			} catch (final EOFException e) {
				// Damaged: the reader says so
				return null;
			}
		}
		int last = 0;
		for (final int color : colors) {
			// The colors are written as the differences to the ones before
			last = add(last, color);
		}
		final boolean incomplete = colors.length < all && last != 0;
		if (compression == 1 && !incomplete && size >= header + READ_AHEAD) {
			return null;
		}

		in.seek(0);
		final ByteArrayOutputStream whole = new ByteArrayOutputStream();
		final byte[] block = new byte[8192];
		for (int n = in.read(block, 0, block.length); n > 0; n = in.read(block, 0, block.length)) {
			whole.write(block, 0, n);
		}
		final byte[] file = whole.toByteArray();
		if (file.length < start + size) {
			return null;
		}
		final byte[] result = new byte[file.length + TABLE_BYTES];
		System.arraycopy(file, 0, result, 0, (int) start + header);
		final Bits out = new Bits(result, (start + header) * 8);
		final Bits rest = new Bits(file, (start + header) * 8);
		if (incomplete) {
			out.write(1, 1);
			out.write(COLOR_INDEXING, 2);
			out.write(all - 1, 8);
			final int[] complete = Arrays.copyOf(colors, all);
			complete[colors.length] = add(~last, 0x01010101);
			out.writeRow(complete);
			rest.bit = start * 8 + read.bit;
		} else if (compression == 0) {
			result[(int) start] |= 1;
			// No transform, no color cache and one group of codes: the plane is the green of the picture
			out.write(0, 3);
			out.writeCodes(1);
		}
		final long end = (start + size) * 8;
		while (rest.bit < end) {
			final int n = (int) Math.min(8, end - rest.bit);
			final int bits = rest.read(n);
			out.write(compression == 0 ? Integer.reverse(bits) >>> 24 : bits, n);
		}
		// The size of the chunk, which is even in the file, and those of the ones around it
		final int bytes = (int) Math.max(header + READ_AHEAD, (out.bit + 7) / 8 - start);
		final int next = (int) start + bytes + (bytes & 1);
		final int from = (int) Math.min(file.length, start + size + (size & 1));
		System.arraycopy(file, from, result, next, file.length - from);
		for (int i = 0; i < sizes.length; ++i) {
			final long at = sizes[i] * 8;
			new Bits(result, at).write(i == sizes.length - 1 ? bytes : new Bits(file, at).read(32) + next - from, 32);
		}
		return Arrays.copyOf(result, next + file.length - from);
	}

	private static int int24(final byte[] b, final int off) {
		return b[off] & 0xFF | (b[off + 1] & 0xFF) << 8 | (b[off + 2] & 0xFF) << 16;
	}

	/** Adds two colors, each component apart. */
	private static int add(final int a, final int b) {
		return (a & 0xFF00FF00) + (b & 0xFF00FF00) & 0xFF00FF00 | (a & 0x00FF00FF) + (b & 0x00FF00FF) & 0x00FF00FF;
	}

	private static int readUpTo(final ImageInputStream in, final byte[] b) throws IOException {
		int n = 0;
		while (n < b.length) {
			final int r = in.read(b, n, b.length - n);
			if (r <= 0) {
				break;
			}
			n += r;
		}
		return n;
	}

	/** Data in the lossless format: the lowest bit of a byte is its first. */
	private static final class Bits {
		private final byte[] data;
		/** The next bit to read or to write. */
		private long bit;

		Bits(final byte[] data, final long bit) {
			this.data = data;
			this.bit = bit;
		}

		private int read(final int bits) throws EOFException {
			int value = 0;
			for (int i = 0; i < bits; ++i, ++this.bit) {
				final int at = (int) (this.bit >> 3);
				if (at >= this.data.length) {
					throw new EOFException();
				}
				value |= (this.data[at] >> (this.bit & 7) & 1) << i;
			}
			return value;
		}

		private void write(final int value, final int bits) {
			for (int i = 0; i < bits; ++i, ++this.bit) {
				final int at = (int) (this.bit >> 3);
				final int mask = 1 << (this.bit & 7);
				this.data[at] = (byte) ((value >> i & 1) == 0 ? this.data[at] & ~mask : this.data[at] | mask);
			}
		}

		/** Reads an image of one row, in ARGB. */
		private int[] readRow(final int width) throws EOFException {
			final int cacheBits = this.read(1) == 0 ? 0 : this.read(4);
			final int[] cache = new int[cacheBits == 0 ? 0 : 1 << cacheBits];
			final Code green = this.readCode(256 + 24 + cache.length);
			final Code red = this.readCode(256);
			final Code blue = this.readCode(256);
			final Code alpha = this.readCode(256);
			final Code distance = this.readCode(40);
			final int[] row = new int[width];
			for (int i = 0; i < width;) {
				final int symbol = green.read(this);
				final int first = i;
				if (symbol < 256) {
					final int r = red.read(this);
					final int b = blue.read(this);
					row[i++] = alpha.read(this) << 24 | r << 16 | symbol << 8 | b;
				} else if (symbol < 256 + 24) {
					final int length = this.readLong(symbol - 256);
					final int code = this.readLong(distance.read(this));
					final int back = code > NEAR.length ? code - NEAR.length
							: Math.max(1, NEAR[code - 1][1] * width + NEAR[code - 1][0]);
					if (back > i) {
						throw new EOFException();
					}
					for (final int end = Math.min(width, i + length); i < end; ++i) {
						row[i] = row[i - back];
					}
				} else {
					row[i++] = cache[symbol - 256 - 24];
				}
				for (int k = first; k < i && cache.length > 0; ++k) {
					cache[0x1E35A7BD * row[k] >>> 32 - cacheBits] = row[k];
				}
			}
			return row;
		}

		/** Reads a length or a distance, whose code gives its highest bits. */
		private int readLong(final int symbol) throws EOFException {
			if (symbol < 4) {
				return symbol + 1;
			}
			final int bits = symbol - 2 >> 1;
			return (2 + (symbol & 1) << bits) + this.read(bits) + 1;
		}

		private Code readCode(final int symbols) throws EOFException {
			final int[] lengths = new int[symbols];
			if (this.read(1) == 1) {
				final boolean two = this.read(1) == 1;
				lengths[this.read(this.read(1) == 0 ? 1 : 8)] = 1;
				if (two) {
					lengths[this.read(8)] = 1;
				}
				return new Code(lengths);
			}
			final int[] ofLengths = new int[LENGTH_ORDER.length];
			final int n = 4 + this.read(4);
			for (int i = 0; i < n; ++i) {
				ofLengths[LENGTH_ORDER[i]] = this.read(3);
			}
			final Code code = new Code(ofLengths);
			int left = this.read(1) == 0 ? symbols : 2 + this.read(2 + 2 * this.read(3));
			int before = 8;
			for (int i = 0; i < symbols && left > 0; --left) {
				final int length = code.read(this);
				if (length < 16) {
					lengths[i++] = length;
					before = length == 0 ? before : length;
					continue;
				}
				final int repeat = length == 16 ? 3 + this.read(2) : length == 17 ? 3 + this.read(3) : 11 + this.read(7);
				final int end = Math.min(symbols, i + repeat);
				Arrays.fill(lengths, i, end, length == 16 ? before : 0);
				i = end;
			}
			return new Code(lengths);
		}

		/** Writes an image of one row with codes of 8 bits. */
		private void writeRow(final int[] row) {
			this.write(0, 1);
			this.writeCodes(4);
			for (final int color : row) {
				for (final int shift : new int[] { 8, 16, 0, 24 }) {
					this.write(Integer.reverse(color >> shift & 0xFF) >>> 24, 8);
				}
			}
		}

		/**
		 * Writes the codes of green, red, blue, alpha and the distances.
		 *
		 * @param used how many of them have the 256 values, in 8 bits; the others have the value 0, which takes no bit
		 */
		private void writeCodes(final int used) {
			for (int i = 0; i < used; ++i) {
				// The code of the code lengths: 0 for a length of 8, 1 for a run of zeros
				this.write(0, 1);
				this.write(12 - 4, 4);
				for (int k = 0; k < 12; ++k) {
					this.write(LENGTH_ORDER[k] == 8 || LENGTH_ORDER[k] == 18 ? 1 : 0, 3);
				}
				this.write(0, 1);
				for (int k = 0; k < 256; ++k) {
					this.write(0, 1);
				}
				if (i == 0) {
					// Green has the 24 lengths too
					this.write(1, 1);
					this.write(24 - 11, 7);
				}
			}
			for (int i = used; i < 5; ++i) {
				this.write(1, 4);
			}
		}
	}

	/** A canonical prefix code. */
	private static final class Code {
		/** How many symbols have each length, and the symbols in the order of their codes. */
		private final int[] counts = new int[16], symbols;

		Code(final int[] lengths) {
			this.symbols = IntStream.range(0, lengths.length).filter(i -> lengths[i] > 0).boxed()
					.sorted(Comparator.comparingInt(i -> lengths[i])).mapToInt(i -> i).toArray();
			for (final int symbol : this.symbols) {
				++this.counts[lengths[symbol]];
			}
		}

		int read(final Bits in) throws EOFException {
			if (this.symbols.length <= 1) {
				// A single symbol takes no bit
				return this.symbols.length == 0 ? 0 : this.symbols[0];
			}
			int code = 0;
			int first = 0;
			int index = 0;
			for (int length = 1; length < this.counts.length; ++length) {
				code = code << 1 | in.read(1);
				first <<= 1;
				if (code - first < this.counts[length]) {
					return this.symbols[index + code - first];
				}
				index += this.counts[length];
				first += this.counts[length];
			}
			throw new EOFException();
		}
	}
}
