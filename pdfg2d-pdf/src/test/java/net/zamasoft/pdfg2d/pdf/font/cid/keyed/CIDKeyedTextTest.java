package net.zamasoft.pdfg2d.pdf.font.cid.keyed;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.FontMetricsImpl;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.text.TextImpl;
import net.zamasoft.pdfg2d.pdf.font.PDFFontSource;
import net.zamasoft.pdfg2d.pdf.font.cid.CMap;
import net.zamasoft.pdfg2d.pdf.gc.PDFGC;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/** The characters that a font writes when the viewer finds the glyphs. */
class CIDKeyedTextTest {
	private static String written(final String... clusters) throws Exception {
		final var cmap = new CMap(
				new FileSource(new File("src/main/resources/net/zamasoft/pdfg2d/pdf/font/builtin/cmaps/UniJIS-UTF16-H")),
				"UTF-16BE");
		final PDFFontSource source = new OpenTypeCIDKeyedFontSource(cmap, null,
				new File("../pdfg2d-demo/src/main/resources/ipaexm.ttf"), 0);
		final var bytes = new ByteArrayOutputStream();
		final var params = PDFParams.createDefault().withCompression(PDFParams.Compression.NONE);
		try (var out = new StreamFragmentedOutput(bytes); var writer = new PDFWriterImpl(out, params)) {
			try (var gc = new PDFGC(writer.nextPage(100, 100))) {
				final var style = new FontStyleImpl(FontFamilyList.SERIF, 12, Style.NORMAL, Weight.W_400, Direction.LTR,
						new FontPolicyList(new FontPolicyList.FontPolicy[] { FontPolicyList.FontPolicy.CID_KEYED }));
				final var text = new TextImpl(0, style, new FontMetricsImpl(writer, source, style));
				for (final String cluster : clusters) {
					text.appendGlyph(cluster.toCharArray(), 0, (byte) cluster.length(), 1);
				}
				text.pack();
				gc.drawText(text, 5, 15);
			}
		}
		final var shown = Pattern.compile("<([0-9A-Fa-f]*)>\\s*Tj").matcher(bytes.toString(StandardCharsets.ISO_8859_1));
		assertEquals(true, shown.find(), "No text");
		return shown.group(1).toUpperCase();
	}

	@Test
	void theCharactersOfTheGlyphs() throws Exception {
		assertEquals("3042002000E90061", written("\u3042", "\u00A0", "e\u0301", "a\u200E"));
		assertEquals("304C", written("\u304B\u3099"), "A voiced kana in two characters");
		assertEquals("4E3D", written("\uD87E\uDC00"), "A compatibility ideograph that the map does not have");
		assertEquals("D840DC0B", written("\uD840\uDC0B"), "An ideograph beyond the basic plane");
	}
}
