package net.zamasoft.pdfg2d.font;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.zamasoft.pdfg2d.font.table.CmapFormat;
import net.zamasoft.pdfg2d.font.table.CmapTable;
import net.zamasoft.pdfg2d.font.table.GlyfTable;
import net.zamasoft.pdfg2d.font.table.Table;
import net.zamasoft.pdfg2d.font.truetype.GlyfDescript;

/**
 * 2026-12-07, round 19, epa-offices-organization-chart: the supplied Arabic
 * font became missing-glyph boxes because its overlap bitmap shifted all streams.
 */
public class Woff2OverlapTest {

	@Test
	public void epaArabicFontRetainsOutlinesAndOverlap() throws Exception {
		final File file = new File("src/test/resources/data/noto-sans-arabic-subset-overlap.woff2");
		assertTrue(file.isFile(), "The EPA regression fixture must be installed, not skipped");
		assertEquals("355b26250b81b5693efc783699c51621d18f5794e32411f734ed3ee57acdecdb",
				sha256(Files.readAllBytes(file.toPath())));
		try (FontFile fontFile = new FontFile(file); OpenTypeFont font = fontFile.getFont()) {
			assertEquals(72, font.getNumGlyphs());
			final CmapTable cmapTable = (CmapTable) font.getTable(Table.CMAP);
			assertNotNull(cmapTable);
			final CmapFormat cmap = cmapTable.getCmapFormat(Table.PLATFORM_MICROSOFT, (short) 1);
			assertNotNull(cmap);
			for (final char c : "\u0645\u062f\u0631\u0633\u0629".toCharArray()) {
				final int gid = cmap.mapCharCode(c);
				assertTrue(gid > 0, "Arabic character must map to a real glyph: " + (int) c);
				final Glyph glyph = font.getGlyph(gid);
				assertNotNull(glyph);
				assertFalse(glyph.isBlank(), "Arabic character must have a drawable outline: " + (int) c);
			}

			final GlyfTable glyf = (GlyfTable) font.getTable(Table.GLYF);
			assertNotNull(glyf);
			final byte[] bitmap = { 0x78, 0x0f, 0, 0, 0x3f, (byte) 0xfe, 0x07, (byte) 0xe0, 0x01 };
			final ByteArrayOutputStream outlines = new ByteArrayOutputStream();
			final DataOutputStream out = new DataOutputStream(outlines);
			int empty = 0, simple = 0, composite = 0, marked = 0;
			for (int gid = 0; gid < 72; ++gid) {
				if (glyf.loca().getOffset(gid) == glyf.loca().getOffset(gid + 1)) {
					++empty;
					continue;
				}
				final GlyfDescript description = glyf.getDescription(gid);
				assertNotNull(description, "glyph " + gid);
				final int contours = description.getNumberOfContours();
				if (contours < 0) {
					++composite;
					continue;
				}
				++simple;
				assertTrue(description.getPointCount() > 0);
				final boolean overlap = (bitmap[gid >> 3] & (0x80 >> (gid & 7))) != 0;
				if (overlap) {
					++marked;
				}
				out.writeShort(gid);
				out.writeShort(contours);
				for (int i = 0; i < contours; ++i) {
					out.writeShort(description.getEndPtOfContours(i));
				}
				out.writeInt(description.getPointCount());
				for (int i = 0; i < description.getPointCount(); ++i) {
					assertEquals(i == 0 && overlap ? 0x40 : 0, description.getFlags(i) & 0x40,
							"OVERLAP_SIMPLE: glyph " + gid + ", point " + i);
					out.writeShort(description.getXCoordinate(i));
					out.writeShort(description.getYCoordinate(i));
					out.writeByte(description.getFlags(i) & 1);
				}
			}
			assertEquals(1, empty);
			assertEquals(28, simple);
			assertEquals(43, composite);
			assertEquals(28, marked);
			out.flush();
			// 2026-12-07, round 19, epa-offices-organization-chart: freeze the independent
			// TTF control's simple outlines, not output from the decoder being tested.
			assertEquals("1e86928c2c6c8f2de7a8cdb4c1c31ceb710abfb3ef18afc01dc6cefbc7013974",
					sha256(outlines.toByteArray()));
		}
	}

	@Test
	public void bitmapUsesGlyphBitsAndCeilingByteCount(@TempDir final Path dir) throws Exception {
		final byte[] bitmap = { (byte) 0x80, (byte) 0x80 };
		final byte[] sfnt = decode(dir, transformedGlyf(1, bitmap));
		assertArrayEquals(expectedGlyf(true), table(sfnt, "glyf"));
		final ByteBuffer loca = ByteBuffer.wrap(table(sfnt, "loca"));
		for (int gid = 0; gid <= 9; ++gid) {
			assertEquals(gid * 32, loca.getInt());
		}
		assertEquals(1, ByteBuffer.wrap(table(sfnt, "head")).getShort(50));
	}

	@Test
	public void noBitmapKeepsOrdinaryPointFlags(@TempDir final Path dir) throws Exception {
		assertArrayEquals(expectedGlyf(false), table(decode(dir, transformedGlyf(0, new byte[0])), "glyf"));
	}

	@Test
	public void missingBitmapBytesAreRejected(@TempDir final Path dir) throws Exception {
		for (final int length : new int[] { 0, 1 }) {
			assertRejected(dir, transformedGlyf(1, new byte[length]));
		}
	}

	@Test
	public void streamCannotBorrowBytesFromItsNeighbour(@TempDir final Path dir) throws Exception {
		final byte[] glyf = transformedGlyf(0, new byte[0]);
		// Shift one byte from nPoints to flag without changing the total table length.
		ByteBuffer.wrap(glyf).putInt(12, 8).putInt(16, 28);
		assertRejected(dir, glyf);
	}

	@Test
	public void invalidStreamSizesAreRejectedAsIoExceptions(@TempDir final Path dir) throws Exception {
		for (final int size : new int[] { -1, Integer.MAX_VALUE }) {
			final byte[] glyf = transformedGlyf(0, new byte[0]);
			ByteBuffer.wrap(glyf).putInt(8, size);
			assertRejected(dir, glyf);
		}
		final byte[] glyf = transformedGlyf(0, new byte[0]);
		ByteBuffer.wrap(glyf).putInt(28, 3).putInt(32, 18); // Bbox bitmap needs four bytes.
		assertRejected(dir, glyf);
	}

	/** Nine identical simple glyphs; only glyph zero has an explicit bbox. */
	private static byte[] transformedGlyf(final int optionFlags, final byte[] bitmap) throws IOException {
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		final DataOutputStream out = new DataOutputStream(bytes);
		out.writeShort(0);
		out.writeShort(optionFlags);
		out.writeShort(9);
		out.writeShort(0);
		for (final int size : new int[] { 18, 9, 27, 36, 0, 12, 9 }) {
			out.writeInt(size);
		}
		for (int gid = 0; gid < 9; ++gid) {
			out.writeShort(1);
		}
		for (int gid = 0; gid < 9; ++gid) {
			out.writeByte(3);
		}
		for (int gid = 0; gid < 9; ++gid) {
			out.write(new byte[] { 0, 11, (byte) 0x81 });
		}
		for (int gid = 0; gid < 9; ++gid) {
			out.write(new byte[] { 0, 10, 20, 1 }); // (0,0), (10,0), off-curve (10,20); one instruction.
		}
		out.writeInt(0x80000000);
		out.writeShort(0);
		out.writeShort(0);
		out.writeShort(10);
		out.writeShort(20);
		out.write(new byte[9]); // Instruction stream precedes the overlap bitmap.
		out.write(bitmap);
		out.flush();
		return bytes.toByteArray();
	}

	/** Expected TrueType bytes, independent of the transformed stream encoding. */
	private static byte[] expectedGlyf(final boolean overlap) throws IOException {
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		final DataOutputStream out = new DataOutputStream(bytes);
		for (int gid = 0; gid < 9; ++gid) {
			out.writeShort(1);
			out.writeShort(0);
			out.writeShort(0);
			out.writeShort(10);
			out.writeShort(20);
			out.writeShort(2);
			out.writeShort(1);
			out.writeByte(0);
			out.writeByte(overlap && (gid == 0 || gid == 8) ? 0x41 : 0x01);
			out.writeByte(1);
			out.writeByte(0);
			for (final int delta : new int[] { 0, 10, 0, 0, 0, 20 }) {
				out.writeShort(delta);
			}
			out.writeShort(0); // Pad each 30-byte glyph to four bytes.
		}
		out.flush();
		return bytes.toByteArray();
	}

	private static byte[] decode(final Path dir, final byte[] glyf) throws IOException {
		final File file = Files.write(dir.resolve("overlap.woff2"), woff2(glyf)).toFile();
		try (FontFile fontFile = new FontFile(file)) {
			return Files.readAllBytes(fontFile.getSfntFile().toPath());
		}
	}

	private static void assertRejected(final Path dir, final byte[] glyf) {
		assertThrows(IOException.class, () -> decode(dir, glyf));
	}

	/** Wraps the transformed table as in Woff2LimitsTest; no Brotli encoder is needed. */
	private static byte[] woff2(final byte[] glyf) throws IOException {
		final ByteArrayOutputStream directory = new ByteArrayOutputStream();
		directory.write(10);
		base128(directory, 288);
		base128(directory, glyf.length);
		directory.write(11);
		base128(directory, 20);
		base128(directory, 0);
		directory.write(1); // head, untransformed
		base128(directory, 54);
		final byte[] plain = Arrays.copyOf(glyf, glyf.length + 54);
		ByteBuffer.wrap(plain).putInt(glyf.length, 0x00010000).putInt(glyf.length + 12, 0x5f0f3cf5);
		final ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		final int blockHeader = ((plain.length - 1) << 4) | (1 << 20);
		compressed.write(blockHeader);
		compressed.write(blockHeader >> 8);
		compressed.write(blockHeader >> 16);
		compressed.write(plain);
		compressed.write(0x03);
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		final DataOutputStream out = new DataOutputStream(bytes);
		out.writeInt(0x774f4632);
		out.writeInt(0x00010000);
		out.writeInt(48 + directory.size() + compressed.size());
		out.writeShort(3);
		out.writeShort(0);
		out.writeInt(12 + 3 * 16 + 288 + 20 + 56);
		out.writeInt(compressed.size());
		out.writeShort(1);
		out.writeShort(0);
		for (int i = 0; i < 5; ++i) {
			out.writeInt(0);
		}
		directory.writeTo(out);
		compressed.writeTo(out);
		out.flush();
		return bytes.toByteArray();
	}

	private static void base128(final ByteArrayOutputStream out, final int value) {
		boolean started = false;
		for (int shift = 28; shift >= 0; shift -= 7) {
			final int digit = (value >> shift) & 0x7f;
			if (digit != 0 || started || shift == 0) {
				out.write(shift == 0 ? digit : digit | 0x80);
				started = true;
			}
		}
	}

	private static byte[] table(final byte[] sfnt, final String tag) {
		final ByteBuffer in = ByteBuffer.wrap(sfnt);
		final int count = in.getShort(4) & 0xffff;
		for (int i = 0; i < count; ++i) {
			final int pos = 12 + i * 16;
			if (tag.equals(new String(sfnt, pos, 4, StandardCharsets.ISO_8859_1))) {
				final int start = in.getInt(pos + 8);
				return Arrays.copyOfRange(sfnt, start, start + in.getInt(pos + 12));
			}
		}
		throw new AssertionError("Missing sfnt table: " + tag);
	}

	private static String sha256(final byte[] bytes) throws Exception {
		final StringBuilder text = new StringBuilder();
		for (final byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
			text.append(String.format("%02x", b & 0xff));
		}
		return text.toString();
	}
}
