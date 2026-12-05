package net.zamasoft.pdfg2d.pdf.font.cid;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.pdf.PDFOutput;

/**
 * A glyph of a character above U+FFFF maps to its UTF-16 surrogate pair in ToUnicode (2026-12-05, real-site round
 * 15). The code point cut to 16 bits made U+1F600 extract as U+F600 and U+20BB7 (𠮷) as U+0BB7.
 */
class ToUnicodeSupplementaryTest {
	private static String cmap(final int[] unicodes) throws Exception {
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		final PDFOutput pout = new PDFOutput(bytes, "ISO-8859-1");
		CIDUtils.writeIdentityToUnicode(pout, unicodes, null);
		return bytes.toString(StandardCharsets.ISO_8859_1).toUpperCase();
	}

	@Test
	void supplementaryCharactersAreSurrogatePairs() throws Exception {
		// GID 0 is .notdef, then 😀 ✅ 𠮷 in a run
		final String run = cmap(new int[] { 0, 0x1F600, 0x2705, 0x20BB7 });
		assertTrue(run.contains("<D83DDE00>"), run);
		assertTrue(run.contains("<2705>"), run);
		assertTrue(run.contains("<D842DFB7>"), run);
		// A range of one glyph
		final String single = cmap(new int[] { 0, 0x1F600 });
		assertTrue(single.contains("<D83DDE00>"), single);
	}
}
