package net.zamasoft.pdfg2d.g2d.util;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Objects;

import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageInputStreamImpl;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * A WebP file as the TwelveMonkeys reader is to see it.
 * <ul>
 * <li>The reserved bits of its {@code VP8X} chunk are 0 (2026-12-14, measured round 4, walkwheelcycletrust.org.uk: all
 * 7 photos of the page were missing, "Cannot read image data ... (decode)"). The WebP container (RFC 9649 §2.7) says
 * these bits MUST be 0 and readers MUST ignore them; the files of an encoder that leaves garbage there (the
 * {@code format=webp} images of an image server: {@code e2 0c 58} after the flags) show in browsers, while the reader
 * throws "Unexpected 'VP8X' chunk reserved value". The bits are the lowest and the two highest of the flags byte
 * (offset 20) and the three bytes after it.</li>
 * <li>Its length is not known (2026-12-25). Since 3.14 the reader refuses an image of more than 2048 times the bytes of
 * its file, which plain grounds are: 3000 x 3000 pixels of one color take 16 kB. The size of an image is limited by the
 * pixel limit of the caller, and by the reader at 512 MB or half of the heap for a stream of unknown length.</li>
 * <li>It is read in blocks (2026-12-26). The reader takes it byte by byte, and the streams of ImageIO that keep the image
 * in a file ask the system for each: a photo of 1920 x 1080 took 0.8 seconds in place of 0.12, and 14 in place of 0.2
 * in the lossless format. A page of 480 photos (wat.tv) did not end within 10 minutes.</li>
 * <li>What the reader misreads is written in another way ({@link WebPFile}).</li>
 * </ul>
 */
public final class WebPInputStream extends ImageInputStreamImpl {
	/** Offset of the flags byte of a {@code VP8X} chunk that follows the RIFF header. */
	private static final int FLAGS = 20;
	/** The reserved bits of the flags byte: Rsv (2 bits) and R (1 bit) around I, L, E, X and A. */
	private static final int FLAGS_RESERVED = 0xC1;

	private final ImageInputStream in;

	/** The stream given, if {@link #in} is a copy of it. */
	private final ImageInputStream source;

	/** The place of the first frame of an animation, or null. */
	private final WebPFile.Canvas canvas;

	/** Whether the file has a {@code VP8X} chunk. */
	private final boolean extended;

	/** The bytes from {@link #blockStart} on, the reserved bits cleared. */
	private final byte[] block = new byte[8192];
	private long blockStart = 0;
	private int blockLength = 0;

	private WebPInputStream(final ImageInputStream in, final ImageInputStream source, final boolean extended,
			final WebPFile.Canvas canvas) {
		this.canvas = canvas;
		this.in = in;
		this.source = source;
		this.extended = extended;
	}

	/**
	 * Returns the stream itself, or the wrapped one if it is a WebP file.
	 *
	 * @param in a stream at the beginning of the image, or {@code null}; it is left there
	 * @return the stream to read the image from
	 * @throws IOException if the stream cannot be read
	 */
	public static ImageInputStream of(final ImageInputStream in) throws IOException {
		if (in == null) {
			return null;
		}
		final byte[] head = new byte[16];
		in.mark();
		int n = 0;
		try {
			while (n < head.length) {
				final int r = in.read(head, n, head.length - n);
				if (r <= 0) {
					break;
				}
				n += r;
			}
		} finally {
			in.reset();
		}
		if (n < head.length || !tag(head, 0, "RIFF") || !tag(head, 8, "WEBP")) {
			return in;
		}
		in.mark();
		final WebPFile file;
		try {
			file = WebPFile.of(in);
		} finally {
			in.reset();
		}
		return new WebPInputStream(file.file() == null ? in
				: new MemoryCacheImageInputStream(new ByteArrayInputStream(file.file())), in, tag(head, 12, "VP8X"),
				file.canvas());
	}

	/** The place of the first frame of an animation, or null. */
	WebPFile.Canvas canvas() {
		return this.canvas;
	}

	private static boolean tag(final byte[] b, final int off, final String tag) {
		for (int i = 0; i < 4; ++i) {
			if (b[off + i] != tag.charAt(i)) {
				return false;
			}
		}
		return true;
	}

	/** Reads the block that starts at the position, if the position is not in the one at hand; false at the end. */
	private boolean fill() throws IOException {
		if (this.streamPos >= this.blockStart && this.streamPos < this.blockStart + this.blockLength) {
			return true;
		}
		this.blockLength = 0;
		this.in.seek(this.streamPos);
		final int n = this.in.read(this.block, 0, this.block.length);
		if (n <= 0) {
			return false;
		}
		this.blockStart = this.streamPos;
		this.blockLength = n;
		if (this.extended) {
			for (int i = (int) Math.max(0, FLAGS - this.blockStart); i < n && this.blockStart + i <= FLAGS + 3; ++i) {
				this.block[i] = this.blockStart + i == FLAGS ? (byte) (this.block[i] & ~FLAGS_RESERVED) : 0;
			}
		}
		return true;
	}

	@Override
	public int read() throws IOException {
		this.bitOffset = 0;
		return this.fill() ? this.block[(int) (this.streamPos++ - this.blockStart)] & 0xFF : -1;
	}

	@Override
	public int read(final byte[] b, final int off, final int len) throws IOException {
		Objects.checkFromIndexSize(off, len, b.length);
		this.bitOffset = 0;
		if (len == 0) {
			return 0;
		}
		if (!this.fill()) {
			return -1;
		}
		final int at = (int) (this.streamPos - this.blockStart);
		final int n = Math.min(len, this.blockLength - at);
		System.arraycopy(this.block, at, b, off, n);
		this.streamPos += n;
		return n;
	}

	/** Left to the stream read, which the loader keeps rewindable. */
	@Override
	public void flushBefore(final long pos) throws IOException {
		this.in.flushBefore(pos);
	}

	@Override
	public void close() throws IOException {
		super.close();
		if (this.in != this.source) {
			this.in.close();
		}
		this.source.close();
	}
}
