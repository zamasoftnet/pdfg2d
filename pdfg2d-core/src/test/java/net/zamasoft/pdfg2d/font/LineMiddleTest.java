package net.zamasoft.pdfg2d.font;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.otf.OpenTypeFontSource;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontListMetrics;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.TextOrientation;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;

/**
 * Where the middle of a line of a font is (2027-01-01). Half of the line-height is above it. A font that asks for more
 * than an em, like the Japanese Noto with 1.16 em and 0.288 em, has its ascent and descent scaled to the em, and their
 * middle is not that of the font.
 */
class LineMiddleTest {
	private static final File FONT = new File("src/test/resources/no-postscript-name.ttf");

	@AfterAll
	static void release() {
		OpenTypeFontSource.release(FONT);
	}

	private static FontMetrics metrics(final int ascent, final int descent, final int xHeight, final Direction direction)
			throws Exception {
		final FontStyle style = new FontStyleImpl(FontFamilyList.SERIF, 10, FontStyle.Style.NORMAL,
				FontStyle.Weight.W_400, direction, FontPolicyList.FONT_POLICY_CORE_CID_KEYED_VALUE,
				FontFeatureSet.EMPTY, true, true, TextOrientation.MIXED, FontSource.NORMAL_WIDTH_CLASS, null);
		return new FontMetricsImpl(null, new FontSourceWrapper(new OpenTypeFontSource(FONT, 0, Direction.LTR)) {
			@Override
			public short getAscent() {
				return (short) ascent;
			}

			@Override
			public short getDescent() {
				return (short) descent;
			}

			@Override
			public short getXHeight() {
				return (short) xHeight;
			}

			@Override
			public double getMiddle() {
				return (ascent - descent) / 2.0;
			}
		}, style);
	}

	@Test
	void theMiddleIsThatOfTheFontsOwnHeights() throws Exception {
		assertEquals(4.36, metrics(1160, 288, 540, Direction.LTR).getMiddle(), 1e-6);
		assertEquals(3.3, metrics(880, 220, 540, Direction.LTR).getMiddle(), 1e-6);
	}

	@Test
	void anEmAroundTheMiddleIsInsideTheHeights() throws Exception {
		final FontMetrics noto = metrics(1160, 288, 540, Direction.LTR);
		assertEquals(9.36, noto.getAscent(), 1e-6);
		assertEquals(10 * 288 / 1448.0, noto.getDescent(), 1e-6);
	}

	/** The middle of a vertical line is that of its characters. */
	@Test
	void aVerticalLineHasItsMiddleAtTheBaseline() throws Exception {
		assertEquals(0, metrics(1160, 288, 540, Direction.TB).getMiddle(), 0);
	}

	@Test
	void aListTakesItsFirstFont() throws Exception {
		final var list = new FontListMetrics(new FontMetrics[] { metrics(880, 220, 400, Direction.LTR),
				metrics(1160, 288, 540, Direction.LTR) });
		assertEquals(3.3, list.getMiddle(), 1e-6);
		assertEquals(4, list.getXHeight(), 1e-6);
	}
}
