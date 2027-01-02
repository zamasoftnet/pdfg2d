package net.zamasoft.pdfg2d.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.demo.DemoUtils;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.gc.text.TextLayoutHandler;
import net.zamasoft.pdfg2d.pdf.font.PDFFontSourceManager;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/**
 * A Latin word is set in one font (2026-11-29): the first font of the list that has all of its letters (coverage-a.ttf
 * and coverage-b.ttf from make-coverage-fonts.py). Each character took the first font that has it, so a Vietnamese word
 * in Arial (the base-14 Helvetica) took its plain letters from Helvetica and ễ, ượ from Myriad Pro.
 */
public class WordFontTest {
	/** The font of each glyph, in order. */
	private static List<String> fonts(final String s) throws Exception {
		return fonts(s, "CoverageA", "CoverageB");
	}

	/** The font of each character, in order, with the font list of these families. */
	private static List<String> fonts(final String s, final String... families) throws Exception {
		return glyphs(s, families).stream().flatMap(glyph -> Collections.nCopies(glyph.characters(), glyph.font()).stream())
				.toList();
	}

	private record Glyph(String font, int characters) {
	}

	private static List<Glyph> glyphs(final String s, final String... families) throws Exception {
		final var fsm = new PDFFontSourceManager();
		for (final String[] f : new String[][] { { "coverage-a.ttf", "CoverageA" }, { "coverage-b.ttf", "CoverageB" },
				{ "ipaexm.ttf", "IPAexMincho" } }) {
			final var face = new FontFace();
			face.src = new FileSource(DemoUtils.getResourceFile(f[0]));
			face.fontFamily = FontFamilyList.create(f[1]);
			fsm.addFontFace(face);
		}
		final var shaper = new PDFWriterImpl(new StreamFragmentedOutput(new ByteArrayOutputStream()),
				PDFParams.createDefault().withFontSourceManager(fsm)).getFontManager().getTextShaper();
		final List<Glyph> glyphs = new ArrayList<>();
		shaper.setGlyphHandler(new GlyphHandler() {
			private String font;

			@Override
			public void startTextRun(final int charOffset, final FontStyle fontStyle, final FontMetrics fontMetrics) {
				this.font = fontMetrics.getFontSource().getFontName();
			}

			@Override
			public void glyph(final int charOffset, final char[] ch, final int coff, final byte clen, final int gid) {
				glyphs.add(new Glyph(this.font, clen));
			}

			@Override
			public void endTextRun() {
				// nothing to do
			}

			@Override
			public void control(final TextControl control) {
				// none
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
		final var list = new net.zamasoft.pdfg2d.gc.font.FontFamily[families.length];
		for (int i = 0; i < families.length; ++i) {
			list[i] = new net.zamasoft.pdfg2d.gc.font.FontFamily(families[i]);
		}
		shaper.fontStyle(new FontStyleImpl(new FontFamilyList(list), 100, Style.NORMAL,
				Weight.W_400, Direction.LTR, TextLayoutHandler.DEFAULT_FONT_POLICY));
		final char[] text = s.toCharArray();
		shaper.characters(0, text, 0, text.length);
		shaper.close();
		return glyphs;
	}

	@Test
	public void aWordTakesTheFirstFontThatHasAllOfIt() throws Exception {
		assertEquals(List.of("CoverageB", "CoverageB", "CoverageB", "CoverageB", "CoverageB", "CoverageB"),
				fonts("Nguyễn"));
	}

	@Test
	public void plainWordsKeepTheFirstFont() throws Exception {
		// "Nam" has no Vietnamese letter: the first font; the space too; "tr" + ư + "ờ"... only ư and ợ are in B
		final var fonts = fonts("Nam được");
		assertEquals("CoverageA", fonts.get(0));
		assertEquals("CoverageA", fonts.get(2));
		assertEquals("CoverageA", fonts.get(3));
	}

	@Test
	public void aWordNoFontHasGoesLetterByLetter() throws Exception {
		// đ (u+0111) is in neither font: the word "được" keeps the letters of each font, as before
		final var fonts = fonts("được");
		assertEquals("CoverageB", fonts.get(1));
		assertEquals("CoverageA", fonts.get(3));
	}

	/**
	 * A Japanese font before is passed over for a Latin font after it that has the whole word, when a Latin font
	 * before has some of its letters (2026-12-05): "Azərbaycan" came from the half-width letters of the Mincho.
	 */
	@Test
	public void aLatinWordPassesOverAJapaneseFont() throws Exception {
		assertEquals(List.of("CoverageB"), fonts("Azərbaycan", "CoverageA", "IPAexMincho", "CoverageB").stream()
				.distinct().toList());
		// No Latin font after has it all: the Japanese font, as before
		assertEquals(List.of("IPAexMincho"), fonts("Azərbaycan", "CoverageA", "IPAexMincho").stream().distinct()
				.toList());
	}

	/** A word the fonts before do not have at all stays in the Japanese font: the one the author put first, or a lone ə. */
	@Test
	public void aJapaneseFontFirstKeepsTheWord() throws Exception {
		assertEquals(List.of("IPAexMincho"), fonts("Azərbaycan", "IPAexMincho", "CoverageB").stream().distinct()
				.toList());
		assertEquals(List.of("IPAexMincho"), fonts("ə", "CoverageA", "IPAexMincho", "CoverageB"));
	}

	/**
	 * The word joiner and the invisible operators show nothing even when a font of the list has them (2026-12-05):
	 * CoverageB's is a box 600 wide, as Noto Serif's U+2060 that widened a book's page numbers. The joiner, which a line
	 * looks at to break, comes from the space font; an operator belongs to the glyph before it (2027-01-01).
	 */
	@Test
	public void theWordJoinerIsInvisible() throws Exception {
		final var letter = new Glyph("CoverageB", 1);
		final var space = new Glyph("SPACE", 1);
		assertEquals(List.of(letter, letter, space, letter, letter), glyphs("ab\u2060cd", "CoverageB"));
		assertEquals(List.of(new Glyph("CoverageB", 2), letter), glyphs("x\u2062y", "CoverageB"));
		assertEquals(List.of(space, letter), glyphs("\u2062y", "CoverageB"));
	}
}
