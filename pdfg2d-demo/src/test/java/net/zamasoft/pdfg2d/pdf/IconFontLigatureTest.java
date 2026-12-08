package net.zamasoft.pdfg2d.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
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
import net.zamasoft.pdfg2d.pdf.font.PDFFontSourceManager;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/**
 * A font made like an icon font (2026-11-29, ligature-icons.ttf from make-ligature-icons.py): its letters are a single
 * point, and GSUB {@code rlig} joins a+b+c and b+d. Material Icons is made so ({@code navigate_before}); its names were
 * printed in the next font, because an empty glyph did not count as one the font has, {@code rlig} was not read and a
 * ligature of three components needed a shorter one on the way.
 */
public class IconFontLigatureTest {
	private static final String ICONS = "LigatureIcons";

	/** One glyph: its font and its characters. */
	private record Glyph(String font, int chars) {
	}

	private static List<Glyph> shape(final String s) throws Exception {
		return shape("ligature-icons.ttf", s);
	}

	private static List<Glyph> shape(final String file, final String s) throws Exception {
		final var fsm = new PDFFontSourceManager();
		final var face = new FontFace();
		face.src = new FileSource(DemoUtils.getResourceFile(file));
		face.fontFamily = FontFamilyList.create("LigatureIcons");
		fsm.addFontFace(face);
		final FontManager fontManager = new PDFWriterImpl(new StreamFragmentedOutput(new ByteArrayOutputStream()),
				PDFParams.createDefault().withFontSourceManager(fsm)).getFontManager();
		final List<Glyph> glyphs = new ArrayList<>();
		final var shaper = fontManager.getTextShaper();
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
		shaper.fontStyle(new FontStyleImpl(FontFamilyList.create("LigatureIcons"), 100, Style.NORMAL, Weight.W_400,
				Direction.LTR, TextLayoutHandler.DEFAULT_FONT_POLICY));
		final char[] text = s.toCharArray();
		shaper.characters(0, text, 0, text.length);
		shaper.close();
		return glyphs;
	}

	@Test
	public void requiredLigatureOfThreeEmptyLetters() throws Exception {
		final var abc = shape("abc");
		assertEquals(1, abc.size(), abc::toString);
		assertEquals(ICONS, abc.get(0).font());
		assertEquals(3, abc.get(0).chars());
	}

	@Test
	public void requiredLigatureOfTwo() throws Exception {
		final var bd = shape("bd");
		assertEquals(List.of(new Glyph(ICONS, 2)), bd);
	}

	@Test
	public void ligaturesSideBySide() throws Exception {
		final var glyphs = shape("abcbd");
		assertEquals(List.of(new Glyph(ICONS, 3), new Glyph(ICONS, 2)), glyphs);
	}

	/**
	 * The same ligatures in an extension lookup (GSUB type 7), as Material Symbols has them (2026-12-08, real-site
	 * round 21: ap-siken.com's note_alt and calculate were printed as names).
	 */
	@Test
	public void requiredLigaturesInAnExtensionLookup() throws Exception {
		final var glyphs = shape("ligature-icons-ext.ttf", "abcbd");
		assertEquals(2, glyphs.size(), glyphs::toString);
		assertEquals(3, glyphs.get(0).chars());
		assertEquals(2, glyphs.get(1).chars());
	}

	@Test
	public void anEmptyLetterOfNoLigatureStillFallsBack() throws Exception {
		// x is empty and joins nothing: the next font draws it, as for a font whose kanji are all empty
		final var x = shape("x");
		assertEquals(1, x.size());
		assertNotEquals(ICONS, x.get(0).font());
	}
}
