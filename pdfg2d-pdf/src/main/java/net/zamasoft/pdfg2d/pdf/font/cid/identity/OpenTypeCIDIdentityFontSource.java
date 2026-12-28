package net.zamasoft.pdfg2d.pdf.font.cid.identity;

import java.io.File;
import java.io.IOException;

import net.zamasoft.pdfg2d.font.BBox;
import net.zamasoft.pdfg2d.font.Font;
import net.zamasoft.pdfg2d.font.otf.OpenTypeFontSource;
import net.zamasoft.pdfg2d.font.table.GenericCmapFormat;
import net.zamasoft.pdfg2d.font.table.UvsCmapFormat;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.Panose;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.font.PDFFont;
import net.zamasoft.pdfg2d.pdf.font.cid.CIDFontSource;

/**
 * @author MIYABE Tatsuhiko
 * @version $Id: SystemExternalCIDFontFace.java,v 1.2 2005/06/10 12:46:30
 *          harumanx Exp $
 */
public class OpenTypeCIDIdentityFontSource extends OpenTypeFontSource implements CIDFontSource {
	private static final long serialVersionUID = 1L;

	public OpenTypeCIDIdentityFontSource(File ttfFont, int index, Direction direction) throws IOException {
		super(ttfFont, index, direction);
	}

	/**
	 * Reconstructs from the persistent font index (2026-08-01, see FontIndex).
	 * Performs no file I/O.
	 */
	public OpenTypeCIDIdentityFontSource(final File file, final int index, final Direction direction, final short upm,
			final BBox bbox, final String fontName, final String[] aliases,
			final boolean italic, final FontStyle.Weight weight,
			final Panose panose, final short ascent, final short descent,
			final short spaceAdvance, final GenericCmapFormat cmap,
			final UvsCmapFormat uvsCmap) {
		super(file, index, direction, upm, bbox, fontName, aliases, italic, weight, panose, ascent, descent,
				spaceAdvance, cmap, uvsCmap);
	}

	public Type getType() {
		return Type.CID_IDENTITY;
	}

	public PDFFont createFont(String name, ObjectRef fontRef) {
		return new OpenTypeCIDIdentityFont(this, name, fontRef);
	}

	public Font createFont() {
		return this.createFont(null, null);
	}
}
