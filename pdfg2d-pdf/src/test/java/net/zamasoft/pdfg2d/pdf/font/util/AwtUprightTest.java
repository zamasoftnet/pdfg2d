package net.zamasoft.pdfg2d.pdf.font.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Shape;
import java.awt.font.TextAttribute;
import java.awt.geom.Area;
import java.awt.image.BufferedImage;
import java.io.File;
import java.text.AttributedCharacterIterator.Attribute;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.DrawableFont;
import net.zamasoft.pdfg2d.font.FontMetricsImpl;
import net.zamasoft.pdfg2d.font.otf.OpenTypeFontSource;
import net.zamasoft.pdfg2d.g2d.gc.G2DGC;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.text.TextImpl;

/** Vertical text drawn by a font of AWT, as under an SVG filter. */
class AwtUprightTest {
	/** A font that has every vertical form. */
	private static final class Complete extends Font {
		private static final long serialVersionUID = 1L;

		Complete(final Map<TextAttribute, ?> attributes) {
			super(attributes);
		}

		@Override
		public boolean canDisplay(final char c) {
			return true;
		}

		@Override
		public Font deriveFont(final Map<? extends Attribute, ?> attributes) {
			return this;
		}
	}

	private static Area ink(final String cluster) throws Exception {
		final var source = new OpenTypeFontSource(new File("../pdfg2d-core/src/test/resources/pgothic-vert-subset.ttf"), 0,
				FontStyle.Direction.TB);
		final var font = (DrawableFont) source.createFont();
		final var style = new FontStyleImpl(FontFamilyList.SERIF, 20, FontStyle.Style.NORMAL, FontStyle.Weight.W_400,
				FontStyle.Direction.TB, FontPolicyList.FONT_POLICY_CORE_CID_KEYED_VALUE);
		final var text = new TextImpl(0, style, new FontMetricsImpl(s -> font, source, style));
		text.appendGlyph(cluster.toCharArray(), 0, (byte) cluster.length(), 1);
		text.pack();
		final var ink = new Area();
		final var graphics = new BufferedImage(100, 100, BufferedImage.TYPE_INT_ARGB).createGraphics();
		try {
			graphics.setColor(Color.BLACK);
			PDFFontUtils.drawAwtFont(new G2DGC(graphics, null) {
				@Override
				public void fill(final Shape shape) {
					ink.add(new Area(shape));
				}
			}, source, new Complete(Map.of(TextAttribute.FAMILY, Font.SERIF, TextAttribute.SIZE, 20f)), text);
		} finally {
			graphics.dispose();
		}
		return ink;
	}

	/** A full stop with a mark of direction behind it was not drawn: its vertical form is one character. */
	@Test
	void verticalFormBeforeAMarkOfDirection() throws Exception {
		final Area stop = ink("\u3002");
		assertFalse(stop.isEmpty());
		assertTrue(stop.equals(ink("\u3002\u200E")));
	}
}
