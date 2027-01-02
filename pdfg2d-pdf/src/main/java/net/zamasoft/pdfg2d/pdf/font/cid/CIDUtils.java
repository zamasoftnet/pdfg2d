package net.zamasoft.pdfg2d.pdf.font.cid;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import net.zamasoft.pdfg2d.font.BBox;
import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.gc.font.Panose;
import net.zamasoft.pdfg2d.gc.text.Graphemes;
import net.zamasoft.pdfg2d.gc.text.Text;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.PDFFragmentOutput;
import net.zamasoft.pdfg2d.pdf.PDFOutput;
import net.zamasoft.pdfg2d.pdf.XRef;
import net.zamasoft.pdfg2d.pdf.font.PDFEmbeddedFont;
import net.zamasoft.pdfg2d.pdf.font.cid.ToUnicode.Unicode;
import net.zamasoft.pdfg2d.pdf.font.type2.CFFGenerator;
import net.zamasoft.pdfg2d.util.ArrayShortMapIterator;

/**
 * Utility class for writing CID font structures into PDF output streams.
 * Provides helpers for writing font flags, glyph-width arrays, embedded
 * CFF font data, and ToUnicode CMaps.
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public final class CIDUtils {
	public static final String ENCODING_H = "Identity-H";

	public static final String ENCODING_V = "Identity-V";

	public static final String REGISTRY = "Adobe";

	public static final String ORDERING = "Identity";

	public static final int SUPPLEMENT = 0;

	public static final int CID_FIXED_WIDTH = 1;

	public static final int CID_SERIF = 1 << 1;

	public static final int CID_SYMBOLIC = 1 << 2;

	public static final int CID_SCRIPT = 1 << 3;

	public static final int CID_ITALIC = 1 << 6;

	public static final int CID_ALL_CAP = 1 << 16;

	public static final int CID_SMALL_CAP = 1 << 17;

	public static final int CID_FORCE_BOLD = 1 << 18;

	public static final int DEFAULT_VERTICAL_ORIGIN = FontSource.DEFAULT_VERTICAL_ORIGIN;

	public static final int DEFAULT_H = 500;

	private CIDUtils() {
		// ignore
	}

	/**
	 * Writes the PDF font Flags entry and the optional Panose Style entry for the
	 * given CID font source.
	 *
	 * @param out    the PDF output stream
	 * @param source the CID font source whose metrics and Panose data are used
	 * @throws IOException if an I/O error occurs
	 */
	public static void writeFlagsAndPanose(PDFOutput out, CIDFontSource source) throws IOException {
		int flags = CID_SYMBOLIC;
		Panose panose = source.getPanose();
		if (panose != null) {
			if (panose.proportion() >= 8) {
				flags |= CID_FIXED_WIDTH;
			}
			if (panose.serifStyle() <= 3) {
				flags |= CID_SERIF;
			}
			if (panose.familyType() == 3) {
				flags |= CID_SCRIPT;
			}
			if (panose.letterForm() >= 9) {
				flags |= CID_ITALIC;
			}
			if (panose.familyType() == 4 && panose.xHeight() == 4) {
				flags |= CID_ALL_CAP;
			}
			if (panose.familyType() == 4 && panose.xHeight() == 5) {
				flags |= CID_SMALL_CAP;
			}
			if (panose.weight() >= 8) {
				flags |= CID_FORCE_BOLD;
			}
		} else {
			if (source.isItalic()) {
				flags |= CID_ITALIC;
			}
			if (source.getWeight().w >= 500) {
				flags |= CID_FORCE_BOLD;
			}
		}

		out.writeName("Flags");
		out.writeInt(flags);
		out.lineBreak();

		if (panose != null) {
			byte[] bytes = new byte[12];
			bytes[0] = panose.familyClassId();
			bytes[1] = panose.familySubclass();
			bytes[2] = panose.familyType();
			bytes[3] = panose.serifStyle();
			bytes[4] = panose.weight();
			bytes[5] = panose.proportion();
			bytes[6] = panose.contrast();
			bytes[7] = panose.strokeVariation();
			bytes[8] = panose.armStyle();
			bytes[9] = panose.letterForm();
			bytes[10] = panose.midline();
			bytes[11] = panose.xHeight();
			out.writeName("Style");
			out.startHash();
			out.writeName("Panose");
			out.writeBytes8(bytes, 0, bytes.length);
			out.endHash();
			out.lineBreak();
		}
	}

	/**
	 * Writes the DW (default width) and W (width) arrays for a horizontal CID font.
	 *
	 * @param out    the PDF output stream
	 * @param warray the width array containing per-glyph widths
	 * @throws IOException if an I/O error occurs
	 */
	public static void writeWArray(PDFOutput out, WArray warray) throws IOException {
		out.writeName("DW");
		out.writeInt(warray.getDefaultWidth());
		out.lineBreak();
		final var widths = warray.getWidths();
		out.writeName("W");
		out.startArray();
		if (widths.length > 0) {
			out.lineBreak();
			for (final var w : widths) {
				final var shorts = w.widths();
				if (shorts.length == 1) {
					out.writeInt(w.firstCode());
					out.writeInt(w.lastCode());
					out.writeInt(shorts[0]);
				} else {
					if (shorts.length <= (w.lastCode() - w.firstCode())) {
						out.writeInt(w.firstCode());
						out.startArray();
						for (int j = 0; j < shorts.length - 1; ++j) {
							out.writeInt(shorts[j]);
						}
						out.endArray();
						out.writeInt(w.firstCode() + (shorts.length - 1));
						out.writeInt(w.lastCode());
						out.writeInt(shorts[shorts.length - 1]);
					} else {
						out.writeInt(w.firstCode());
						out.startArray();
						for (int j = 0; j < shorts.length; ++j) {
							out.writeInt(shorts[j]);
						}
						out.endArray();
					}
				}
				out.lineBreak();
			}
		}
		out.endArray();
	}

	/**
	 * Writes the DW2 (default vertical metrics) and W2 (vertical widths) arrays
	 * for a vertical CID font.
	 *
	 * Arrays are indexed by CID; Short.MIN_VALUE marks unused entries. Vertical
	 * advances are positive and are negated for PDF. A null origin array uses 880.
	 *
	 * @param out the PDF output stream
	 * @param w0 horizontal widths, required for every used vertical advance
	 * @param advanceY positive vertical advances, or null for horizontal fonts
	 * @param vy vertical origins, or null for the conventional origin
	 * @throws IOException if an I/O error occurs
	 * @throws IllegalArgumentException if a used CID has no horizontal width
	 */
	public static void writeW2(final PDFOutput out, final short[] w0, final short[] advanceY,
			final short[] vy) throws IOException {
		if (advanceY == null || advanceY.length == 0) {
			return;
		}
		final var counts = new TreeMap<Short, Integer>();
		for (int cid = 0; cid < advanceY.length; ++cid) {
			if (advanceY[cid] == Short.MIN_VALUE) {
				continue;
			}
			if (w0 == null || cid >= w0.length || w0[cid] == Short.MIN_VALUE) {
				throw new IllegalArgumentException("Missing horizontal width for CID " + cid);
			}
			if (vy != null && cid < vy.length && vy[cid] != Short.MIN_VALUE) {
				counts.merge(vy[cid], 1, Integer::sum);
			}
		}
		short originDefault = DEFAULT_VERTICAL_ORIGIN;
		int maxCount = 0;
		for (final var entry : counts.entrySet()) {
			if (entry.getValue() > maxCount) {
				originDefault = entry.getKey();
				maxCount = entry.getValue();
			}
		}
		final short advanceDefault = WArray.buildFromWidths(new ArrayShortMapIterator(advanceY)).getDefaultWidth();
		out.writeName("DW2");
		out.startArray();
		out.writeInt(originDefault);
		out.writeInt(-advanceDefault);
		out.endArray();
		out.lineBreak();
		out.writeName("W2");
		out.startArray();
		int cid = 0;
		while (cid < advanceY.length) {
			if (!hasExplicitVerticalMetrics(cid, advanceY, vy, advanceDefault, originDefault)) {
				++cid;
				continue;
			}
			final int first = cid++;
			while (cid < advanceY.length
					&& hasExplicitVerticalMetrics(cid, advanceY, vy, advanceDefault, originDefault)
					&& sameVerticalMetrics(first, cid, w0, advanceY, vy)) {
				++cid;
			}
			out.lineBreak();
			out.writeInt(first);
			if (cid > first + 1) {
				out.writeInt(cid - 1);
				writeVerticalMetric(out, first, w0, advanceY, vy);
			} else {
				out.startArray();
				writeVerticalMetric(out, first, w0, advanceY, vy);
				while (cid < advanceY.length
						&& hasExplicitVerticalMetrics(cid, advanceY, vy, advanceDefault, originDefault)) {
					// Leave a repeated triple for the next range entry.
					if (cid + 1 < advanceY.length
							&& hasExplicitVerticalMetrics(cid + 1, advanceY, vy, advanceDefault, originDefault)
							&& sameVerticalMetrics(cid, cid + 1, w0, advanceY, vy)) {
						break;
					}
					writeVerticalMetric(out, cid++, w0, advanceY, vy);
				}
				out.endArray();
			}
		}
		out.endArray();
	}

	private static boolean hasExplicitVerticalMetrics(final int cid, final short[] advances, final short[] origins,
			final short advanceDefault, final short originDefault) {
		return advances[cid] != Short.MIN_VALUE
				&& (origins == null || cid < origins.length && origins[cid] != Short.MIN_VALUE)
				&& (advances[cid] != advanceDefault || verticalOrigin(cid, origins) != originDefault);
	}

	private static short verticalOrigin(final int cid, final short[] origins) {
		return origins == null ? DEFAULT_VERTICAL_ORIGIN : origins[cid];
	}

	private static boolean sameVerticalMetrics(final int first, final int second, final short[] widths,
			final short[] advances, final short[] origins) {
		return widths[first] == widths[second] && advances[first] == advances[second]
				&& verticalOrigin(first, origins) == verticalOrigin(second, origins);
	}

	private static void writeVerticalMetric(final PDFOutput out, final int cid, final short[] widths,
			final short[] advances, final short[] origins) throws IOException {
		out.writeInt(-advances[cid]);
		out.writeReal(widths[cid] / 2.0);
		out.writeInt(verticalOrigin(cid, origins));
	}

	/**
	 * Writes a non-embedded (identity) CID font, using Adobe-Identity encoding,
	 * into the PDF output.
	 *
	 * @param out          the PDF fragment output stream
	 * @param xref         the cross-reference table for allocating object references
	 * @param source       the CID font source providing metrics and metadata
	 * @param fontRef      the object reference for the top-level font dictionary
	 * @param w            horizontal glyph widths indexed by GID
	 * @param w2           vertical glyph widths indexed by GID, or {@code null} for
	 *                     horizontal-only fonts
	 * @param vy           vertical origins indexed by GID, or {@code null} for 880
	 * @param unicodeArray mapping from GID to Unicode code point
	 * @throws IOException if an I/O error occurs
	 */
	public static void writeIdentityFont(final PDFFragmentOutput out, final XRef xref, final CIDFontSource source,
			final ObjectRef fontRef, final short[] w, final short[] w2, final short[] vy, final int[] unicodeArray)
			throws IOException {
		writeIdentityFont(out, xref, source, fontRef, w, w2, vy, unicodeArray, null);
	}

	/** {@link #writeIdentityFont} with the ligature clusters for ToUnicode. */
	public static void writeIdentityFont(final PDFFragmentOutput out, final XRef xref, final CIDFontSource source,
			final ObjectRef fontRef, final short[] w, final short[] w2, final short[] vy, final int[] unicodeArray,
			final Map<Integer, int[]> clusters) throws IOException {
		// Main font
		String fontName = source.getFontName();
		out.startObject(fontRef);
		out.startHash();
		out.writeName("Type");
		out.writeName("Font");
		out.lineBreak();
		out.writeName("Subtype");
		out.writeName("Type0");
		out.lineBreak();
		out.writeName("BaseFont");
		out.writeName(fontName);
		out.lineBreak();
		out.writeName("DescendantFonts");
		out.startArray();
		ObjectRef xfontRef = xref.nextObjectRef();
		out.writeObjectRef(xfontRef);
		out.endArray();
		out.lineBreak();
		out.writeName("Encoding");
		out.writeName((w2 != null) ? ENCODING_V : ENCODING_H);

		// ToUnicode
		ObjectRef toUnicodeRef = xref.nextObjectRef();
		out.lineBreak();
		out.writeName("ToUnicode");
		out.writeObjectRef(toUnicodeRef);
		out.endHash();
		out.endObject();

		out.startObject(toUnicodeRef);
		PDFOutput pout = new PDFOutput(out.startStream(PDFFragmentOutput.Mode.ASCII), "ISO-8859-1");
		pout.setPrecision(out.getPrecision());
		CIDUtils.writeIdentityToUnicode(pout, unicodeArray, clusters);
		out.endObject();

		// Descendant font
		out.startObject(xfontRef);
		out.startHash();
		out.writeName("Type");
		out.writeName("Font");
		out.lineBreak();
		out.writeName("Subtype");
		out.writeName("CIDFontType2");
		out.lineBreak();
		out.writeName("BaseFont");
		out.writeName(fontName);
		out.lineBreak();
		out.writeName("FontDescriptor");
		ObjectRef fontDescRef = xref.nextObjectRef();
		out.writeObjectRef(fontDescRef);
		out.lineBreak();
		out.writeName("CIDSystemInfo");
		out.startHash();
		out.writeName("Registry");
		out.writeString(REGISTRY);
		out.writeName("Ordering");
		out.writeString(ORDERING);
		out.writeName("Supplement");
		out.writeInt(SUPPLEMENT);
		out.lineBreak();
		out.writeName("CIDToGIDMap");
		out.writeName("Identity");
		out.lineBreak();
		out.endHash();

		// WArray
		{
			WArray warray = WArray.buildFromWidths(new ArrayShortMapIterator(w));
			CIDUtils.writeWArray(out, warray);
		}
		CIDUtils.writeW2(out, w, w2, vy);

		out.endHash();
		out.endObject();

		// Font descriptor
		out.startObject(fontDescRef);
		out.startHash();
		out.writeName("Type");
		out.writeName("FontDescriptor");
		out.lineBreak();
		out.writeName("FontName");
		out.writeName(fontName);
		out.lineBreak();
		writeFlagsAndPanose(out, source);
		out.writeName("FontBBox");
		BBox bbox = source.getBBox();
		out.startArray();
		out.writeInt(bbox.llx());
		out.writeInt(bbox.lly());
		out.writeInt(bbox.urx());
		out.writeInt(bbox.ury());
		out.endArray();
		out.lineBreak();
		out.writeName("StemV");
		out.writeInt(source.getStemV());
		out.lineBreak();
		out.writeName("ItalicAngle");
		out.writeInt(0);
		out.lineBreak();
		out.writeName("CapHeight");
		out.writeInt(source.getCapHeight());
		out.lineBreak();
		out.writeName("XHeight");
		out.writeInt(source.getXHeight());
		out.lineBreak();
		out.writeName("Ascent");
		out.writeInt(source.getAscent());
		out.lineBreak();
		out.writeName("Descent");
		out.writeInt(-source.getDescent());
		out.lineBreak();
		out.endHash();
		out.endObject();
	}

	private static void writeIdentityToUnicode(PDFOutput pout, int[] unicodeArray) throws IOException {
		writeIdentityToUnicode(pout, unicodeArray, null);
	}

	/**
	 * Writes one destination of a ToUnicode CMap in UTF-16: a code point above U+FFFF as its surrogate pair
	 * (2026-12-05). Sixteen bits of it made U+1F600 extract as U+F600 and U+20BB7 (𠮷) as U+0BB7, a Tamil letter.
	 */
	private static void writeUnicode(final PDFOutput pout, final int unicode) throws IOException {
		if (unicode > 0xFFFF && unicode <= Character.MAX_CODE_POINT) {
			pout.writeBytes16(new int[] { Character.highSurrogate(unicode), Character.lowSurrogate(unicode) }, 0, 2);
		} else {
			pout.writeBytes16(unicode);
		}
	}

	/**
	 * Writes an identity ToUnicode CMap. Glyphs in {@code clusters} (ligatures)
	 * map to all their characters with bfchar instead of the single code in
	 * {@code unicodeArray}.
	 */
	static void writeIdentityToUnicode(PDFOutput pout, int[] unicodeArray,
			final Map<Integer, int[]> clusters) throws IOException {
		if (clusters != null && !clusters.isEmpty()) {
			unicodeArray = unicodeArray.clone();
			for (final int gid : clusters.keySet()) {
				if (gid < unicodeArray.length) {
					unicodeArray[gid] = -1;
				}
			}
		}
		boolean sparse = false;
		for (final int unicode : unicodeArray) {
			if (unicode < 0) {
				sparse = true;
				break;
			}
		}
		ToUnicode toUnicode = sparse ? ToUnicode.buildFromSparseChars(unicodeArray)
				: ToUnicode.buildFromChars(unicodeArray);

		pout.writeName("CIDInit");
		pout.writeName("ProcSet");
		pout.writeOperator("findresource");
		pout.writeOperator("begin");
		pout.lineBreak();

		pout.writeInt(12);
		pout.writeOperator("dict");
		pout.writeOperator("begin");
		pout.lineBreak();

		pout.writeOperator("begincmap");
		pout.lineBreak();

		pout.writeName("CIDSystemInfo");
		pout.lineBreak();

		pout.startHash();

		pout.writeName("Registry");
		pout.writeString("Adobe");
		pout.lineBreak();

		pout.writeName("Ordering");
		pout.writeString("UCS");
		pout.lineBreak();

		pout.writeName("Supplement");
		pout.writeInt(0);
		pout.lineBreak();

		pout.endHash();
		pout.writeOperator("def");
		pout.lineBreak();

		pout.writeName("CMapName");
		pout.writeName("Adobe-Identity-UCS");
		pout.writeOperator("def");
		pout.lineBreak();

		pout.writeName("CMapType");
		pout.writeInt(2);
		pout.writeOperator("def");
		pout.lineBreak();

		pout.writeInt(1);
		pout.writeOperator("begincodespacerange");
		pout.lineBreak();

		pout.writeBytes16(0);
		pout.writeBytes16(0xFFFF);
		pout.lineBreak();

		pout.writeOperator("endcodespacerange");
		pout.lineBreak();

		Unicode[] unicodes = toUnicode.getUnicodes();
		pout.writeInt(unicodes.length);
		pout.writeOperator("beginbfrange");
		pout.lineBreak();

		for (int i = 0; i < unicodes.length; ++i) {
			Unicode u = unicodes[i];
			int[] chars = u.getUnicodes();
			if (chars.length == 1) {
				pout.writeBytes16(u.getFirstCode());
				pout.writeBytes16(u.getLastCode());
				writeUnicode(pout, chars[0]);
			} else {
				pout.writeBytes16(u.getFirstCode());
				pout.writeBytes16(u.getLastCode());
				pout.startArray();
				for (int j = 0; j < chars.length; ++j) {
					writeUnicode(pout, chars[j]);
				}
				pout.endArray();
			}
			pout.lineBreak();
		}

		pout.writeOperator("endbfrange");
		pout.lineBreak();

		if (clusters != null && !clusters.isEmpty()) {
			final var gids = new TreeSet<Integer>(clusters.keySet());
			pout.writeInt(gids.size());
			pout.writeOperator("beginbfchar");
			pout.lineBreak();
			for (final int gid : gids) {
				final int[] units = clusters.get(gid);
				pout.writeBytes16(gid);
				pout.writeBytes16(units, 0, units.length);
				pout.lineBreak();
			}
			pout.writeOperator("endbfchar");
			pout.lineBreak();
		}

		pout.writeOperator("endcmap");
		pout.lineBreak();

		pout.writeOperator("CMapName");
		pout.writeOperator("currentdict");
		pout.writeName("CMap");
		pout.writeOperator("defineresource");
		pout.writeOperator("pop");
		pout.lineBreak();

		pout.writeOperator("end");
		pout.writeOperator("end");
		pout.lineBreak();

		pout.close();
	}

	/** Returns a deterministic name for one embedded physical subset. */
	public static String createEmbeddedSubsetName(final short[] w, final short[] w2, final int[] glyphSignature,
			final String psName) {
		final int h = new FontSubsetCache.Key(w, w2, glyphSignature).contentHash();
		final char a = (char) ('A' + (h & 0xF));
		final char b = (char) ('A' + ((h >> 4) & 0xF));
		final char c = (char) ('A' + ((h >> 8) & 0xF));
		final char d = (char) ('A' + ((h >> 12) & 0xF));
		final char e = (char) ('A' + ((h >> 16) & 0xF));
		final char f = (char) ('A' + ((h >> 20) & 0xF));
		return "" + a + b + c + d + e + f + '+' + sanitizeEmbeddedPostScriptName(psName);
	}

	/** Restricts names to ASCII usable in both PDF Names and CFF Name INDEX. */
	private static String sanitizeEmbeddedPostScriptName(final String psName) {
		final var name = new StringBuilder(psName == null ? 0 : psName.length());
		if (psName != null) {
			for (int i = 0; i < psName.length(); ++i) {
				final char c = psName.charAt(i);
				if (c < '!' || c > '~' || c == '#' || c == '(' || c == ')' || c == '<' || c == '>' || c == '['
						|| c == ']' || c == '{' || c == '}' || c == '/' || c == '%') {
					continue;
				}
				name.append(c);
			}
		}
		return name.isEmpty() ? "SubsetFont" : name.toString();
	}

	/** Writes the direction-specific Type0 wrapper and its sparse ToUnicode map. */
	public static void writeEmbeddedFontType0(final PDFFragmentOutput out, final XRef xref,
			final ObjectRef fontRef, final ObjectRef descendantRef, final String subsetName, final boolean vertical,
			final int[] unicodeArray, final Map<Integer, int[]> clusters) throws IOException {
		out.startObject(fontRef);
		out.startHash();
		out.writeName("Type");
		out.writeName("Font");
		out.lineBreak();
		out.writeName("Subtype");
		out.writeName("Type0");
		out.lineBreak();
		out.writeName("BaseFont");
		out.writeName(subsetName);
		out.lineBreak();
		out.writeName("DescendantFonts");
		out.startArray();
		out.writeObjectRef(descendantRef);
		out.endArray();
		out.lineBreak();
		out.writeName("Encoding");
		out.writeName(vertical ? ENCODING_V : ENCODING_H);

		// ToUnicode
		ObjectRef toUnicodeRef = xref.nextObjectRef();
		out.lineBreak();
		out.writeName("ToUnicode");
		out.writeObjectRef(toUnicodeRef);
		out.endHash();
		out.endObject();

		out.startObject(toUnicodeRef);
		PDFOutput pout = new PDFOutput(out.startStream(PDFFragmentOutput.Mode.ASCII), "ISO-8859-1");
		pout.setPrecision(out.getPrecision());
		CIDUtils.writeIdentityToUnicode(pout, unicodeArray, clusters);
		out.endObject();
	}

	/**
	 * Records the source characters of every glyph that stands for more than
	 * one character (a ligature: fi, ffi, ...) so that ToUnicode can map it to
	 * all of them. A single code per glyph lost the other characters
	 * ("Office" extracted as "Ofice"). Not the silent ones at its end (2027-01-01): one name with a variation selector or a
	 * mark of direction put it behind every other use of that glyph, and the word was not found.
	 *
	 * @param text     the drawn text
	 * @param clusters glyph id to UTF-16 units, filled in
	 */
	public static void recordClusters(final Text text,
			final Map<Integer, int[]> clusters) {
		final int[] glyphIds = text.getGlyphIds();
		final byte[] lengths = text.getClusterLengths();
		final char[] chars = text.getChars();
		int c = 0;
		for (int i = 0; i < text.getGlyphCount(); ++i) {
			final int len = c + lengths[i] > text.getCharCount() ? 0 : Graphemes.shownEnd(chars, c, c + lengths[i]) - c;
			if (len > 1) {
				final int[] units = new int[len];
				for (int j = 0; j < len; ++j) {
					units[j] = chars[c + j];
				}
				// A ligature built from a surrogate pair is still one character
				if (!(len == 2 && Character.isHighSurrogate(chars[c]))) {
					clusters.put(glyphIds[i], units);
				}
			}
			c += lengths[i];
		}
	}

	/** Writes an embedded font using one private descendant and program. */
	public static void writeEmbeddedFont(final PDFFragmentOutput out, final XRef xref, final CIDFontSource source,
			final PDFEmbeddedFont font, final ObjectRef fontRef, final short[] w, final short[] w2,
			final short[] vy, final int[] unicodeArray) throws IOException {
		final ObjectRef descendantRef = xref.nextObjectRef();
		final String subsetName = createEmbeddedSubsetName(w, w2, unicodeArray, font.getPSName());
		writeEmbeddedFontType0(out, xref, fontRef, descendantRef, subsetName, w2 != null, unicodeArray, null);
		writeEmbeddedFontProgram(out, xref, source, font, descendantRef, subsetName, w, w2, vy, unicodeArray);
	}

	/** Writes the descendant CIDFont, descriptor, CIDSet, and FontFile3 once. */
	public static void writeEmbeddedFontProgram(final PDFFragmentOutput out, final XRef xref,
			final CIDFontSource source, final PDFEmbeddedFont font, final ObjectRef descendantRef,
			final String subsetName, final short[] w, final short[] w2, final short[] vy, final int[] glyphSignature)
			throws IOException {
		final BBox subsetBBox = CFFGenerator.calculateSubsetBBox(font);
		final FontSubsetCache.Key subsetKey = new FontSubsetCache.Key(w, w2, glyphSignature);

		// Descendant font
		out.startObject(descendantRef);
		out.startHash();
		out.writeName("Type");
		out.writeName("Font");
		out.lineBreak();
		out.writeName("Subtype");
		out.writeName("CIDFontType0");
		out.lineBreak();
		out.writeName("BaseFont");
		out.writeName(subsetName);
		out.lineBreak();
		out.writeName("FontDescriptor");
		ObjectRef fontDescRef = xref.nextObjectRef();
		out.writeObjectRef(fontDescRef);
		out.lineBreak();
		out.writeName("CIDSystemInfo");
		out.startHash();
		out.writeName("Registry");
		out.writeString(CIDUtils.REGISTRY);
		out.writeName("Ordering");
		out.writeString(CIDUtils.ORDERING);
		out.writeName("Supplement");
		out.writeInt(CIDUtils.SUPPLEMENT);
		out.endHash();

		// WArray
		{
			WArray warray = WArray.buildFromWidths(new ArrayShortMapIterator(w));
			CIDUtils.writeWArray(out, warray);
		}
		CIDUtils.writeW2(out, w, w2, vy);

		out.endHash();
		out.endObject();

		// Font descriptor
		out.startObject(fontDescRef);
		out.startHash();
		out.writeName("Type");
		out.writeName("FontDescriptor");
		out.lineBreak();
		out.writeName("FontName");
		out.writeName(subsetName);
		out.lineBreak();
		writeFlagsAndPanose(out, source);
		out.writeName("FontBBox");
		BBox bbox = subsetBBox;
		out.startArray();
		out.writeInt(bbox.llx());
		out.writeInt(bbox.lly());
		out.writeInt(bbox.urx());
		out.writeInt(bbox.ury());
		out.endArray();
		out.lineBreak();
		out.writeName("StemV");
		out.writeInt(source.getStemV());
		out.lineBreak();
		out.writeName("ItalicAngle");
		out.writeInt(0);
		out.lineBreak();
		out.writeName("CapHeight");
		out.writeInt(source.getCapHeight());
		out.lineBreak();
		out.writeName("XHeight");
		out.writeInt(source.getXHeight());
		out.lineBreak();
		out.writeName("Ascent");
		out.writeInt(source.getAscent());
		out.lineBreak();
		out.writeName("Descent");
		out.writeInt(-source.getDescent());
		out.lineBreak();
		ObjectRef cidSetRef = xref.nextObjectRef();
		out.writeName("CIDSet");
		out.writeObjectRef(cidSetRef);
		out.lineBreak();
		ObjectRef fontFile3Ref = xref.nextObjectRef();
		out.writeName("FontFile3");
		out.writeObjectRef(fontFile3Ref);
		out.endHash();
		out.endObject();

		// CIDSet
		// CIDs being used
		out.startObject(cidSetRef);
		out.startHash();
		try (OutputStream sout = out.startStreamFromHash(PDFFragmentOutput.Mode.BINARY)) {
			final int glyphCount = font.getGlyphCount();
			int bytes = (int) Math.ceil(glyphCount / 8.0);
			for (int i = 0; i < bytes; ++i) {
				int start = i * 8;
				int end = start + 8;
				int b = 0;
				for (int j = start; j < end; ++j) {
					if (j < glyphCount) {
						b |= (1 << (end - j - 1));
					}
				}
				sout.write(b);
			}
		}
		out.endObject();

		// Embed CFF font data
		out.startObject(fontFile3Ref);
		out.startHash();
		out.writeName("Subtype");
		out.writeName("CIDFontType0C");
		out.lineBreak();

		try (OutputStream cout = out.startStreamFromHash(PDFFragmentOutput.Mode.BINARY)) {
			// Reuse the generated program when the same source produced the
			// same subset before (batch generation with a shared
			// FontSourceManager); charstring generation dominates embedding
			// cost.
			byte[] program = FontSubsetCache.get(source, subsetKey);
			if (program == null) {
				ByteArrayOutputStream buff = new ByteArrayOutputStream(1 << 14);
				CFFGenerator cff = new CFFGenerator();
				cff.setSubsetName(subsetName);
				cff.setEmbedableFont(font);
				cff.setBBox(subsetBBox);
				cff.writeTo(buff);
				program = buff.toByteArray();
				FontSubsetCache.put(source, subsetKey, program);
			}
			cout.write(program);
		}

		out.endObject();
	}
}
