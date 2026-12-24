package net.zamasoft.pdfg2d.font.table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The two rules that every cmap format follows in {@link GenericCmapFormat} (2026-12-24):
 * <ul>
 * <li>several characters may have the same glyph (format 4 with a glyph id array gave a shared glyph to the first of
 * its characters only);</li>
 * <li>a glyph id that the font does not have is no mapping, and the other characters keep theirs (such an id ended the
 * reading with an {@link ArrayIndexOutOfBoundsException} in formats 2, 8, 12 and 13, and was handed on as a glyph in
 * formats 0, 4 and 6).</li>
 * </ul>
 * The data starts after the 16 bit format field, as {@link GenericCmapFormat#read(int, int, RandomAccessFile)}
 * expects.
 */
public class CmapGlyphRuleTest {
	@TempDir
	Path tempDir;

	private GenericCmapFormat parse(final int format, final int numGlyphs, final ByteArrayOutputStream data)
			throws IOException {
		final var file = Files.createTempFile(this.tempDir, "cmap", ".bin").toFile();
		Files.write(file.toPath(), data.toByteArray());
		try (final var raf = new RandomAccessFile(file, "r")) {
			return GenericCmapFormat.read(format, numGlyphs, raf);
		}
	}

	/** Formats below 8 start with 16 bit length and language fields. */
	private static DataOutputStream shortHeader(final ByteArrayOutputStream buff) throws IOException {
		final var out = new DataOutputStream(buff);
		out.writeShort(0); // length (unused by the parser)
		out.writeShort(0); // language
		return out;
	}

	/** Formats 8 to 13 start with reserved, 32 bit length and language fields. */
	private static DataOutputStream longHeader(final ByteArrayOutputStream buff) throws IOException {
		final var out = new DataOutputStream(buff);
		out.writeShort(0); // reserved
		out.writeInt(0); // length (unused by the parser)
		out.writeInt(0); // language
		return out;
	}

	/**
	 * A format 4 subtable of two segments and the terminator: the first maps {@code first} with idDelta to
	 * {@code firstGlyph}, the second maps the characters from {@code second} through the glyph id array.
	 */
	private static ByteArrayOutputStream format4(final int first, final int firstGlyph, final int second,
			final int... glyphIdArray) throws IOException {
		final var buff = new ByteArrayOutputStream();
		final var out = shortHeader(buff);
		out.writeShort(6); // segCountX2
		out.writeShort(0); // searchRange (unused)
		out.writeShort(0); // entrySelector (unused)
		out.writeShort(0); // rangeShift (unused)
		out.writeShort(first); // endCount
		out.writeShort(second + glyphIdArray.length - 1);
		out.writeShort(0xFFFF);
		out.writeShort(0); // reservedPad
		out.writeShort(first); // startCount
		out.writeShort(second);
		out.writeShort(0xFFFF);
		out.writeShort((firstGlyph - first) & 0xFFFF); // idDelta
		out.writeShort(0);
		out.writeShort(1);
		out.writeShort(0); // idRangeOffset
		out.writeShort(4); // from this slot: over the slot of the terminator to the glyph id array
		out.writeShort(0);
		for (final int glyphId : glyphIdArray) {
			out.writeShort(glyphId);
		}
		return buff;
	}

	@Test
	public void format4GivesAGlyphOfTheArrayToEachOfItsCharacters() throws Exception {
		// U+2010 to U+2012: the first two share glyph 5
		final var cmap = this.parse(4, 32, format4(0x2D, 9, 0x2010, 5, 5, 6));
		assertEquals(5, cmap.mapCharCode(0x2010));
		assertEquals(5, cmap.mapCharCode(0x2011), "the second character of a glyph in the array");
		assertEquals(6, cmap.mapCharCode(0x2012));
	}

	@Test
	public void format4GivesAGlyphOfADeltaSegmentToACharacterOfTheArray() throws Exception {
		// U+0020 has glyph 3 by idDelta, U+00A0 has it through the array
		final var cmap = this.parse(4, 32, format4(0x20, 3, 0xA0, 3, 7));
		assertEquals(3, cmap.mapCharCode(0x20));
		assertEquals(3, cmap.mapCharCode(0xA0), "a character of the array whose glyph a delta segment has mapped");
		assertEquals(7, cmap.mapCharCode(0xA1));
		// The reverse lookup of this class names the smallest character
		assertEquals(Integer.valueOf(0x20), cmap.getCharacterCode(3));
	}

	@Test
	public void format4IgnoresAGlyphTheFontDoesNotHave() throws Exception {
		// 10 glyphs: glyph 12 (idDelta) and glyph 10 (array) are not in the font
		final var cmap = this.parse(4, 10, format4(0x20, 12, 0xA0, 10, 9));
		assertEquals(0, cmap.mapCharCode(0x20));
		assertEquals(0, cmap.mapCharCode(0xA0));
		assertEquals(9, cmap.mapCharCode(0xA1));
	}

	@Test
	public void format0IgnoresAGlyphTheFontDoesNotHave() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = shortHeader(buff);
		final var mapping = new byte[256];
		mapping[0x41] = (byte) 200;
		mapping[0x42] = 4;
		out.write(mapping);

		final var cmap = this.parse(0, 100, buff);
		assertEquals(0, cmap.mapCharCode(0x41));
		assertEquals(4, cmap.mapCharCode(0x42));
	}

	@Test
	public void format6IgnoresAGlyphTheFontDoesNotHave() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = shortHeader(buff);
		out.writeShort(0x30); // firstCode
		out.writeShort(3); // entryCount
		out.writeShort(5);
		out.writeShort(500);
		out.writeShort(7);

		final var cmap = this.parse(6, 16, buff);
		assertEquals(5, cmap.mapCharCode(0x30));
		assertEquals(0, cmap.mapCharCode(0x31));
		assertEquals(7, cmap.mapCharCode(0x32));
	}

	@Test
	public void format2IgnoresASumBelowZero() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = shortHeader(buff);
		for (int i = 0; i < 256; ++i) {
			out.writeShort(0); // subHeaderKeys: every first byte uses sub-header 0
		}
		out.writeShort(0x41); // firstCode
		out.writeShort(3); // entryCount
		out.writeShort(-10); // idDelta
		out.writeShort(2); // idRangeOffset: the glyph index array follows this field
		out.writeShort(3); // 3 - 10 is below zero: modulo 65536 it is not a glyph of the font
		out.writeShort(15);
		out.writeShort(40); // 30: not a glyph of the font either

		final var cmap = this.parse(2, 16, buff);
		assertEquals(0, cmap.mapCharCode(0x41));
		assertEquals(5, cmap.mapCharCode(0x42));
		assertEquals(0, cmap.mapCharCode(0x43));
	}

	@Test
	public void format8IgnoresTheGlyphsTheFontDoesNotHave() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = longHeader(buff);
		out.write(new byte[8192]); // is32: every character code is 16 bit
		out.writeInt(3); // nGroups
		out.writeInt(0x41);
		out.writeInt(0x43);
		out.writeInt(15); // glyphs 15, 16, 17 of 16
		out.writeInt(0x50);
		out.writeInt(0x51);
		out.writeInt(0xFFFFFFF0); // unsigned: far beyond the font
		out.writeInt(0x60);
		out.writeInt(0x60);
		out.writeInt(2);

		final var cmap = this.parse(8, 16, buff);
		assertEquals(15, cmap.mapCharCode(0x41));
		assertEquals(0, cmap.mapCharCode(0x42), "the glyph id that equals the number of glyphs");
		assertEquals(0, cmap.mapCharCode(0x43));
		assertEquals(0, cmap.mapCharCode(0x50));
		assertEquals(2, cmap.mapCharCode(0x60), "the group after the damaged ones");
	}

	@Test
	public void format10IgnoresAGlyphTheFontDoesNotHave() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = longHeader(buff);
		out.writeInt(0x20); // startCharCode
		out.writeInt(3); // numChars
		out.writeShort(1);
		out.writeShort(999);
		out.writeShort(2);

		final var cmap = this.parse(10, 4, buff);
		assertEquals(1, cmap.mapCharCode(0x20));
		assertEquals(0, cmap.mapCharCode(0x21));
		assertEquals(2, cmap.mapCharCode(0x22), "the character after the damaged one");
	}

	@Test
	public void format12IgnoresTheGlyphsTheFontDoesNotHave() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = longHeader(buff);
		out.writeInt(3); // nGroups
		out.writeInt(0x41);
		out.writeInt(0x43);
		out.writeInt(15); // glyphs 15, 16, 17 of 16
		out.writeInt(0x50);
		out.writeInt(0x51);
		out.writeInt(0xFFFFFFF0); // unsigned: far beyond the font
		out.writeInt(0x60);
		out.writeInt(0x60);
		out.writeInt(2);

		final var cmap = this.parse(12, 16, buff);
		assertEquals(15, cmap.mapCharCode(0x41));
		assertEquals(0, cmap.mapCharCode(0x42));
		assertEquals(0, cmap.mapCharCode(0x50));
		assertEquals(2, cmap.mapCharCode(0x60), "the group after the damaged ones");
	}

	@Test
	public void format13IgnoresTheGlyphsTheFontDoesNotHave() throws Exception {
		final var buff = new ByteArrayOutputStream();
		final var out = longHeader(buff);
		out.writeInt(4); // nGroups
		out.writeInt(0x41);
		out.writeInt(0x42);
		out.writeInt(16); // the number of glyphs: one past the last glyph
		out.writeInt(0x50);
		out.writeInt(0x51);
		out.writeInt(0xFFFFFFFF); // unsigned: far beyond the font
		out.writeInt(0x55);
		out.writeInt(0x55);
		out.writeInt(21);
		out.writeInt(0x60);
		out.writeInt(0x61);
		out.writeInt(2);

		final var cmap = this.parse(13, 16, buff);
		assertEquals(0, cmap.mapCharCode(0x41));
		assertEquals(0, cmap.mapCharCode(0x50));
		assertEquals(0, cmap.mapCharCode(0x55));
		assertEquals(2, cmap.mapCharCode(0x60), "the group after the damaged ones");
		assertEquals(2, cmap.mapCharCode(0x61));
	}

	/** A count with the top bit set is a large count, not a negative one that reads as an empty table. */
	@Test
	public void aGroupCountIsUnsigned() throws Exception {
		for (final int format : new int[] { 12, 13 }) {
			final var buff = new ByteArrayOutputStream();
			final var out = longHeader(buff);
			out.writeInt(0x80000001); // nGroups
			out.writeInt(0x41);
			out.writeInt(0x41);
			out.writeInt(2);
			assertThrows(IOException.class, () -> this.parse(format, 16, buff), "format " + format);
		}
	}
}
