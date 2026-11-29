package net.zamasoft.pdfg2d.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.demo.DemoUtils;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.pdf.font.cid.embedded.SystemEmbeddedCIDFontSource;

/**
 * A font read through AWT (all-system-fonts, font-dir) is found by its family name in Japanese, Chinese and Korean too,
 * and has the weight and italic its name says (2026-11-29). Only the default locale's family was an alias, so
 * {@code font-family: 游明朝} found nothing under the embedded font policy, and every such font was 500 upright, so
 * Yu Gothic's normal weight took YuGothic-Bold.
 */
public class SystemFontNameTest {
	@Test
	public void localizedFamilyNamesAreAliases() throws Exception {
		final java.awt.Font awt;
		try (InputStream in = new FileInputStream(DemoUtils.getResourceFile("ipaexm.ttf"))) {
			awt = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, in);
		}
		final var source = new SystemEmbeddedCIDFontSource(awt);
		final var aliases = Arrays.asList(source.getAliases());
		assertTrue(aliases.contains("IPAexMincho"), aliases::toString);
		assertTrue(aliases.contains("IPAex明朝"), aliases::toString);
		assertEquals(Weight.W_400, source.getWeight());
		assertEquals(false, source.isItalic());
	}

	@Test
	public void weightsOfStyleNames() throws Exception {
		final var weightOfStyle = Class.forName("net.zamasoft.pdfg2d.pdf.font.cid.SystemCIDFontSource")
				.getDeclaredMethod("weightOfStyle", String.class);
		weightOfStyle.setAccessible(true);
		final String[][] cases = { { "", "W_400" }, { "regular", "W_400" }, { "bold", "W_700" },
				{ "light", "W_300" }, { "semilight", "W_300" }, { "medium", "W_500" }, { "semibold", "W_600" },
				{ "demi", "W_600" }, { "extrabold", "W_800" }, { "black", "W_900" }, { "thin", "W_100" },
				{ "extralight", "W_200" }, { "bolditalic", "W_700" } };
		for (final String[] c : cases) {
			assertEquals(Weight.valueOf(c[1]), weightOfStyle.invoke(null, c[0]), c[0]);
		}
	}
}
