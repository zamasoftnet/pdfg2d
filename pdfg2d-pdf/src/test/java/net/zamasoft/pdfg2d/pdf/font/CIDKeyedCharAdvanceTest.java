package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.pdf.font.cid.CMap;
import net.zamasoft.pdfg2d.pdf.font.cid.keyed.OpenTypeCIDKeyedFontSource;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/**
 * The ch unit can ask a CID-keyed font for the advance of "0" before any text has used it, when its width array, which
 * the OpenType and system sources build on first use, is still to be made (2026-12-07, found in review: the advance
 * read the field and threw a NullPointerException).
 */
public class CIDKeyedCharAdvanceTest {
	@Test
	public void theAdvanceBuildsTheWidthArrayItNeeds() throws Exception {
		final CMap cmap = new CMap(
				new FileSource(new File("src/main/resources/net/zamasoft/pdfg2d/pdf/font/builtin/cmaps/UniJIS-UTF16-H")),
				"UTF-16BE");
		final OpenTypeCIDKeyedFontSource source = new OpenTypeCIDKeyedFontSource(cmap, null,
				new File("src/test/resources/ipaexm-novert2500.ttf"), 0);
		final short expected = source.getWArray().getWidth(cmap.getCIDTable().toCID('0'));
		final OpenTypeCIDKeyedFontSource fresh = new OpenTypeCIDKeyedFontSource(cmap, null,
				new File("src/test/resources/ipaexm-novert2500.ttf"), 0);
		assertEquals(expected, fresh.getCharAdvance('0'));
		assertTrue(expected > 0);
	}
}
