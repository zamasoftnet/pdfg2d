package net.zamasoft.pdfg2d.gc.text;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import net.zamasoft.pdfg2d.font.Font;
import net.zamasoft.pdfg2d.gc.font.FontFeatureSet;

/**
 * The contextual forms of the Arabic script within a word (2026-11-30): each letter takes its initial, medial, final
 * or isolated form from its joining type and its neighbours' (Unicode's ArabicShaping.txt, 16.0, the Arabic blocks),
 * and the form's OpenType feature ({@code init}, {@code medi}, {@code fina}, {@code isol}) is turned on for that
 * letter, so the font's single substitutions give the joined glyph and its required ligatures ({@code rlig}, as
 * lam-alef), which fonts key on the joined forms, are found.
 *
 * <p>
 * A letter takes the font's own form when the font substitutes it for the feature (a simple font such as BBC's), else the
 * presentation form (U+FB50 to U+FEFF) when the font has it: Noto Sans Arabic, the default of the server, builds its forms
 * from dotless skeletons, dots and contextual lookups that are not read here, and it has every presentation form of the
 * basic letters and of Persian and Urdu, lam-alef included. Letters with neither (some of Pashto's) stay as they are.
 * </p>
 *
 * <p>
 * Nothing gave the forms before: Arabic, Persian, Urdu and Pashto came out letter by letter in every font read here,
 * the default ones included. Kept simple on purpose (the full shaping stays out, docs/TEXT_PIPELINE_REDESIGN.md): the
 * forms are found within the characters given at once (a word; an element boundary inside a word ends the joining),
 * marks are transparent, and mark positioning, kashida and Mongolian and Adlam (whose joining is not this or whose
 * letters are beyond the BMP) are left out. Syriac and N'Ko join the same way (2026-12-01): their letters came out
 * isolated in Noto Sans Syriac and Noto Sans NKo; they have no presentation forms, so only the font's own forms
 * serve.
 * </p>
 */
public final class ArabicJoining {
	/** No form: not a letter of the Arabic blocks that joins, or a transparent mark. */
	public static final byte NONE = 0;

	public static final byte ISOL = 1, INIT = 2, MEDI = 3, FINA = 4;

	/** Joining types: non-joining, right-joining, dual-joining, left-joining, join-causing, transparent. */
	private static final byte U = 0, R = 1, D = 2, L = 3, C = 4, T = 5;

	/**
	 * The ranges of the Arabic, Syriac and N'Ko blocks whose joining type is not U (generated from
	 * ArabicShaping-16.0.0.txt; Syriac and N'Ko added 2026-12-01).
	 */
	private static final int[] STARTS = {
			0x0620, 0x0622, 0x0626, 0x0627, 0x0628, 0x0629, 0x062A, 0x062F, 0x0633, 0x0640, 0x0641, 0x0648, 0x0649,
			0x066E, 0x0671, 0x0675, 0x0678, 0x0688, 0x069A, 0x06C0, 0x06C1, 0x06C3, 0x06CC, 0x06CD, 0x06CE, 0x06CF,
			0x06D0, 0x06D2, 0x06D5, 0x06EE, 0x06FA, 0x06FF, 0x0710, 0x0712, 0x0715, 0x071A, 0x071E, 0x071F, 0x0728,
			0x0729, 0x072A, 0x072B, 0x072C, 0x072D, 0x072F, 0x074D, 0x074E, 0x0759, 0x075C, 0x076B, 0x076D, 0x0771,
			0x0772, 0x0773, 0x0775, 0x0778, 0x077A, 0x07CA, 0x07FA, 0x0860, 0x0862, 0x0867, 0x0868, 0x0869, 0x0870,
			0x0883, 0x0886, 0x0889, 0x088E, 0x08A0, 0x08AA, 0x08AE, 0x08AF, 0x08B1, 0x08B3, 0x08B9, 0x08BA };

	private static final int[] ENDS = {
			0x0620, 0x0625, 0x0626, 0x0627, 0x0628, 0x0629, 0x062E, 0x0632, 0x063F, 0x0640, 0x0647, 0x0648, 0x064A,
			0x066F, 0x0673, 0x0677, 0x0687, 0x0699, 0x06BF, 0x06C0, 0x06C2, 0x06CB, 0x06CC, 0x06CD, 0x06CE, 0x06CF,
			0x06D1, 0x06D3, 0x06D5, 0x06EF, 0x06FC, 0x06FF, 0x0710, 0x0714, 0x0719, 0x071D, 0x071E, 0x0727, 0x0728,
			0x0729, 0x072A, 0x072B, 0x072C, 0x072E, 0x072F, 0x074D, 0x0758, 0x075B, 0x076A, 0x076C, 0x0770, 0x0771,
			0x0772, 0x0774, 0x0777, 0x0779, 0x077F, 0x07EA, 0x07FA, 0x0860, 0x0865, 0x0867, 0x0868, 0x086A, 0x0882,
			0x0885, 0x0886, 0x088D, 0x088E, 0x08A9, 0x08AC, 0x08AE, 0x08B0, 0x08B2, 0x08B8, 0x08B9, 0x08C8 };

	private static final byte[] KINDS = {
			D, R, D, R, D, R, D, R, D, C, D, R, D, D, R, R, D, R, D, R, D, R, D, R, D, R, D, R, R, R, D, D, R, D, R,
			D, R, D, R, D, R, D, R, D, R, R, D, R, D, R, D, R, D, R, D, R, D, D, C, D, D, R, D, R, R, C, D, D, R, D,
			R, R, D, R, D, R, D };

	private static final int[] TAGS = { 0, FontFeatureSet.packTag("isol"), FontFeatureSet.packTag("init"),
			FontFeatureSet.packTag("medi"), FontFeatureSet.packTag("fina") };

	/** Each form's feature alone, to ask a font whether it has the form ({@link Font#substitutes}). */
	private static final FontFeatureSet[] FORM_ONLY = new FontFeatureSet[TAGS.length];

	/** The presentation forms of single letters, by {@code letter << 3 | form}. */
	private static final Map<Integer, Integer> PRESENTATION = new HashMap<>();

	/** The lam-alef presentation ligatures, by {@code alef << 3 | form} (ISOL after an initial lam, FINA after a medial one). */
	private static final Map<Integer, Integer> LAM_ALEF = new HashMap<>();

	static {
		for (int i = 1; i < TAGS.length; ++i) {
			FORM_ONLY[i] = FontFeatureSet.of(new int[] { TAGS[i] }, new int[] { 1 });
		}
		// Read from the character names and the compatibility mappings of the presentation forms
		final String[] suffixes = { null, " ISOLATED FORM", " INITIAL FORM", " MEDIAL FORM", " FINAL FORM" };
		for (int cp = 0xFB50; cp <= 0xFEFC; ++cp) {
			if (cp > 0xFDFF && cp < 0xFE70) {
				continue;
			}
			final String name = Character.getName(cp);
			if (name == null) {
				continue;
			}
			for (byte form = ISOL; form <= FINA; ++form) {
				if (!name.endsWith(suffixes[form])) {
					continue;
				}
				final String base = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFKC);
				if (base.length() == 1) {
					PRESENTATION.putIfAbsent(base.charAt(0) << 3 | form, cp);
				} else if (base.length() == 2 && base.charAt(0) == 0x0644 && name.startsWith("ARABIC LIGATURE LAM WITH ALEF")) {
					LAM_ALEF.putIfAbsent(base.charAt(1) << 3 | form, cp);
				}
			}
		}
	}

	private ArabicJoining() {
		// utility
	}

	private static byte joiningType(final char c) {
		if (c == 0x200D) {
			return C;
		}
		if (c == 0x200C) {
			return U;
		}
		if (c >= 0x0600 && c <= 0x08FF) {
			int lo = 0, hi = STARTS.length - 1;
			while (lo <= hi) {
				final int mid = (lo + hi) >>> 1;
				if (c < STARTS[mid]) {
					hi = mid - 1;
				} else if (c > ENDS[mid]) {
					lo = mid + 1;
				} else {
					return KINDS[mid];
				}
			}
		}
		final int type = Character.getType(c);
		return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT ? T : U;
	}

	/**
	 * @return whether any of the characters is a letter of the Arabic blocks (a cheap test before {@link #forms})
	 */
	public static boolean hasJoining(final char[] ch, final int off, final int len) {
		for (int i = off; i < off + len; ++i) {
			if (ch[i] >= 0x0620 && ch[i] <= 0x08FF) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Gives each character its form, within these characters only.
	 *
	 * @param out the forms, {@code len} of them from 0
	 */
	public static void forms(final char[] ch, final int off, final int len, final byte[] out) {
		final byte[] types = new byte[len];
		for (int i = 0; i < len; ++i) {
			types[i] = joiningType(ch[off + i]);
		}
		// whether the character before (after) each, transparent ones skipped, joins towards it
		final boolean[] fromBefore = new boolean[len];
		byte before = U;
		for (int i = 0; i < len; ++i) {
			fromBefore[i] = before == D || before == L || before == C;
			if (types[i] != T) {
				before = types[i];
			}
		}
		byte after = U;
		for (int i = len - 1; i >= 0; --i) {
			final boolean fromAfter = after == D || after == R || after == C;
			if (types[i] != T) {
				after = types[i];
			}
			out[i] = switch (types[i]) {
			case D -> fromBefore[i] ? fromAfter ? MEDI : FINA : fromAfter ? INIT : ISOL;
			case R -> fromBefore[i] ? FINA : ISOL;
			case L -> fromAfter ? INIT : ISOL;
			default -> NONE;
			};
		}
	}

	/**
	 * The glyph of a letter in a form: the font's own form when the font substitutes the letter for the form's feature,
	 * else the presentation form when the font has it (drawn for the letter, which it stands for in the text), else the
	 * letter as it is. The missing-glyph font keeps the letter: it draws the code point's box, and a presentation form
	 * put the presentation form's box and code point in the PDF (2026-11-30, Uyghur without an Arabic font).
	 *
	 * @param base  the font style's features
	 * @param cache the feature sets of this text
	 */
	public static int glyph(final Font font, final int c, final byte form, final FontFeatureSet base,
			final FeatureCache cache) {
		if (form == NONE || font.isMissingGlyphFont()) {
			return font.toGID(c, base);
		}
		if (font.substitutes(c, FORM_ONLY[form])) {
			return font.toGID(c, cache.get(base, form));
		}
		final Integer presentation = PRESENTATION.get(c << 3 | form);
		if (presentation != null && font.getFontSource().canDisplay(presentation)) {
			return font.toGID(presentation, c, base);
		}
		return font.toGID(c, base);
	}

	/**
	 * The lam-alef ligature of a lam and the alef after it as the font's presentation form, for a font whose own lookups
	 * gave none (its forms are presentation forms, {@link #glyph}); -1 if they do not make one.
	 *
	 * @param lam     the character before
	 * @param lamForm its form
	 * @param alef    this character
	 * @param form    its form
	 */
	public static int lamAlef(final Font font, final int lam, final byte lamForm, final int alef, final byte form,
			final FontFeatureSet base) {
		if (lam != 0x0644 || form != FINA || lamForm != INIT && lamForm != MEDI || font.isMissingGlyphFont()) {
			return -1;
		}
		final Integer ligature = LAM_ALEF.get(alef << 3 | (lamForm == INIT ? ISOL : FINA));
		if (ligature == null || !font.getFontSource().canDisplay(ligature)) {
			return -1;
		}
		return font.toGID(ligature, alef, base);
	}

	/**
	 * The feature sets with a form's feature on, for one base set at a time (the font style's).
	 */
	public static final class FeatureCache {
		private FontFeatureSet base;

		private final FontFeatureSet[] sets = new FontFeatureSet[5];

		/**
		 * @return {@code base} with the form's feature on, {@code base} itself for {@link #NONE}
		 */
		public FontFeatureSet get(final FontFeatureSet base, final byte form) {
			if (form == NONE) {
				return base;
			}
			if (base != this.base) {
				this.base = base;
				Arrays.fill(this.sets, null);
			}
			FontFeatureSet set = this.sets[form];
			if (set == null) {
				this.sets[form] = set = base.override(FontFeatureSet.of(new int[] { TAGS[form] }, new int[] { 1 }));
			}
			return set;
		}
	}
}
