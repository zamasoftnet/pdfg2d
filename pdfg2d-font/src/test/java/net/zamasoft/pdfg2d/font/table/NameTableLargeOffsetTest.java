package net.zamasoft.pdfg2d.font.table;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The offsets and lengths of a name table are uint16 (2026-12-14, measured round 51 of COPPER 4, underdogsports.com:
 * a web font whose strings lay past 32 KB of the storage was read with a negative seek, the name table was dropped,
 * and writing the PDF stopped on the missing PostScript name).
 */
public class NameTableLargeOffsetTest {

	@Test
	public void aStringPast32KBIsRead() throws IOException {
		final byte[] name = "Big-Regular".getBytes(StandardCharsets.UTF_16BE);
		final int storage = 6 + 12;
		final int offset = 40000;
		final ByteBuffer table = ByteBuffer.allocate(storage + offset + name.length);
		table.putShort((short) 0); // format
		table.putShort((short) 1); // count
		table.putShort((short) storage);
		table.putShort(Table.PLATFORM_MICROSOFT).putShort(Table.ENCODING_UCS2).putShort((short) 0x409)
				.putShort(Table.NAME_POSTSCRIPT_NAME).putShort((short) name.length).putShort((short) offset);
		table.position(storage + offset);
		table.put(name);
		final Path file = Files.createTempFile("name-past-32k", ".bin");
		try {
			Files.write(file, table.array());
			try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
				final NameTable names = new NameTable(new DirectoryEntry(0x6E616D65, 0, 0, table.capacity()), raf);
				assertEquals("Big-Regular", names.getRecord(Table.NAME_POSTSCRIPT_NAME));
			}
		} finally {
			Files.deleteIfExists(file);
		}
	}
}
