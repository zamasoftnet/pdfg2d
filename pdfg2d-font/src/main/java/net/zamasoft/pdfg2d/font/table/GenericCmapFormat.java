/*

 Copyright 2001  The Apache Software Foundation 

 Licensed under the Apache License, Version 2.0 (the "License");
 you may not use this file except in compliance with the License.
 You may obtain a copy of the License at

 http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.

 */
package net.zamasoft.pdfg2d.font.table;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.Serializable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Compressed range representation of the character-code-to-GID mapping (replaced expansion
 * of all characters into a HashMap on 2026-08-01).
 *
 * <p>
 * Previously, every format expanded into a {@code HashMap<Integer, Integer>} with one entry
 * per character, retaining several MB for one CJK font and about 350 MB at startup
 * with 290 fonts (measured). Compressing into ranges like cmap format 12/13
 * (start code, end code, base GID, constant-GID flag) reduces this to a few KB per font,
 * and lookup ({@link #mapCharCode}) uses binary search without boxing.
 * </p>
 *
 * @param starts   first character code of each range (ascending)
 * @param ends     last character code of each range (inclusive)
 * @param gids     base GID of each range
 * @param constant if true, all codes in the range map to the same GID (format 13 many-to-one);
 *                 if false, GIDs increase by 1 along with the codes
 * @since 1.0
 * @author <a href="mailto:david@steadystate.co.uk">David Schweinsberg</a>
 */
public record GenericCmapFormat(int[] starts, int[] ends, int[] gids, boolean[] constant)
		implements CmapFormat, Serializable {
	private static final Logger LOG = Logger.getLogger(GenericCmapFormat.class.getName());
	private static final long serialVersionUID = 1L;

	protected static final long LEAD_OFFSET = 0xD800 - (0x10000 >> 10);
	protected static final long SURROGATE_OFFSET = 0x10000 - (0xD800 << 10) - 0xDC00;

	/**
	 * This will read the required data from the stream.
	 *
	 * @param format    the CMAP this encoding belongs to.
	 * @param numGlyphs number of glyphs.
	 * @param data      The stream to read the data from.
	 * @return a new GenericCmapFormat
	 * @throws IOException If there is an error reading the data.
	 */
	public static GenericCmapFormat read(int format, int numGlyphs, RandomAccessFile data) throws IOException {
		if (format < 8) {
			data.readUnsignedShort();
			data.readUnsignedShort();
		} else if (format < 14) {
			// read an other UnsignedShort to read a Fixed32
			data.readUnsignedShort();
			data.readInt();
			data.readInt();
		}
		Map<Integer, Integer> characterCodeToGlyphId = switch (format) {
			case 0 -> processSubtype0(data, numGlyphs);
			case 2 -> processSubtype2(data, numGlyphs);
			case 4 -> processSubtype4(data, numGlyphs);
			case 6 -> processSubtype6(data, numGlyphs);
			case 8 -> processSubtype8(data, numGlyphs);
			case 10 -> processSubtype10(data, numGlyphs);
			case 12 -> processSubtype12(data, numGlyphs);
			case 13 -> processSubtype13(data, numGlyphs);
			default -> throw new IOException("Unknown cmap format:" + format);
		};
		return compress(characterCodeToGlyphId);
	}

	/**
	 * Converts the mapping built during parsing to compressed ranges (discards the parsing Map
	 * here; retains only range arrays).
	 */
	private static GenericCmapFormat compress(final Map<Integer, Integer> characterCodeToGlyphId) {
		final long[] pairs = new long[characterCodeToGlyphId.size()];
		int n = 0;
		for (final Entry<Integer, Integer> e : characterCodeToGlyphId.entrySet()) {
			pairs[n++] = ((long) e.getKey() << 16) | (e.getValue() & 0xFFFFL);
		}
		Arrays.sort(pairs);
		int rangeCount = 0;
		final int[] starts = new int[n], ends = new int[n], gids = new int[n];
		final boolean[] constant = new boolean[n];
		for (int i = 0; i < n; ++i) {
			final int code = (int) (pairs[i] >>> 16);
			final int gid = (int) (pairs[i] & 0xFFFFL);
			if (rangeCount > 0 && code == ends[rangeCount - 1] + 1) {
				final int k = rangeCount - 1;
				final int length = ends[k] - starts[k] + 1;
				if (length == 1 && gid == gids[k]) {
					// The second point determines constant-GID mode.
					constant[k] = true;
					ends[k] = code;
					continue;
				}
				if (constant[k] ? gid == gids[k] : gid == gids[k] + length) {
					ends[k] = code;
					continue;
				}
			}
			starts[rangeCount] = code;
			ends[rangeCount] = code;
			gids[rangeCount] = gid;
			constant[rangeCount] = false;
			++rangeCount;
		}
		return new GenericCmapFormat(Arrays.copyOf(starts, rangeCount), Arrays.copyOf(ends, rangeCount),
				Arrays.copyOf(gids, rangeCount), Arrays.copyOf(constant, rangeCount));
	}

	/**
	 * Maps a character to a glyph, for every format. A glyph id that the font does not have ({@code numGlyphs} and
	 * above) is not a mapping: the character has no glyph in this font, and the other characters keep theirs.
	 * 2026-12-24: such an id ended the reading of the whole table, in formats 2, 8, 12 and 13 with an
	 * {@link ArrayIndexOutOfBoundsException} that {@code OpenTypeFont.getTable} does not catch, or (formats 0, 4
	 * and 6) was handed to the callers as a glyph of the font.
	 *
	 * @param glyphId the glyph id as the table gives it, never negative (the 32 bit fields are read unsigned)
	 * @return whether the font has the glyph
	 */
	private static boolean map(final Map<Integer, Integer> characterCodeToGlyphId, final int characterCode,
			final long glyphId, final int numGlyphs) {
		if (glyphId >= numGlyphs) {
			return false;
		}
		characterCodeToGlyphId.put(characterCode, (int) glyphId);
		return true;
	}

	/**
	 * Reads a 32 bit field of formats 8 to 13. These fields are unsigned: read as signed, a damaged high value became
	 * a negative count or glyph id, which the checks for too large a value let through.
	 */
	private static long readUnsignedInt(final RandomAccessFile raf) throws IOException {
		return raf.readInt() & 0xFFFFFFFFL;
	}

	private static int[] readUnsignedByteArray(RandomAccessFile raf, int length) throws IOException {
		int[] array = new int[length];
		for (int i = 0; i < length; i++) {
			array[i] = raf.read();
		}
		return array;
	}

	private static int[] readUnsignedShortArray(RandomAccessFile raf, int length) throws IOException {
		int[] array = new int[length];
		for (int i = 0; i < length; i++) {
			array[i] = raf.readUnsignedShort();
		}
		return array;
	}

	/**
	 * Reads a format 8 subtable.
	 * 
	 * @param raf       the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype8(RandomAccessFile raf, int numGlyphs) throws IOException {
		// --- is32 is a 65536 BITS array ( = 8192 BYTES)
		int[] is32 = readUnsignedByteArray(raf, 8192);
		long nbGroups = readUnsignedInt(raf);
		// --- nbGroups shouldn't be greater than 65536
		if (nbGroups > 65536) {
			throw new IOException("CMap ( Subtype8 ) is invalid");
		}
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(numGlyphs);
		// -- Read all sub header
		for (long i = 0; i < nbGroups; ++i) {
			long firstCode = readUnsignedInt(raf);
			long endCode = readUnsignedInt(raf);
			long startGlyph = readUnsignedInt(raf);
			// -- process simple validation
			if (firstCode > endCode || 0 > firstCode) {
				throw new IOException("Range invalid");
			}
			for (long j = firstCode; j <= endCode; ++j) {
				// -- Convert the Character code in decimal; is32 has one bit for each 16 bit value
				if (j / 8 >= is32.length) {
					throw new IOException("[Sub Format 8] Invalid Character code");
				}
				int currentCharCode;
				if ((is32[(int) j / 8] & (1 << ((int) j % 8))) == 0) {
					currentCharCode = (int) j;
				} else {
					// the character code uses a 32bits format
					// convert it in decimal : see http://www.unicode.org/faq//utf_bom.html#utf16-4
					long lead = LEAD_OFFSET + (j >> 10);
					long trail = 0xDC00 + (j & 0x3FF);
					long codepoint = (lead << 10) + trail + SURROGATE_OFFSET;
					if (codepoint > Integer.MAX_VALUE) {
						throw new IOException("[Sub Format 8] Invalid Character code");
					}
					currentCharCode = (int) codepoint;
				}
				if (!map(characterCodeToGlyphId, currentCharCode, startGlyph + (j - firstCode), numGlyphs)) {
					// The glyph ids of a group rise with the characters: the rest of the group has no glyph either
					break;
				}
			}
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Reads a format 10 subtable.
	 * 
	 * @param data      the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype10(RandomAccessFile data, int numGlyphs) throws IOException {
		long startCode = readUnsignedInt(data);
		long numChars = readUnsignedInt(data);
		if (numChars > Integer.MAX_VALUE) {
			throw new IOException("Invalid number of Characters");
		}
		if (startCode < 0 || startCode > 0x0010FFFF || (startCode + numChars) > 0x0010FFFF
				|| ((startCode + numChars) >= 0x0000D800 && (startCode + numChars) <= 0x0000DFFF)) {
			throw new IOException("Invalid Characters codes");
		}
		// Format 10 is a trivial dense mapping: glyphIdArray[i] maps the
		// character (startCode + i). It is rare in practice (used by some Apple
		// fonts for a contiguous supplementary-plane range).
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>((int) numChars);
		for (int i = 0; i < numChars; ++i) {
			int glyphIndex = data.readUnsignedShort();
			int charCode = (int) (startCode + i);
			map(characterCodeToGlyphId, charCode, glyphIndex, numGlyphs);
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Reads a format 12 subtable.
	 * 
	 * @param data      the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype12(RandomAccessFile data, int numGlyphs) throws IOException {
		long nbGroups = readUnsignedInt(data);
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(numGlyphs);
		for (long i = 0; i < nbGroups; ++i) {
			long firstCode = readUnsignedInt(data);
			long endCode = readUnsignedInt(data);
			long startGlyph = readUnsignedInt(data);
			if (firstCode < 0 || firstCode > 0x0010FFFF || firstCode >= 0x0000D800 && firstCode <= 0x0000DFFF) {
				throw new IOException("Invalid characters codes");
			}
			if (endCode > 0 && endCode < firstCode || endCode > 0x0010FFFF
					|| endCode >= 0x0000D800 && endCode <= 0x0000DFFF) {
				throw new IOException("Invalid characters codes");
			}
			for (long j = 0; j <= endCode - firstCode; ++j) {
				if (firstCode + j > 0x10FFFF) {
					LOG.log(Level.WARNING, "Format 12 cmap contains character beyond UCS-4");
				}
				if (!map(characterCodeToGlyphId, (int) (firstCode + j), startGlyph + j, numGlyphs)) {
					// The glyph ids of a group rise with the characters: the rest of the group has no glyph either
					break;
				}
			}
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Reads a format 13 subtable.
	 * 
	 * @param data      the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype13(RandomAccessFile data, int numGlyphs) throws IOException {
		long nbGroups = readUnsignedInt(data);
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(numGlyphs);
		for (long i = 0; i < nbGroups; ++i) {
			long firstCode = readUnsignedInt(data);
			long endCode = readUnsignedInt(data);
			long glyphId = readUnsignedInt(data);
			if (firstCode < 0 || firstCode > 0x0010FFFF || (firstCode >= 0x0000D800 && firstCode <= 0x0000DFFF)) {
				throw new IOException("Invalid Characters codes");
			}
			if ((endCode > 0 && endCode < firstCode) || endCode > 0x0010FFFF
					|| (endCode >= 0x0000D800 && endCode <= 0x0000DFFF)) {
				throw new IOException("Invalid Characters codes");
			}
			for (long j = 0; j <= endCode - firstCode; ++j) {
				if (firstCode + j > Integer.MAX_VALUE) {
					throw new IOException("Character Code greater than Integer.MAX_VALUE");
				}
				if (firstCode + j > 0x10FFFF) {
					LOG.log(Level.WARNING, "Format 13 cmap contains character beyond UCS-4");
				}
				if (!map(characterCodeToGlyphId, (int) (firstCode + j), glyphId, numGlyphs)) {
					// One glyph for the whole group
					break;
				}
			}
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Reads a format 6 subtable.
	 * 
	 * @param data      the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype6(RandomAccessFile data, int numGlyphs) throws IOException {
		int firstCode = data.readUnsignedShort();
		int entryCount = data.readUnsignedShort();
		// skip emtpy tables
		if (entryCount == 0) {
			return new HashMap<>();
		}
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(numGlyphs);
		int[] glyphIdArray = readUnsignedShortArray(data, entryCount);
		for (int i = 0; i < entryCount; i++) {
			map(characterCodeToGlyphId, firstCode + i, glyphIdArray[i], numGlyphs);
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Reads a format 4 subtable.
	 * 
	 * @param raf       the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype4(RandomAccessFile raf, int numGlyphs) throws IOException {
		int segCountX2 = raf.readUnsignedShort();
		int segCount = segCountX2 / 2;
		raf.readUnsignedShort();
		raf.readUnsignedShort();
		raf.readUnsignedShort();
		int[] endCount = readUnsignedShortArray(raf, segCount);
		raf.readUnsignedShort();
		int[] startCount = readUnsignedShortArray(raf, segCount);
		int[] idDelta = readUnsignedShortArray(raf, segCount);
		int[] idRangeOffset = readUnsignedShortArray(raf, segCount);
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(numGlyphs);
		long currentPosition = raf.getFilePointer();
		for (int i = 0; i < segCount; i++) {
			int start = startCount[i];
			int end = endCount[i];
			int delta = idDelta[i];
			int rangeOffset = idRangeOffset[i];
			if (start != 65535 && end != 65535) {
				for (int j = start; j <= end; j++) {
					if (rangeOffset == 0) {
						int glyphid = (j + delta) & 0xFFFF;
						map(characterCodeToGlyphId, j, glyphid, numGlyphs);
					} else {
						// idRangeOffset is defined relative to its own slot in
						// the idRangeOffset array. currentPosition is the end
						// of that array, so the slot address is
						// currentPosition - (segCount - i) * 2, and the glyph
						// index lives rangeOffset + (j - start) * 2 bytes
						// beyond the slot — folded into one expression here.
						long glyphOffset = currentPosition + ((rangeOffset / 2) + (j - start) + (i - segCount)) * 2;
						raf.seek(glyphOffset);
						int glyphIndex = raf.readUnsignedShort();
						if (glyphIndex != 0) {
							// 2026-12-24: several characters may share a glyph (U+00A0 and U+0020, U+2010 and U+002D).
							// Only the first of them got it here, and only in this branch: the others had no glyph in
							// the font, so they were drawn in the next font of the list.
							glyphIndex = (glyphIndex + delta) & 0xFFFF;
							map(characterCodeToGlyphId, j, glyphIndex, numGlyphs);
						}
					}
				}
			}
		}
		if (characterCodeToGlyphId.isEmpty()) {
			LOG.log(Level.WARNING, "cmap format 4 subtable is empty");
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Read a format 2 subtable.
	 * 
	 * @param data      the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype2(RandomAccessFile data, int numGlyphs) throws IOException {
		int[] subHeaderKeys = new int[256];
		// ---- keep the Max Index of the SubHeader array to know its length
		int maxSubHeaderIndex = 0;
		for (int i = 0; i < 256; i++) {
			subHeaderKeys[i] = data.readUnsignedShort();
			maxSubHeaderIndex = Math.max(maxSubHeaderIndex, subHeaderKeys[i] / 8);
		}
		// ---- Read all SubHeaders to avoid useless seek on DataSource
		SubHeader[] subHeaders = new SubHeader[maxSubHeaderIndex + 1];
		for (int i = 0; i <= maxSubHeaderIndex; ++i) {
			int firstCode = data.readUnsignedShort();
			int entryCount = data.readUnsignedShort();
			short idDelta = data.readShort();
			int idRangeOffset = data.readUnsignedShort() - (maxSubHeaderIndex + 1 - i - 1) * 8 - 2;
			subHeaders[i] = new SubHeader(firstCode, entryCount, idDelta, idRangeOffset);
		}
		long startGlyphIndexOffset = data.getFilePointer();
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(numGlyphs);
		for (int i = 0; i <= maxSubHeaderIndex; ++i) {
			final SubHeader sh = subHeaders[i];
			final int firstCode = sh.firstCode();
			final int idRangeOffset = sh.idRangeOffset();
			final int idDelta = sh.idDelta();
			final int entryCount = sh.entryCount();
			data.seek(startGlyphIndexOffset + idRangeOffset);
			for (int j = 0; j < entryCount; ++j) {
				// ---- compute the Character Code
				int charCode = i;
				charCode = (charCode << 8) + (firstCode + j);
				// ---- Go to the CharacterCOde position in the Sub Array
				// of the glyphIndexArray
				// glyphIndexArray contains Unsigned Short so add (j * 2) bytes
				// at the index position
				int p = data.readUnsignedShort();
				// ---- compute the glyphIndex
				if (p > 0) {
					// modulo 65536: a negative sum wraps
					p = (p + idDelta) & 0xFFFF;
				}

				map(characterCodeToGlyphId, charCode, p, numGlyphs);
			}
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Initialize the CMapEntry when it is a subtype 0.
	 * 
	 * @param data      the data stream of the to be parsed ttf font
	 * @param numGlyphs number of glyphs to be read
	 * @return the glyph id of each character code
	 * @throws IOException If there is an error parsing the true type font.
	 */
	private static Map<Integer, Integer> processSubtype0(RandomAccessFile data, int numGlyphs) throws IOException {
		byte[] glyphMapping = new byte[256];
		data.readFully(glyphMapping);
		Map<Integer, Integer> characterCodeToGlyphId = new HashMap<Integer, Integer>(glyphMapping.length);
		for (int i = 0; i < glyphMapping.length; i++) {
			int glyphIndex = (glyphMapping[i] + 256) % 256;
			map(characterCodeToGlyphId, i, glyphIndex, numGlyphs);
		}
		return characterCodeToGlyphId;
	}

	/**
	 * Returns the GlyphId linked with the given character code.
	 *
	 * @param characterCode the given character code to be mapped
	 * @return glyphId the corresponding glyph id for the given character code
	 */
	@Override
	public int mapCharCode(int characterCode) {
		// Binary-search for the last range whose start is at most characterCode.
		int low = 0, high = this.starts.length - 1;
		while (low <= high) {
			final int mid = (low + high) >>> 1;
			if (this.starts[mid] <= characterCode) {
				low = mid + 1;
			} else {
				high = mid - 1;
			}
		}
		final int k = low - 1;
		if (k < 0 || characterCode > this.ends[k]) {
			return 0;
		}
		return this.constant[k] ? this.gids[k] : this.gids[k] + (characterCode - this.starts[k]);
	}

	/**
	 * Returns the character code for the given GID, or null if there is none.
	 * If multiple codes map to the same GID, returns the smallest code (the old implementation
	 * varied by format, returning the first or last in insertion order).
	 *
	 * @param gid glyph id
	 * @return character code
	 */
	public Integer getCharacterCode(int gid) {
		for (int k = 0; k < this.starts.length; ++k) {
			if (this.constant[k]) {
				if (gid == this.gids[k]) {
					return this.starts[k];
				}
				continue;
			}
			final int offset = gid - this.gids[k];
			if (offset >= 0 && offset <= this.ends[k] - this.starts[k]) {
				return this.starts[k] + offset;
			}
		}
		return null;
	}

	/**
	 * Record used to manage CMap - Format 2 SubHeader.
	 * 
	 * @param firstCode     first character code
	 * @param entryCount    number of entries
	 * @param idDelta       used to compute the GlyphIndex
	 * @param idRangeOffset number of bytes to skip to reach the firstCode
	 */
	private record SubHeader(int firstCode, int entryCount, short idDelta, int idRangeOffset) {
	}
}
