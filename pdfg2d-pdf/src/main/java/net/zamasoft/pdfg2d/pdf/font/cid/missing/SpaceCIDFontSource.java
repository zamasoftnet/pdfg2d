package net.zamasoft.pdfg2d.pdf.font.cid.missing;

import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.text.Graphemes;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.font.PDFFont;

/**
 * 
 * @author MIYABE Tatsuhiko
 * @version $Id: GenericType0FontFace.java,v 1.2 2005/06/06 04:42:24 harumanx
 *          Exp $
 */
public class SpaceCIDFontSource extends MissingCIDFontSource {
	private static final long serialVersionUID = 1L;

	public static final SpaceCIDFontSource INSTANCES_LTR = new SpaceCIDFontSource(Direction.LTR);
	public static final SpaceCIDFontSource INSTANCES_TB = new SpaceCIDFontSource(Direction.TB);

	SpaceCIDFontSource(Direction direction) {
		super(direction);
	}

	public String getFontName() {
		return "SPACE";
	}

	public boolean canDisplay(int c) {
		switch (c) {
			// Control codes
			case 0x0000:
			case 0x000B:
			case 0x001C:
			case 0x001D:
			case 0x001E:
			case 0x001F:
				// Space characters
			case 0x007F:
			case 0x0020:
			case 0x00A0:
			case 0x2028:
			case 0x2029:
			case 0x202F:
				// Fixed-width spaces (U+2000..U+200A), medium mathematical space and
				// the ideographic space: drawn as nothing but with their proper
				// advance, so a stray THIN SPACE no longer falls to the missing
				// glyph font (2026-09-04, user report 281f for U+2009).
			case 0x2000:
			case 0x2001:
			case 0x2002:
			case 0x2003:
			case 0x2004:
			case 0x2005:
			case 0x2006:
			case 0x2007:
			case 0x2008:
			case 0x2009:
			case 0x200A:
			case 0x205F:
			case 0x3000:
				return true;
		}
		return isIgnorable(c);
	}

	/**
	 * The characters that Unicode asks to show as nothing where no font has them (Default_Ignorable_Code_Point, without
	 * the soft hyphen). A variation selector: the VS16 after an emoji (U+2764 U+FE0F) was a box of its own (2026-12-05).
	 * The bidi isolates, the grapheme joiner and the tags, six of which follow the black flag of Scotland: their boxes
	 * pushed the footer of datatables.net off the paper (2026-12-29).
	 */
	private static boolean isIgnorable(final int c) {
		if (c < 0x034F) {
			return false;
		}
		return c == 0x034F || c == 0x061C || c == 0x115F || c == 0x1160 || c == 0x17B4 || c == 0x17B5
				|| c >= 0x180B && c <= 0x180F || c >= 0x200B && c <= 0x200F || c >= 0x202A && c <= 0x202E
				|| c >= 0x2060 && c <= 0x206F || c == 0x3164 || Graphemes.selector(c) || c == 0xFEFF || c == 0xFFA0
				|| c >= 0xFFF0 && c <= 0xFFFB || c >= 0x1BCA0 && c <= 0x1BCA3 || c >= 0x1D173 && c <= 0x1D17A
				|| c >= 0xE0000 && c <= 0xE0FFF;
	}

	/**
	 * Whether this font takes the character before every font of a list (2026-12-05): the word joiner, the invisible
	 * mathematical operators and the line and paragraph separators. A font that has them may give them a visible
	 * width (Noto Serif and Noto Sans, 0.6em), where a browser shows nothing.
	 *
	 * @param c a character
	 * @return true for those characters
	 */
	public static boolean isInvisible(final int c) {
		return c == 0xFEFF || (c >= 0x2060 && c <= 0x2064) || c == 0x2028 || c == 0x2029;
	}

	public PDFFont createFont(String name, ObjectRef fontRef) {
		return new SpaceCIDFont(this, name, fontRef);
	}
}
