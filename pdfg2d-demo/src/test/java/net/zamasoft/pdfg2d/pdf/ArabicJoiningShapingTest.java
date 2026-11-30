package net.zamasoft.pdfg2d.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.demo.DemoUtils;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontManager;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.gc.text.TextLayoutHandler;
import net.zamasoft.pdfg2d.gc.text.TextShaper;
import net.zamasoft.pdfg2d.pdf.font.PDFFontSourceManager;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/**
 * Arabic letters take their contextual forms within a word, and lam-alef is one glyph (2026-11-30, ArabicJoining): with a
 * font that gives the forms by GSUB (arabic-forms.ttf) and with one that has only the presentation forms
 * (arabic-presentation.ttf, as Noto Sans Arabic's are the forms read here). Every letter came out in its isolated form.
 * The fonts are made by make-arabic-forms.py, every glyph a different box.
 */
public class ArabicJoiningShapingTest {
	private static final String ALEF = "ا", BEH = "ب", LAM = "ل";

	private record Shaped(List<Integer> gids, List<Integer> clusters) {
	}

	private static FontManager fontManager(final String file, final String family) throws Exception {
		final var fsm = new PDFFontSourceManager();
		final var face = new FontFace();
		face.src = new FileSource(DemoUtils.getResourceFile(file));
		face.fontFamily = FontFamilyList.create(family);
		fsm.addFontFace(face);
		final var pdf = new PDFWriterImpl(new StreamFragmentedOutput(new ByteArrayOutputStream()),
				PDFParams.createDefault().withFontSourceManager(fsm));
		return pdf.getFontManager();
	}

	private static Shaped shape(final FontManager fontManager, final String family, final String s) {
		final var text = s.toCharArray();
		final var shaped = new Shaped(new ArrayList<>(), new ArrayList<>());
		final TextShaper shaper = fontManager.getTextShaper();
		shaper.setGlyphHandler(new GlyphHandler() {
			private int cluster;

			@Override
			public void startTextRun(final int charOffset, final FontStyle fontStyle, final FontMetrics fontMetrics) {
				// nothing to do
			}

			@Override
			public void glyph(final int charOffset, final char[] ch, final int coff, final byte clen, final int gid) {
				shaped.gids().add(gid);
				shaped.clusters().add(this.cluster);
				this.cluster += clen;
			}

			@Override
			public void endTextRun() {
				// nothing to do
			}

			@Override
			public void control(final TextControl control) {
				// no controls in these strings
			}

			@Override
			public void flush() {
				// nothing buffered
			}

			@Override
			public void close() {
				// nothing to release
			}
		});
		shaper.fontStyle(new FontStyleImpl(FontFamilyList.create(family), 100, Style.NORMAL, Weight.W_400,
				Direction.LTR, TextLayoutHandler.DEFAULT_FONT_POLICY));
		shaper.characters(0, text, 0, text.length);
		shaper.close();
		return shaped;
	}

	private static void check(final String file, final String family) throws Exception {
		final var fm = fontManager(file, family);
		final int beh = shape(fm, family, BEH).gids().get(0);
		final int alef = shape(fm, family, ALEF).gids().get(0);
		// initial, medial and final beh: three glyphs of their own, none the isolated one
		final var three = shape(fm, family, BEH + BEH + BEH).gids();
		assertEquals(3, new HashSet<>(three).size(), family + " " + three);
		assertEquals(false, three.contains(beh), family + " " + three);
		// alef joins only towards the letter before it: after it the beh stands alone, and the alef takes its final
		// form after a beh
		assertEquals(List.of(alef, beh), shape(fm, family, ALEF + BEH).gids(), family);
		final var behAlef = shape(fm, family, BEH + ALEF).gids();
		assertEquals(three.get(0), behAlef.get(0), family);
		assertNotEquals(alef, behAlef.get(1), family);
		// a space ends the joining
		assertEquals(List.of(beh, shape(fm, family, " ").gids().get(0), beh), shape(fm, family, BEH + " " + BEH).gids(),
				family);
		// lam-alef: one glyph alone (from an initial lam) and another after a beh (from a medial lam)
		final var lamAlef = shape(fm, family, LAM + ALEF);
		assertEquals(List.of(0), lamAlef.clusters(), family);
		final var behLamAlef = shape(fm, family, BEH + LAM + ALEF);
		assertEquals(List.of(0, 1), behLamAlef.clusters(), family);
		assertNotEquals(lamAlef.gids().get(0), behLamAlef.gids().get(1), family);
	}

	@Test
	public void testFormsFromGsub() throws Exception {
		check("arabic-forms.ttf", "ArabicForms");
	}

	@Test
	public void testFormsFromPresentationForms() throws Exception {
		check("arabic-presentation.ttf", "ArabicPresentation");
	}

	/**
	 * Without an Arabic font the letters go to the missing-glyph font, which keeps them as they are: its boxes show the
	 * letters' code points, and the presentation forms put theirs in the box and in the extracted text (2026-11-30).
	 */
	@Test
	public void testMissingGlyphFontKeepsTheLetters() throws Exception {
		final var fsm = new PDFFontSourceManager();
		final var pdf = new PDFWriterImpl(new StreamFragmentedOutput(new ByteArrayOutputStream()),
				PDFParams.createDefault().withFontSourceManager(fsm));
		final var fm = pdf.getFontManager();
		final var three = shape(fm, "NoArabicFont", BEH + BEH + BEH).gids();
		assertEquals(1, new HashSet<>(three).size(), three.toString());
		assertEquals(List.of(0, 1), shape(fm, "NoArabicFont", LAM + ALEF).clusters());
	}
}
