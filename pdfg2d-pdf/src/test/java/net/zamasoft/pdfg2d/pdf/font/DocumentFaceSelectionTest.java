package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Font;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.font.FontFile;
import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamily;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList.FontPolicy;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.TextOrientation;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.FontStyleImpl;
import net.zamasoft.pdfg2d.gc.font.UnicodeRange;
import net.zamasoft.pdfg2d.gc.font.UnicodeRangeList;
import net.zamasoft.pdfg2d.gc.font.util.FontUtils;
import net.zamasoft.pdfg2d.pdf.font.util.MultimapUtils;
import net.zamasoft.zstream.resolver.protocol.file.FileSource;
import net.zamasoft.zstream.resolver.protocol.stream.StreamSource;

/**
 * The MongoDB documentation page read 27 CJK faces, 72MB, and timed out (2026-12-07).
 * A document family keeps precisely its former top-score group, independent of lookup order.
 */
public class DocumentFaceSelectionTest {
	private static final File STATIC = new File("src/test/resources/ipaexm-novert2500.ttf");
	private static final File VARIABLE = new File("src/test/resources/mulish/Mulish-VariableFont_wght.ttf");
	private static final FontPolicyList EMBEDDED = new FontPolicyList(new FontPolicy[] { FontPolicy.EMBEDDED });
	private static final String FAMILY = "Document Face";

	private static FontStyle style(final Weight weight) {
		return style(FAMILY, weight, Style.NORMAL, 5, Direction.LTR, TextOrientation.MIXED, EMBEDDED);
	}

	private static FontStyle style(final String family, final Weight weight, final Style style, final int width,
			final Direction direction, final TextOrientation orientation, final FontPolicyList policy) {
		return new FontStyleImpl(FontFamilyList.create(family), 12, style, weight, direction, policy,
				FontFeatureSet.EMPTY, true, true, orientation, width, null);
	}

	private static FontFace face(final String id, final Weight weight, final File file, final List<String> reads) {
		final FontFace face = new FontFace();
		face.fontFamily = FontFamilyList.create(FAMILY);
		face.fontWeight = weight;
		face.loader = (pending, reader) -> {
			reads.add(id);
			pending.src = new FileSource(file);
			try {
				reader.read(pending);
				return true;
			} catch (final IOException e) {
				throw new IllegalStateException(e);
			}
		};
		return face;
	}

	private static List<Weight> weights(final FontSource[] fonts) {
		return Arrays.stream(fonts).map(FontSource::getWeight).toList();
	}

	@Test
	public void staticFacesAreReadOnlyIfTheirBoundsCanWinAndLookupOrderDoesNotMatter() throws Exception {
		for (final boolean boldFirst : new boolean[] { true, false }) {
			final List<String> reads = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				for (final Weight weight : List.of(Weight.W_300, Weight.W_700, Weight.W_500, Weight.W_400)) {
					manager.addFontFace(face(weight.name(), weight, STATIC, reads));
				}
				final Weight first = boldFirst ? Weight.W_700 : Weight.W_500;
				final Weight second = boldFirst ? Weight.W_500 : Weight.W_700;
				final FontSource[] selected = manager.lookup(style(first));
				assertEquals(List.of(first), weights(selected));
				assertEquals(List.of(first.name(), "W_400"), reads);
				assertEquals(List.of(second), weights(manager.lookup(style(second))));
				assertEquals(List.of(first.name(), "W_400", second.name()), reads);
				final List<FontSource> family = new ArrayList<>();
				manager.lookupFamily(style(first), new FontFamily(FAMILY), family);
				assertEquals(List.of(selected[0]), family);
				assertSame(selected[0], manager.lookup(style(first))[0]);
			}
		}
	}

	/**
	 * An upright face whose sources are all URLs cannot become italic, so an italic style does not read it to rule it
	 * out (2026-12-07: an em in the MongoDB documentation page would read the 9 upright weights of each CJK family).
	 * A face that may be local() still may.
	 */
	@Test
	public void uprightUrlFacesAreNotReadForAnItalicStyle() throws Exception {
		for (final boolean mayBeLocal : new boolean[] { false, true }) {
			final List<String> reads = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				for (final Weight weight : List.of(Weight.W_300, Weight.W_700, Weight.W_900)) {
					final FontFace face = face(weight.name(), weight, STATIC, reads);
					face.mayBeLocal = mayBeLocal;
					manager.addFontFace(face);
				}
				final FontSource[] fonts = manager.lookup(style(FAMILY, Weight.W_300, Style.ITALIC, 5, Direction.LTR,
						TextOrientation.MIXED, EMBEDDED));
				assertEquals(List.of(Weight.W_300), weights(fonts));
				assertEquals(mayBeLocal ? List.of("W_300", "W_700", "W_900") : List.of("W_300"), reads);
			}
		}
	}

	/**
	 * A URL face with a range from 400 can give only the weights of its range; a face that may be local() may give its
	 * font's own weight, any (2026-12-07).
	 */
	@Test
	public void aUrlRangeFromFourHundredIsBoundedByItsRange() throws Exception {
		for (final boolean mayBeLocal : new boolean[] { false, true }) {
			final List<String> reads = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				final FontFace range = face("range", Weight.W_400, STATIC, reads);
				range.fontWeightMax = Weight.W_500;
				range.mayBeLocal = mayBeLocal;
				manager.addFontFace(range);
				final FontFace bold = face("bold", Weight.W_700, STATIC, reads);
				bold.mayBeLocal = mayBeLocal;
				manager.addFontFace(bold);
				assertEquals(List.of(Weight.W_700), weights(manager.lookup(style(Weight.W_900))));
				assertEquals(mayBeLocal ? List.of("range", "bold") : List.of("bold"), reads);
			}
		}
	}

	@Test
	public void equalDistancesAndUnicodeSubsetsKeepDeclarationOrder() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			final FontFace upper = face("upper", Weight.W_500, STATIC, reads);
			upper.unicodeRange = new UnicodeRangeList(new UnicodeRange[] { new UnicodeRange(0x2500, 0x2500) });
			final FontFace lower = face("lower", Weight.W_300, STATIC, reads);
			lower.unicodeRange = new UnicodeRangeList(new UnicodeRange[] { new UnicodeRange(0x3042, 0x3042) });
			manager.addFontFace(upper);
			manager.addFontFace(lower);
			manager.addFontFace(face("far", Weight.W_700, STATIC, reads));
			final FontSource[] fonts = manager.lookup(style(Weight.W_400));
			assertEquals(List.of(Weight.W_500, Weight.W_300), weights(fonts));
			assertEquals(List.of("upper", "lower"), reads);
			assertTrue(fonts[0].canDisplay(0x2500));
			assertFalse(fonts[0].canDisplay(0x3042));
			assertTrue(fonts[1].canDisplay(0x3042));
		}
	}

	@Test
	public void aStaticDefaultDescriptorDoesNotHideACloserFace() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			manager.addFontFace(face("default", Weight.W_400, STATIC, reads));
			manager.addFontFace(face("near", Weight.W_500, STATIC, reads));
			manager.addFontFace(face("far", Weight.W_300, STATIC, reads));
			assertEquals(List.of(Weight.W_500), weights(manager.lookup(style(Weight.W_700))));
			assertEquals(List.of("default", "near"), reads);
		}
	}

	@Test
	public void aFailedBestFaceIsNeverRetriedOrReplacedByAnotherWeight() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			final FontFace broken = face("broken", Weight.W_700, STATIC, reads);
			broken.loader = (pending, reader) -> {
				reads.add("broken");
				throw new IllegalStateException("unavailable");
			};
			manager.addFontFace(broken);
			manager.addFontFace(face("default", Weight.W_400, STATIC, reads));
			assertEquals(List.of(), weights(manager.lookup(style(Weight.W_700))));
			// The default face is declared below the broken one and stays out unread
			assertEquals(List.of("broken"), reads);
			assertEquals(List.of(Weight.W_400), weights(manager.lookup(style(Weight.W_400))));
			for (int i = 0; i < 3; ++i) {
				final List<FontSource> fonts = new ArrayList<>();
				manager.lookupFamily(style(Weight.W_700), new FontFamily(FAMILY), fonts);
				assertEquals(List.of(), fonts);
			}
			assertEquals(List.of("broken", "default"), reads);
		}
	}

	/**
	 * A face that cannot be read does not keep out a readable face that declares the same descriptors: Genericons
	 * declares three faces alike, EOT, WOFF and SVG, and only the WOFF one can be read (2026-12-07). The two others
	 * might have been variable fonts with a bold instance, and the search icon of nba.com, in a bold style, had no font.
	 * Chrome ranks faces by their descriptors and tries the other faces of the same rank.
	 */
	@Test
	public void aFailedFaceDoesNotHideAReadableFaceOfItsOwnRank() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			for (final String id : List.of("eot", "woff", "svg")) {
				final FontFace face = face(id, Weight.W_400, STATIC, reads);
				face.mayBeLocal = false;
				if (!id.equals("woff")) {
					face.loader = (pending, reader) -> {
						reads.add(id);
						return false;
					};
				}
				manager.addFontFace(face);
			}
			assertEquals(List.of(Weight.W_400), weights(manager.lookup(style(Weight.W_700))));
			assertEquals(List.of("eot", "woff", "svg"), reads);
			assertEquals(List.of(Weight.W_400), weights(manager.lookup(style(Weight.W_400))));
			assertEquals(List.of("eot", "woff", "svg"), reads);
		}
	}

	private static FontFace failing(final String id, final Weight weight, final List<String> reads) {
		final FontFace face = face(id, weight, STATIC, reads);
		face.mayBeLocal = false;
		face.loader = (pending, reader) -> {
			reads.add(id);
			return false;
		};
		return face;
	}

	/**
	 * A failed face stops the reads only at its declared rank (2026-12-07, found in review): counted by its bound, a
	 * broken 400 face, which might have been a variable font with a bold instance, kept a bold style from reading the
	 * 600 face, and the family drew nothing, unless a lookup of 600 had read that face first.
	 */
	@Test
	public void aFailedFaceDoesNotStopTheReadsOfAFaceDeclaredAboveIt() throws Exception {
		for (final boolean boldFirst : new boolean[] { true, false }) {
			final List<String> reads = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				manager.addFontFace(failing("broken", Weight.W_400, reads));
				final FontFace semibold = face("semibold", Weight.W_600, STATIC, reads);
				semibold.mayBeLocal = false;
				manager.addFontFace(semibold);
				final Weight first = boldFirst ? Weight.W_700 : Weight.W_600;
				final Weight second = boldFirst ? Weight.W_600 : Weight.W_700;
				assertEquals(List.of(Weight.W_600), weights(manager.lookup(style(first))));
				assertEquals(List.of(Weight.W_600), weights(manager.lookup(style(second))));
				assertEquals(List.of("broken", "semibold"), reads);
			}
		}
	}

	/**
	 * Each face declared below a failed face is kept out on its own, also when another lookup has read it and when its
	 * score ties (2026-12-07, found in review): a bold style drew the 500 face after a lookup of 500 had read it, beside
	 * or instead of the 500 instance of the variable face that declares 700 as the broken face does.
	 */
	@Test
	public void aFaceDeclaredBelowAFailedFaceStaysOutWhateverTheLookupOrder() throws Exception {
		for (final boolean mediumFirst : new boolean[] { true, false }) {
			final List<String> reads = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				manager.addFontFace(failing("broken", Weight.W_700, reads));
				final FontFace variable = face("variable", Weight.W_700, VARIABLE, reads);
				variable.mayBeLocal = false;
				variable.variationSettings = Map.of("wght", 500.0);
				manager.addFontFace(variable);
				final FontFace medium = face("medium", Weight.W_500, STATIC, reads);
				medium.mayBeLocal = false;
				manager.addFontFace(medium);
				FontSource instance = null;
				if (mediumFirst) {
					// Both faces have a 500 here, the variable one first
					final FontSource[] both = manager.lookup(style(Weight.W_500));
					assertEquals(List.of(Weight.W_500, Weight.W_500), weights(both));
					assertEquals(List.of("variable", "medium"), reads);
					instance = both[0];
				}
				final FontSource[] bold = manager.lookup(style(Weight.W_700));
				assertEquals(List.of(Weight.W_500), weights(bold));
				assertEquals(1, instances(manager).size());
				if (mediumFirst) {
					assertSame(instance, bold[0]);
				}
				assertEquals(mediumFirst ? List.of("variable", "medium", "broken") : List.of("broken", "variable"), reads);
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static List<File> instances(final PDFFontSourceManager manager) throws Exception {
		final Field field = PDFFontSourceManager.class.getDeclaredField("instanceFiles");
		field.setAccessible(true);
		return List.copyOf((List<File>) field.get(manager));
	}

	@SuppressWarnings("unchecked")
	private static List<File> retained(final PDFFontSourceManager manager) throws Exception {
		final Field field = PDFFontSourceManager.class.getDeclaredField("retainedFonts");
		field.setAccessible(true);
		return ((List<FontFile>) field.get(manager)).stream().map(FontFile::getSfntFile).toList();
	}

	@Test
	public void variableDefaultsAndRangesCreateOnlyAskedInstancesAndKeepSourceIdentity() throws Exception {
		for (final boolean range : new boolean[] { false, true }) {
			final List<String> reads = new ArrayList<>();
			final List<File> made = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				final FontFace face = face("variable", range ? Weight.W_100 : Weight.W_400, VARIABLE, reads);
				if (range) {
					face.fontWeightMax = Weight.W_900;
				}
				manager.addFontFace(face);
				final FontSource[] bold = manager.lookup(style(Weight.W_700));
				assertEquals(List.of(Weight.W_700), weights(bold));
				assertEquals(1, instances(manager).size());
				assertEquals(List.of(Weight.W_300), weights(manager.lookup(style(Weight.W_300))));
				assertEquals(2, instances(manager).size());
				final List<FontSource> again = new ArrayList<>();
				manager.lookupFamily(style(Weight.W_700), new FontFamily(FAMILY), again);
				assertEquals(List.of(bold[0]), again);
				assertSame(bold[0], manager.lookup(style(Weight.W_700))[0]);
				assertEquals(List.of("variable"), reads);
				made.addAll(instances(manager));
				assertEquals(2, made.stream().filter(File::isFile).count());
			}
			assertEquals(List.of(), made.stream().filter(File::exists).toList());
		}
	}

	@Test
	public void explicitAxisOverridesTheWeightRangeAndSingleWeightStaysSingle() throws Exception {
		for (final boolean explicit : new boolean[] { false, true }) {
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				final FontFace face = face("variable", Weight.W_500, VARIABLE, new ArrayList<>());
				if (explicit) {
					face.fontWeightMax = Weight.W_900;
					face.variationSettings = Map.of("wght", 730.0);
				}
				manager.addFontFace(face);
				final Weight expected = explicit ? Weight.W_700 : Weight.W_500;
				assertEquals(List.of(expected), weights(manager.lookup(style(Weight.W_300))));
				assertEquals(List.of(expected), weights(manager.lookup(style(Weight.W_900))));
				assertEquals(1, instances(manager).size());
			}
		}
	}

	@Test
	public void losingVariableFaceIsProbedButCreatesNoInstances() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			manager.addFontFace(face("variable", Weight.W_400, VARIABLE, reads));
			final FontFace italic = face("italic", Weight.W_700, STATIC, reads);
			italic.fontStyle = Style.ITALIC;
			manager.addFontFace(italic);
			assertEquals(List.of(Weight.W_700), weights(manager.lookup(style(FAMILY, Weight.W_700, Style.ITALIC,
					5, Direction.LTR, TextOrientation.MIXED, EMBEDDED))));
			assertEquals(0, instances(manager).size());
			assertEquals(List.of("variable", "italic"), reads);
		}
	}

	@Test
	public void italicThenWeightThenWidthDetermineTheTopGroup() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			final FontFace wide = face("wide", Weight.W_700, STATIC, reads);
			wide.widthClass = 7;
			final FontFace narrow = face("narrow", Weight.W_700, STATIC, reads);
			narrow.widthClass = 3;
			final FontFace italic = face("italic", Weight.W_300, STATIC, reads);
			italic.fontStyle = Style.ITALIC;
			manager.addFontFace(wide);
			manager.addFontFace(narrow);
			manager.addFontFace(italic);
			final FontSource[] normal = manager.lookup(style(Weight.W_700));
			assertEquals(1, normal.length);
			assertEquals(3, normal[0].getWidthClass());
			assertEquals(List.of("narrow"), reads);
			final FontSource[] slanted = manager.lookup(style(FAMILY, Weight.W_700, Style.ITALIC, 7,
					Direction.LTR, TextOrientation.MIXED, EMBEDDED));
			assertEquals(List.of(Weight.W_300), weights(slanted));
			assertTrue(slanted[0].isItalic());
			assertEquals(List.of(Weight.W_700), weights(manager.lookup(style(Weight.W_700))));
		}
	}

	@Test
	public void localFacesUseTheInstalledAttributesAndAreReadEvenWhenTheyLose() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			final FontFace local = face("local", Weight.W_400, STATIC, reads);
			local.local = new Font("Dialog", Font.BOLD | Font.ITALIC, 12);
			local.loader = (pending, reader) -> {
				reads.add("local");
				try {
					reader.read(pending);
					return true;
				} catch (final IOException e) {
					throw new IllegalStateException(e);
				}
			};
			manager.addFontFace(local);
			manager.addFontFace(face("regular", Weight.W_700, STATIC, reads));
			assertEquals(List.of(Weight.W_700), weights(manager.lookup(style(Weight.W_700))));
			assertEquals(List.of("local", "regular"), reads);
			final FontSource[] italic = manager.lookup(style(FAMILY, Weight.W_700, Style.ITALIC, 5,
					Direction.LTR, TextOrientation.MIXED, EMBEDDED));
			assertEquals(1, italic.length);
			assertTrue(italic[0].isItalic());
			assertEquals(Weight.W_700, italic[0].getWeight());
		}
	}

	@Test
	public void verticalAndHorizontalLookupsShareTheSelectedInstance() throws Exception {
		final List<String> reads = new ArrayList<>();
		try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
			manager.addFontFace(face("unused", Weight.W_300, STATIC, reads));
			manager.addFontFace(face("variable", Weight.W_400, VARIABLE, reads));
			final FontStyle upright = style(FAMILY, Weight.W_700, Style.NORMAL, 5, Direction.TB,
					TextOrientation.UPRIGHT, EMBEDDED);
			final List<FontSource> fonts = new ArrayList<>();
			manager.lookupFamily(upright, new FontFamily(FAMILY), fonts);
			assertEquals(List.of(Direction.TB), fonts.stream().map(FontSource::getDirection).toList());
			manager.lookupHorizontalForUpright(upright, new FontFamily(FAMILY), fonts);
			assertEquals(List.of(Direction.TB, Direction.LTR), fonts.stream().map(FontSource::getDirection).toList());
			assertArrayEquals(fonts.toArray(FontSource[]::new), manager.lookup(upright));
			assertArrayEquals(fonts.toArray(FontSource[]::new), manager.lookup(style(FAMILY, Weight.W_700,
					Style.NORMAL, 5, Direction.TB, TextOrientation.MIXED, EMBEDDED)));
			final FontSource[] sideways = manager.lookup(style(FAMILY, Weight.W_700, Style.NORMAL, 5,
					Direction.TB, TextOrientation.SIDEWAYS, EMBEDDED));
			assertEquals(1, sideways.length);
			assertSame(fonts.get(1), sideways[0]);
			assertEquals(1, instances(manager).size());
			assertEquals(List.of("variable"), reads);
		}
	}

	@Test
	public void documentTypesAndOutsidePolicyUseTheExistingPolicyOrder() throws Exception {
		final FontPolicyList policy = new FontPolicyList(new FontPolicy[] { FontPolicy.CORE, FontPolicy.CID_IDENTITY });
		for (final boolean outside : new boolean[] { false, true }) {
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, outside)) {
				manager.addFontFace(face("chosen", Weight.W_700, STATIC, new ArrayList<>()));
				manager.addFontFace(face("other", Weight.W_300, STATIC, new ArrayList<>()));
				final FontSource[] fonts = manager.lookup(style(FAMILY, Weight.W_700, Style.NORMAL, 5,
						Direction.LTR, TextOrientation.MIXED, policy));
				assertEquals(List.of(Weight.W_700), weights(fonts));
				assertEquals(outside ? PDFFontSource.Type.EMBEDDED : PDFFontSource.Type.CID_IDENTITY,
						((PDFFontSource) fonts[0]).getType());
			}
		}
	}

	@Test
	public void anAliasUsesTheSourceNameAndStrictMatchingStillRejectsIt() throws Exception {
		for (final boolean strict : new boolean[] { false, true }) {
			final List<String> reads = new ArrayList<>();
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(strict, true)) {
				final FontFace face = face("aliased", Weight.W_700, STATIC, reads);
				face.fontFamily = new FontFamilyList(new FontFamily(FAMILY), new FontFamily("Alias"));
				manager.addFontFace(face);
				final FontSource[] alias = manager.lookup(style("Alias", Weight.W_700, Style.NORMAL, 5,
						Direction.LTR, TextOrientation.MIXED, EMBEDDED));
				assertEquals(strict ? 0 : 1, alias.length);
				final FontSource[] primary = manager.lookup(style(Weight.W_700));
				if (!strict) {
					assertSame(alias[0], primary[0]);
				}
				assertEquals(List.of("aliased"), reads);
			}
		}
	}

	private static final class InstalledManager extends PDFFontSourceManager {
		void add(final FontSource source) {
			this.allFonts.add(source);
			MultimapUtils.putDirect(this.nameToFonts, FontUtils.normalizeName(source.getFontName()), source);
		}
	}

	@Test
	public void installedFamiliesKeepEveryCandidateAndTheOriginalOrder() throws Exception {
		try (final InstalledManager manager = new InstalledManager()) {
			final List<FontSource> all = new ArrayList<>();
			for (final Weight weight : List.of(Weight.W_300, Weight.W_700, Weight.W_500, Weight.W_400)) {
				final FontFace face = new FontFace();
				face.fontFamily = FontFamilyList.create(FAMILY);
				face.fontWeight = weight;
				final List<FontSource> sources = new ArrayList<>();
				FontLoader.readTTF(sources, face, FontLoader.Type.EMBEDDED, STATIC, 0, null);
				final FontSource horizontal = sources.stream().filter(s -> s.getDirection() == Direction.LTR)
						.findFirst().orElseThrow();
				manager.add(horizontal);
				all.add(horizontal);
			}
			assertArrayEquals(new FontSource[] { all.get(1), all.get(2), all.get(3), all.get(0) },
					manager.lookup(style(Weight.W_700)));
			assertArrayEquals(new FontSource[] { all.get(3), all.get(0), all.get(2), all.get(1) },
					manager.lookup(style(Weight.W_400)));
			assertArrayEquals(new FontSource[] { all.get(2), all.get(3), all.get(0), all.get(1) },
					manager.lookup(style(Weight.W_500)));
			manager.genericToFamily.put("serif", FontFamilyList.create(FAMILY));
			final FontStyle generic = new FontStyleImpl(new FontFamilyList(FontFamily.SERIF_VALUE), 12, Style.NORMAL,
					Weight.W_400, Direction.LTR, EMBEDDED);
			assertArrayEquals(manager.lookup(style(Weight.W_400)), manager.lookup(generic));
		}
	}

	/** Builds an uncompressed WOFF from the fixture so the decoded sfnt has an observable lifetime. */
	private static byte[] woff() throws IOException {
		final byte[] ttf = Files.readAllBytes(VARIABLE.toPath());
		final ByteBuffer input = ByteBuffer.wrap(ttf);
		final int tables = Short.toUnsignedInt(input.getShort(4));
		final int directoryEnd = 44 + 20 * tables;
		int length = directoryEnd;
		for (int i = 0; i < tables; ++i) {
			length += (input.getInt(12 + 16 * i + 12) + 3) & ~3;
		}
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (final DataOutputStream out = new DataOutputStream(bytes)) {
			out.writeInt(0x774F4646);
			out.writeInt(input.getInt(0));
			out.writeInt(length);
			out.writeShort(tables);
			out.writeShort(0);
			out.writeInt(12 + 16 * tables + length - directoryEnd);
			out.writeShort(1);
			out.writeShort(0);
			for (int i = 0; i < 5; ++i) {
				out.writeInt(0);
			}
			int offset = directoryEnd;
			for (int i = 0; i < tables; ++i) {
				final int base = 12 + 16 * i;
				final int size = input.getInt(base + 12);
				out.writeInt(input.getInt(base));
				out.writeInt(offset);
				out.writeInt(size);
				out.writeInt(size);
				out.writeInt(input.getInt(base + 4));
				offset += (size + 3) & ~3;
			}
			for (int i = 0; i < tables; ++i) {
				final int base = 12 + 16 * i;
				final int size = input.getInt(base + 12);
				out.write(ttf, input.getInt(base + 8), size);
				for (int pad = size; (pad & 3) != 0; ++pad) {
					out.writeByte(0);
				}
			}
		}
		return bytes.toByteArray();
	}

	@Test
	public void decodedVariableSfntLivesUntilCloseAndReadsAndInstancesAreLoggedOnce() throws Exception {
		final byte[] woff = woff();
		final List<String> log = new ArrayList<>();
		final Logger logger = Logger.getLogger(PDFFontSourceManager.class.getName());
		final Level previous = logger.getLevel();
		final long thread = Thread.currentThread().threadId();
		final Handler handler = new Handler() {
			@Override public void publish(final LogRecord record) {
				if (record.getLongThreadID() == thread) {
					log.add(record.getMessage());
				}
			}
			@Override public void flush() { }
			@Override public void close() { }
		};
		handler.setLevel(Level.FINE);
		logger.addHandler(handler);
		logger.setLevel(Level.FINE);
		final List<File> made = new ArrayList<>();
		try {
			try (final PDFFontSourceManager manager = new PDFFontSourceManager(true, true)) {
				final FontFace face = new FontFace();
				face.fontFamily = FontFamilyList.create(FAMILY);
				face.loader = (pending, reader) -> {
					try (final var in = new ByteArrayInputStream(woff)) {
						pending.src = new StreamSource(URI.create("https://example.invalid/variable.woff"), in,
								"font/woff", woff.length);
						reader.read(pending);
						return true;
					} catch (final IOException e) {
						throw new IllegalStateException(e);
					}
				};
				manager.addFontFace(face);
				manager.lookup(style(Weight.W_700));
				assertEquals(1, retained(manager).size());
				assertTrue(retained(manager).get(0).isFile());
				manager.lookup(style(Weight.W_300));
				manager.lookupFamily(style(Weight.W_700), new FontFamily(FAMILY), new ArrayList<>());
				made.addAll(manager.uriToFile.values());
				made.addAll(retained(manager));
				made.addAll(instances(manager));
				assertEquals(4, made.size());
			}
			assertEquals(List.of(), made.stream().filter(File::exists).toList());
			final List<String> faces = log.stream().filter(s -> s.startsWith("font-face family=")).toList();
			assertEquals(1, faces.size());
			assertTrue(faces.get(0).contains("bytes=" + woff.length));
			assertTrue(faces.get(0).contains("style=NORMAL") && faces.get(0).contains("success=true")
					&& faces.get(0).contains("ms=") && faces.get(0).contains("source=https://example.invalid/variable.woff"));
			assertEquals(2, log.stream().filter(s -> s.startsWith("font-instance family=")).count());
		} finally {
			logger.removeHandler(handler);
			logger.setLevel(previous);
		}
	}
}
