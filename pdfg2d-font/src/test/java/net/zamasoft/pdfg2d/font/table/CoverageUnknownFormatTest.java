package net.zamasoft.pdfg2d.font.table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * A coverage table of a format other than 1 and 2 covers no glyph (2026-12-14, measured round 5 of COPPER 4,
 * sun.com: a web font's ligature subtable had such a coverage, which read as null, and
 * {@code OpenTypeFont.buildLigatures} stopped the whole conversion with a NullPointerException).
 */
public class CoverageUnknownFormatTest {

	/** A ligature substitution subtable of format 1 whose coverage has the format 3, with one empty ligature set. */
	private static byte[] ligatureSubtable() {
		return new byte[] { //
				0, 1, // substFormat = 1
				0, 8, // coverageOffset
				0, 1, // ligatureSetCount
				0, 10, // ligatureSetOffsets[0]
				0, 3, // coverage: format 3, which does not exist
				0, 0 // ligature set: ligatureCount = 0
		};
	}

	@Test
	public void unknownFormatCoversNoGlyph() throws IOException {
		final Path file = Files.createTempFile("coverage-format3", ".bin");
		try {
			Files.write(file, ligatureSubtable());
			try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
				raf.seek(2);
				final LigatureSubstFormat1 subst = LigatureSubstFormat1.read(raf, 0);
				assertNotNull(subst.coverage());
				assertEquals(0, subst.coverage().getGlyphIds().length);
				assertEquals(-1, subst.coverage().findGlyph(0));
				assertNull(subst.getLigatureSetForGlyph(0));
			}
		} finally {
			Files.deleteIfExists(file);
		}
	}
}
