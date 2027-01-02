package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.geom.Rectangle2D;
import java.io.File;
import java.nio.file.Files;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.FontFile;
import net.zamasoft.pdfg2d.font.VariableFontInstancer;
import net.zamasoft.pdfg2d.font.table.Table;
import net.zamasoft.pdfg2d.font.table.XmtxTable;

/** What the bold of a variable font is, against the instance that fontTools makes of it (2027-01-01). */
public class VariableFontInstanceTest {
	private static final File MULISH = new File("src/test/resources/mulish/Mulish-VariableFont_wght.ttf");

	private static final int I_ACUTE = 87, A = 1, A_ACUTE = 242;

	@Test
	public void boldGlyphs() throws Exception {
		final File instance = VariableFontInstancer.instantiate(MULISH, Map.of("wght", 700.0));
		try (var font = new FontFile(instance).getFont()) {
			// The accent is moved from 118 to 142, past what a byte holds: it stood 256 to the left
			final Rectangle2D accented = font.getGlyph(I_ACUTE).path().getBounds2D();
			assertEquals(78, accented.getMinX());
			assertEquals(346, accented.getMaxX());
			// The font says how its weights are spread (avar), which was not read
			final XmtxTable widths = (XmtxTable) font.getTable(Table.HMTX);
			assertEquals(750, widths.getAdvanceWidth(A));
			assertEquals(620, widths.getAdvanceWidth(A_ACUTE));
		} finally {
			Files.deleteIfExists(instance.toPath());
		}
	}
}
