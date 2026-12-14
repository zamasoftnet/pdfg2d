package net.zamasoft.pdfg2d.font.otf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.table.NameRecord;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.font.table.NameTable;
import net.zamasoft.pdfg2d.font.table.Table;

public class OpenTypeFontSourceNameTest {
	private static NameRecord name(final short platformId, final short encodingId, final String value) {
		return new NameRecord(platformId, encodingId, (short) 0, Table.NAME_POSTSCRIPT_NAME, (short) 0, (short) 0,
				value);
	}

	private static NameRecord record(final short nameId, final String value) {
		return new NameRecord(Table.PLATFORM_MICROSOFT, Table.ENCODING_UCS2, (short) 0x409, nameId, (short) 0,
				(short) 0, value);
	}

	// A web font without a PostScript name is named after its other names, not thrown away (2026-12-07, the text face
	// of aeon.co)
	@Test
	public void aFontWithoutAPostScriptNameIsNamedAfterItsFullName() {
		final var table = new NameTable(new NameRecord[] { record(Table.NAME_FONT_FAMILY_NAME, "Atlas Grotesk"),
				record(Table.NAME_FONT_SUBFAMILY_NAME, "Regular"),
				record(Table.NAME_FULL_FONT_NAME, "Atlas Grotesk Regular (web)") });

		assertNull(OpenTypeFontSource.selectPostScriptName(table));
		assertEquals("AtlasGroteskRegularweb", OpenTypeFontSource.derivePostScriptName(table, 0));
	}

	// no-postscript-name.ttf is made from nothing by fontTools (copperpdf4 tmp/codex-work/webfont/s1/make-nopsname-font.py):
	// its name table has the family, subfamily and full name only
	@Test
	public void aFontFileWithoutAPostScriptNameIsRead() throws Exception {
		final var source = new OpenTypeFontSource(new File("src/test/resources/no-postscript-name.ttf"), 0,
				Direction.LTR);

		assertEquals("NoPSNameRegular", source.getFontName());
		assertTrue(source.canDisplay('A'));
		OpenTypeFontSource.release(source.getFile());
	}

	// The PostScript name written into the PDF is the derived one too, not none (2026-12-14)
	@Test
	public void aFontFileWithoutAPostScriptNameIsEmbeddedUnderItsDerivedName() throws Exception {
		final var source = new OpenTypeFontSource(new File("src/test/resources/no-postscript-name.ttf"), 0,
				Direction.LTR);

		assertEquals("NoPSNameRegular", source.getPostScriptName());
		OpenTypeFontSource.release(source.getFile());
	}

	// A name table that cannot be read leaves the font its derived name, and writing the PDF does not stop on it
	// (2026-12-14, measured round 51: a web font on underdogsports.com had a name record past the end of the file)
	@Test
	public void aFontWhoseNameTableCannotBeReadIsEmbeddedUnderItsDerivedName() throws Exception {
		final byte[] font = java.nio.file.Files.readAllBytes(new File("src/test/resources/no-postscript-name.ttf").toPath());
		final var buffer = java.nio.ByteBuffer.wrap(font);
		int name = -1;
		for (int i = 0; i < (buffer.getShort(4) & 0xFFFF); ++i) {
			if (buffer.getInt(12 + 16 * i) == 0x6E616D65) {
				name = buffer.getInt(12 + 16 * i + 8);
			}
		}
		assertTrue(name > 0);
		// the first record's string lies past the end of the file
		buffer.putShort(name + 6 + 10, (short) 0xFFFF);
		final File file = File.createTempFile("broken-name-table", ".ttf");
		file.deleteOnExit();
		java.nio.file.Files.write(file.toPath(), font);
		final var source = new OpenTypeFontSource(file, 0, Direction.LTR);

		assertTrue(source.getFontName().startsWith("Font-"));
		assertEquals(source.getFontName(), source.getPostScriptName());
		OpenTypeFontSource.release(source.getFile());
	}

	@Test
	public void withoutAFullNameTheFamilyAndSubfamilyAreJoined() {
		final var table = new NameTable(new NameRecord[] { record(Table.NAME_FONT_FAMILY_NAME, "Atlas Grotesk"),
				record(Table.NAME_FONT_SUBFAMILY_NAME, "Regular") });

		assertEquals("AtlasGrotesk-Regular", OpenTypeFontSource.derivePostScriptName(table, 0));
	}

	@Test
	public void aRecordWithNothingAsciiIsSkippedAndTheChecksumIsTheLastResort() {
		final var localized = new NameTable(new NameRecord[] { record(Table.NAME_FULL_FONT_NAME, "고딕"),
				record(Table.NAME_FULL_FONT_NAME, "Gothic A1"), record(Table.NAME_FONT_FAMILY_NAME, "고딕") });
		assertEquals("GothicA1", OpenTypeFontSource.derivePostScriptName(localized, 0));

		final var none = new NameTable(new NameRecord[] { record(Table.NAME_FONT_FAMILY_NAME, "고딕") });
		assertEquals("Font-FFFFFFFE", OpenTypeFontSource.derivePostScriptName(none, -2));
		assertEquals("Font-0012ABCD", OpenTypeFontSource.derivePostScriptName(null, 0x12ABCD));
	}

	@Test
	public void aDerivedNameIsAtMost63Characters() {
		final var table = new NameTable(new NameRecord[] { record(Table.NAME_FULL_FONT_NAME, "A".repeat(80)) });

		assertEquals("A".repeat(63), OpenTypeFontSource.derivePostScriptName(table, 0));
	}

	@Test
	public void asciiPostScriptNameWinsOverLocalizedRecord() {
		final var table = new NameTable(new NameRecord[] {
				name(Table.PLATFORM_MACINTOSH, Table.ENCODING_ROMAN, "GothicA1-Regular"),
				name(Table.PLATFORM_MICROSOFT, Table.ENCODING_UCS2, "고딕A1-Regular") });

		assertEquals("GothicA1-Regular", OpenTypeFontSource.selectPostScriptName(table));
	}

	@Test
	public void decodedWindowsNameIsTheFallbackWhenNoAsciiNameExists() {
		final var table = new NameTable(new NameRecord[] {
				name(Table.PLATFORM_MACINTOSH, Table.ENCODING_KOREAN, "\ufffd\ufffdA1-Regular"),
				name(Table.PLATFORM_MICROSOFT, Table.ENCODING_UCS2, "고딕A1-Regular") });

		assertEquals("고딕A1-Regular", OpenTypeFontSource.selectPostScriptName(table));
	}
}
