package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.FontSourceWrapper;
import net.zamasoft.pdfg2d.font.LineMetrics;
import net.zamasoft.pdfg2d.font.otf.OpenTypeFontSource;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamily;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.pdf.params.PDFParams.Compression;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;

/**
 * What a font asks for the height of a line (2027-01-02): the ascent, the descent and the line gap of hhea, or of OS/2
 * where the font says so, as browsers read them; and what the font settings say instead.
 */
public class LineMetricsTest {
	private static final File SANS = new File("../pdfg2d-core/src/test/resources/sansjp-vorg-subset.otf");
	private static final FontPolicyList CORE = new FontPolicyList(
			new FontPolicyList.FontPolicy[] { FontPolicyList.FontPolicy.CORE });
	private static final FontPolicyList EMBEDDED = new FontPolicyList(
			new FontPolicyList.FontPolicy[] { FontPolicyList.FontPolicy.EMBEDDED });

	@TempDir
	Path dir;

	private static LineMetrics metrics(final int ascent, final int descent, final int gap) {
		return new LineMetrics((short) ascent, (short) descent, (short) gap);
	}

	/** The font with a line gap in hhea and in OS/2, which is to be read or not. */
	private File font(final int hheaGap, final int typoGap, final boolean useTypo) throws Exception {
		final ByteBuffer font = ByteBuffer.wrap(Files.readAllBytes(SANS.toPath()));
		for (int i = 0; i < font.getShort(4); ++i) {
			final int entry = 12 + i * 16, offset = font.getInt(entry + 8);
			switch (new String(font.array(), entry, 4, StandardCharsets.US_ASCII)) {
			case "hhea" -> font.putShort(offset + 8, (short) hheaGap);
			case "OS/2" -> {
				font.putShort(offset + 62, (short) (font.getShort(offset + 62) & ~0x80 | (useTypo ? 0x80 : 0)));
				font.putShort(offset + 72, (short) typoGap);
			}
			default -> {
			}
			}
		}
		final File file = this.dir.resolve("font-" + hheaGap + "-" + typoGap + useTypo + ".otf").toFile();
		Files.write(file.toPath(), font.array());
		return file;
	}

	private static List<FontSource> read(final File file, final FontFace face) throws Exception {
		final List<FontSource> sources = new ArrayList<>();
		FontLoader.readTTF(sources, face, FontLoader.Type.EMBEDDED, file, 0, new HashMap<>());
		return sources;
	}

	@Test
	public void metricsOfTheFont() throws Exception {
		final Object[][] cases = { { 90, 50, false, metrics(1160, 288, 90) }, { 90, 50, true, metrics(880, 120, 50) },
				// A font cannot pull its lines together
				{ -100, 50, false, metrics(1160, 288, 0) }, { 90, -50, true, metrics(880, 120, 0) } };
		for (final Object[] test : cases) {
			final File file = this.font((int) test[0], (int) test[1], (boolean) test[2]);
			final List<FontSource> sources = read(file, new FontFace());
			for (final FontSource source : sources) {
				assertEquals(test[3], source.getLineMetrics());
			}
			// The index keeps them
			final File db = this.dir.resolve(file.getName() + ".db").toFile();
			final FontIndex index = new FontIndex(db);
			index.put(file, "key", 1, sources);
			index.save();
			final List<FontSource> restored = new FontIndex(db).lookup(file, "key");
			assertEquals(sources.size(), restored.size());
			for (final FontSource source : restored) {
				assertEquals(test[3], source.getLineMetrics());
			}
			OpenTypeFontSource.release(file);
		}
	}

	private ConfigurablePDFFontSourceManager settings(final String fonts) throws Exception {
		final File file = Files.createTempFile(this.dir, "fonts", ".xml").toFile();
		Files.writeString(file.toPath(), "<fonts><cid-fonts>" + fonts + "</cid-fonts></fonts>");
		return new ConfigurablePDFFontSourceManager(new FileSource(file));
	}

	private static FontFamilyList families(final String names) {
		return new FontFamilyList(Stream.of(names.split(",")).map(name -> FontFamily.create(name.replace("'", "")))
				.toArray(FontFamily[]::new));
	}

	private static FontSource lookup(final ConfigurablePDFFontSourceManager fonts, final String family,
			final FontPolicyList policy) {
		return fonts.lookup(new FontStyleImpl(families(family), 12, FontStyle.Style.NORMAL,
				FontStyle.Weight.W_400, FontStyle.Direction.LTR, policy, FontFeatureSet.EMPTY, true, true,
				FontStyle.TextOrientation.MIXED, FontSource.NORMAL_WIDTH_CLASS, null))[0];
	}

	/**
	 * A page names a font of Windows that is not here (2027-01-02): what is found next has the lines of that font, as they
	 * were where the page was written. An alias of such a name needs no numbers of its own.
	 */
	@Test
	public void linesOfAFontThatIsNotHere() throws Exception {
		final File file = this.font(90, 50, false);
		final ConfigurablePDFFontSourceManager fonts = this.settings("<font-file src='" + file.toURI()
				+ "' types='embedded' name='Own'><alias name='ＭＳ 明朝'/><alias name='Meiryo' line-metrics='1000 200 30'/></font-file>"
				+ "<font-file src='" + file.toURI() + "' types='embedded' name='Next'/></cid-fonts><generic-fonts><serif font-family='Own,Next'/>"
				+ "</generic-fonts><cid-fonts>");
		final LineMetrics own = metrics(1160, 288, 90), yu = metrics(880, 222, 500), ms = metrics(859, 141, 0);
		final Object[][] cases = { { "Own", own }, { "'Yu Gothic',Own", yu }, { "'游ゴシック Medium',Own", yu }, { "yugothic,Own", yu },
				{ "Unknown,Own", own }, { "'Yu Gothic',Unknown,Own", yu }, { "Unknown,'Yu Gothic',Own", yu },
				// The first of them is the one that would have been taken there
				{ "'Yu Gothic','MS Gothic',Own", yu }, { "'MS Gothic','Yu Gothic',Own", ms }, { "'HG丸ｺﾞｼｯｸM-PRO',Own", ms },
				// A name that is here in another font
				{ "'ＭＳ 明朝'", ms }, { "'Yu Mincho','ＭＳ 明朝'", yu }, { "Meiryo", metrics(1000, 200, 30) }, { "'Yu Mincho',Meiryo", yu },
				{ "'Yu Gothic',serif", yu }, { "serif", own } };
		for (final Object[] test : cases) {
			final FontSource source = lookup(fonts, (String) test[0], EMBEDDED);
			assertEquals(test[1], source.getLineMetrics(), (String) test[0]);
			assertEquals(1160, source.getAscent());
		}
		// What comes after the font found is itself again, and a generic family stands for the name with all its fonts
		final FontSource own1 = lookup(fonts, "Own", EMBEDDED);
		FontSource[] found = all(fonts, "'Yu Gothic',Own,Next", FontStyle.Direction.LTR);
		assertEquals(List.of(yu, own), List.of(found[0].getLineMetrics(), found[1].getLineMetrics()));
		assertSame(own1, ((StandInFontSource) found[0]).getSource());
		found = all(fonts, "'Yu Mincho','ＭＳ 明朝',Next", FontStyle.Direction.LTR);
		assertSame(own1, ((StandInFontSource) found[0]).getSource());
		assertEquals(List.of(yu, own), List.of(found[0].getLineMetrics(), found[1].getLineMetrics()));
		found = all(fonts, "'Yu Gothic',serif", FontStyle.Direction.LTR);
		assertEquals(List.of(yu, yu), List.of(found[0].getLineMetrics(), found[1].getLineMetrics()));
		// Upright vertical text takes the vertical fonts and then the others, each once
		found = all(fonts, "'Yu Gothic',serif", FontStyle.Direction.TB);
		assertEquals(4, found.length);
		for (final FontSource source : found) {
			assertEquals(yu, source.getLineMetrics());
		}
		// The same with fonts of the document's own; a name after the font found says nothing about it
		try (final var manager = new FontManagerImpl(fonts)) {
			manager.localdb = new PDFFontSourceManager();
			for (final Object[] test : new Object[][] { { "'Yu Gothic',serif", yu, 4 }, { "Own,'Yu Gothic'", own, 2 } }) {
				final var metrics = manager.getFontListMetrics(style((String) test[0], FontStyle.Direction.TB));
				for (int i = 0; i < (int) test[2]; ++i) {
					assertEquals(test[1], metrics.getFontMetrics(i).getFontSource().getLineMetrics(), (String) test[0] + i);
				}
			}
		}
		OpenTypeFontSource.release(file);
	}

	/** The emoji pictures of a generic family are not a font of a PDF: they stay as they are among those that stand in. */
	@Test
	public void picturesOfEmojiStandForNothing() {
		final FontSource pictures = new FontSourceWrapper(null) {
			private static final long serialVersionUID = 1L;
		};
		final FontSource letters = new StandInFontSource(null, metrics(1160, 288, 90));
		final List<FontSource> fonts = new ArrayList<>();
		final StandIns standIns = new StandIns();
		standIns.family(FontFamily.create("Yu Gothic"), fonts, 0);
		fonts.addAll(List.of(pictures, letters));
		standIns.family(FontFamily.create("sans-serif"), fonts, 0);
		assertSame(pictures, fonts.get(0));
		assertEquals(metrics(880, 222, 500), fonts.get(1).getLineMetrics());
	}

	private static FontSource[] all(final ConfigurablePDFFontSourceManager fonts, final String family,
			final FontStyle.Direction direction) {
		return fonts.lookup(style(family, direction));
	}

	private static FontStyle style(final String family, final FontStyle.Direction direction) {
		return new FontStyleImpl(families(family), 12, FontStyle.Style.NORMAL, FontStyle.Weight.W_400, direction, EMBEDDED,
				FontFeatureSet.EMPTY, true, true, FontStyle.TextOrientation.UPRIGHT, FontSource.NORMAL_WIDTH_CLASS, null);
	}

	@Test
	public void metricsOfTheSettings() throws Exception {
		final File file = this.font(90, 50, false);
		final ConfigurablePDFFontSourceManager fonts = this.settings("<font-file src='" + file.toURI()
				+ "' types='embedded' name='Own' line-metrics='1000 200 30'>"
				+ "<alias name='Same'/><alias name='Other' line-metrics='859 141 0'/>"
				+ "<alias name='Another' line-metrics='859 141 0'/><alias name='Third' line-metrics='920 250 0'/></font-file>"
				+ "<font-file src='" + file.toURI() + "' types='embedded' name='Next'><alias name='Plain'/></font-file>");
		final FontSource own = lookup(fonts, "Own", EMBEDDED);
		assertEquals(metrics(1000, 200, 30), own.getLineMetrics());
		// What draws the letters is the font's still
		assertEquals(1160, own.getAscent());
		assertSame(own, lookup(fonts, "Same", EMBEDDED));
		for (final String name : new String[] { "Other", "Another" }) {
			final StandInFontSource other = assertInstanceOf(StandInFontSource.class, lookup(fonts, name, EMBEDDED));
			assertEquals(metrics(859, 141, 0), other.getLineMetrics());
			assertSame(own, other.getSource());
			assertEquals(PDFFontSource.Type.EMBEDDED, other.getType());
		}
		assertEquals(metrics(920, 250, 0), lookup(fonts, "Third", EMBEDDED).getLineMetrics());
		// The names of one font say nothing of the next
		assertEquals(metrics(1160, 288, 90), lookup(fonts, "Plain", EMBEDDED).getLineMetrics());
		OpenTypeFontSource.release(file);
	}

	@Test
	public void metricsOfTheCoreFonts() {
		final var fonts = (ConfigurablePDFFontSourceManager) ConfigurablePDFFontSourceManager.getDefaultFontSourceManager();
		// Those of Times New Roman, Arial and Courier New, which the browser takes for them
		assertEquals(metrics(891, 216, 42), lookup(fonts, "Times-Roman", CORE).getLineMetrics());
		assertEquals(metrics(905, 212, 33), lookup(fonts, "Helvetica", CORE).getLineMetrics());
		assertEquals(metrics(833, 300, 0), lookup(fonts, "Courier", CORE).getLineMetrics());
	}

	/** In the file a font is there once, under whatever name the document has it. */
	@Test
	public void standInIsTheFontInTheFile() throws Exception {
		final File file = this.font(90, 50, false);
		final ConfigurablePDFFontSourceManager fonts = this.settings("<font-file src='" + file.toURI()
				+ "' types='embedded' name='Own'><alias name='Other' line-metrics='859 141 0'/></font-file>");
		final var buffer = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(buffer);
		try (final var pdf = new PDFWriterImpl(builder, PDFParams.createDefault().withCompression(Compression.NONE))) {
			try (final var page = pdf.nextPage(100, 100)) {
				assertSame(pdf.useFont(lookup(fonts, "Own", EMBEDDED)), pdf.useFont(lookup(fonts, "Other", EMBEDDED)));
			}
		}
		OpenTypeFontSource.release(file);
	}
}
