package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/**
 * A variable font declared with a range of weights ({@code font-weight: 200 700}) gets a static instance at each step
 * of the range (2026-12-01). Only the first weight had an instance, so a document declaring {@code 100 900} (Vercel's
 * Geist) was drawn at 100 for every weight, bold synthesized.
 */
public class FontFaceWeightRangeTest {
	private static final File FONT = new File("src/test/resources/mulish/Mulish-VariableFont_wght.ttf");

	private static final FontPolicyList EMBEDDED = new FontPolicyList(
			new FontPolicyList.FontPolicy[] { FontPolicyList.FontPolicy.EMBEDDED });

	private static FontStyle style(final FontStyle.Weight weight) {
		return new FontStyleImpl(FontFamilyList.create("Range"), 12, FontStyle.Style.NORMAL, weight,
				FontStyle.Direction.LTR, EMBEDDED, FontFeatureSet.EMPTY, true, true, FontStyle.TextOrientation.MIXED,
				net.zamasoft.pdfg2d.font.FontSource.NORMAL_WIDTH_CLASS, null);
	}

	private static FontFace face(final FontStyle.Weight min, final FontStyle.Weight max) {
		final FontFace face = new FontFace();
		face.fontFamily = FontFamilyList.create("Range");
		face.fontWeight = min;
		face.fontWeightMax = max;
		face.src = new FileSource(FONT);
		return face;
	}

	private static TreeSet<Integer> weights(final FontSource[] sources) {
		final TreeSet<Integer> weights = new TreeSet<>();
		for (final FontSource source : sources) {
			weights.add((int) source.getWeight().w);
		}
		return weights;
	}

	@Test
	public void eachStepOfTheRangeHasAnInstance() throws Exception {
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			manager.addFontFace(face(FontStyle.Weight.W_200, FontStyle.Weight.W_700));
			assertEquals(new TreeSet<>(List.of(200, 300, 400, 500, 600, 700)),
					weights(manager.lookup(style(FontStyle.Weight.W_400))));
			assertEquals(FontStyle.Weight.W_700, manager.lookup(style(FontStyle.Weight.W_700))[0].getWeight());
			assertEquals(FontStyle.Weight.W_700, manager.lookup(style(FontStyle.Weight.W_900))[0].getWeight(),
					"above the range: its top");
			assertEquals(FontStyle.Weight.W_200, manager.lookup(style(FontStyle.Weight.W_100))[0].getWeight(),
					"below the range: its bottom");
		}
	}

	@Test
	public void aSingleWeightHasOneInstance() throws Exception {
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			manager.addFontFace(face(FontStyle.Weight.W_700, null));
			assertEquals(new TreeSet<>(List.of(700)), weights(manager.lookup(style(FontStyle.Weight.W_400))));
		}
	}
}
