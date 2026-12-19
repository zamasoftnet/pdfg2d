package net.zamasoft.pdfg2d.font.table;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import net.zamasoft.pdfg2d.font.truetype.GlyfDescript;

/**
 * Glyphs that have no outline to read come out as no outline instead of an exception (2026-12-19, real-site round 72,
 * gitee.com). A web font's glyph with a header and zero contours threw {@code ArrayIndexOutOfBoundsException} while
 * the PDF embedded the font, and the whole conversion stopped.
 */
public class GlyfTableMalformedTest {
	private static GlyfDescript read(final byte[] glyf) throws IOException {
		return read(glyf, 0, new int[] { 0, glyf.length }, 0);
	}

	private static GlyfDescript read(final byte[] file, final int glyfOffset, final int[] loca, final int gid)
			throws IOException {
		final Path path = Files.createTempFile("glyf-malformed", ".bin");
		try {
			Files.write(path, file);
			try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
				final DirectoryEntry de = new DirectoryEntry(Table.GLYF, 0, glyfOffset, file.length - glyfOffset);
				return new GlyfTable(de, new LocaTable(loca, (short) 1), raf).getDescription(gid);
			}
		} finally {
			Files.deleteIfExists(path);
		}
	}

	@Test
	public void zeroContoursHaveNoOutline() throws IOException {
		assertNull(read(new byte[] { //
				0, 0, // numberOfContours = 0
				0, 0, 0, 0, 0, 0, 0, 0, // xMin, yMin, xMax, yMax
				0, 0 // instructionLength
		}));
	}

	@Test
	public void cutShortHasNoPoints() throws IOException {
		final GlyfDescript desc = read(new byte[] { //
				0, 1, // numberOfContours = 1
				0, 0, 0, 0 // the bounding box cut short
		});
		assertTrue(desc == null || desc.getPointCount() == 0);
	}

	/** read() gives -1 at the end of the file, which as a flag repeats and as a count steps back: it looped for ever. */
	@Test
	@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	public void flagsCutShortEnd() throws IOException {
		final GlyfDescript desc = read(new byte[] { //
				0, 1, // numberOfContours = 1
				0, 0, 0, 0, 0, 0, 0, 0, // xMin, yMin, xMax, yMax
				0, 3, // endPtsOfContours[0]: 4 points
				0, 0 // instructionLength, then the flags are missing
		});
		assertTrue(desc == null || desc.getPointCount() == 0);
	}

	/** A component cut short read as all flags set, MORE_COMPONENTS among them, and added components until OOM. */
	@Test
	@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	public void compositeCutShortEnds() throws IOException {
		read(new byte[] { //
				(byte) 0xff, (byte) 0xff, // numberOfContours = -1: composite
				0, 0, 0, 0, 0, 0, 0, 0, // xMin, yMin, xMax, yMax
				0, 0x20 // flags: MORE_COMPONENTS, then the glyph index and the rest are missing
		});
	}

	/** loca offsets near 2^31 overflowed int when added to the table's offset and made the seek negative. */
	@Test
	public void offsetOutsideTheTableHasNoOutline() throws IOException {
		final byte[] file = new byte[0x100 + 16];
		assertNull(read(file, 0x100, new int[] { 0x7ffffff0, 0x7ffffff2 }, 0));
	}
}
