package net.zamasoft.pdfg2d.gc.text.breaking.impl;

import java.lang.Character.UnicodeBlock;

import net.zamasoft.pdfg2d.gc.text.breaking.TextBreakingRules;

/**
 * Japanese hyphenation rules.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class JapaneseBreakingRules implements TextBreakingRules {
	/**
	 * JLREQ Appendix A cl-01.  Unicode's punctuation category is not sufficient:
	 * quotation marks such as U+2018 and U+00AB are {@code Pi}, not {@code Ps}.
	 */
	private static final String JLREQ_OPENING_BRACKETS = "‘“（〔［｛〈《「『【⦅〘〖«〝";

	/**
	 * JLREQ Appendix A cl-02.  U+2019, U+201D and U+00BB are {@code Pf}, not
	 * {@code Pe}, so list the class explicitly for line-start prohibition.
	 */
	private static final String JLREQ_CLOSING_BRACKETS = "’”）〕］｝〉》」』】⦆〙〗»〟";

	/**
	 * The {@code Pf} quotation marks of cl-02. They close a quotation, but they
	 * are also the apostrophe: between letters, {@code Darcy’s} is one word and
	 * must not break after the mark (UAX #14 LB19). The ASCII branch of
	 * {@link #requiresAfter(char)} already does this for {@code U+0027}, because
	 * every ASCII letter and mark there requires a letter after it; these live
	 * above {@code U+00FF} and fell through to "no character required".
	 */
	private static final String JLREQ_CLOSING_QUOTES = "’”»›";

	private static final CharacterSet ASCII = new BitSetCharacterSet(
			"#$%&*+-/0123456789=@ABCDEFGHIJKLMNOPQRSTUVWXYZ\\^_abcdefghijklmnopqrstuvwxyz|~");

	/**
	 * Half-width alphanumeric characters, and the characters that make words in scripts written with spaces between
	 * words ({@link #isWordCharacter(char)}).
	 */
	private static final CharacterSet LATIN_OR_DIGIT = c -> {
		if (c > 0xFF) {
			return isWordCharacter(c);
		}
		if (c > 0x7F) {
			return true;
		}
		return ASCII.contains(c);
	};

	/**
	 * Whether a character above U+00FF is a letter, mark or digit of a script written with spaces between words, or a
	 * currency symbol, a numero or a minus sign, which stay with the number beside them (UAX #14 LB25; 2026-12-29,
	 * measured round 149, modz.fr: 27,49€ in a narrow box was set on two lines, as only $, ¥ and £ counted), so
	 * that a line does not break inside the word (2026-11-25, a test with real web documents, copperpdf4
	 * docs/history/2026-11-25-realweb-test.md). Until then only Latin-1 counted: every character above it required
	 * nothing after it, and words in Latin Extended (Polish, Czech, Vietnamese), Greek, Cyrillic, Armenian, Hebrew,
	 * Arabic or an Indic script broke between any two letters, without a hyphen, even where the word fitted on the next
	 * line. Han, kana and hangul, the full-width forms, and the scripts written without spaces (Thai, Lao, Khmer,
	 * Myanmar) are not listed and keep breaking between characters.
	 *
	 * @param c a character above U+00FF
	 * @return {@code true} if the character belongs to a word
	 */
	static boolean isWordCharacter(final char c) {
		if (c == '\u2116' || c == '\u2212') {
			return true;
		}
		switch (Character.getType(c)) {
			case Character.CURRENCY_SYMBOL:
				return UnicodeBlock.of(c) != UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
			case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
					Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.NON_SPACING_MARK,
					Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.DECIMAL_DIGIT_NUMBER,
					Character.LETTER_NUMBER:
				break;
			default:
				return false;
		}
		final UnicodeBlock block = UnicodeBlock.of(c);
		if (block == UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS || block == UnicodeBlock.HIRAGANA
				|| block == UnicodeBlock.KATAKANA) {
			return false;
		}
		return switch (Character.UnicodeScript.of(c)) {
			case LATIN, GREEK, CYRILLIC, ARMENIAN, HEBREW, ARABIC, SYRIAC, THAANA, NKO, SAMARITAN, MANDAIC,
					DEVANAGARI, BENGALI, GURMUKHI, GUJARATI, ORIYA, TAMIL, TELUGU, KANNADA, MALAYALAM, SINHALA,
					GEORGIAN, ETHIOPIC, CHEROKEE, CANADIAN_ABORIGINAL, COPTIC, GLAGOLITIC, TIFINAGH, RUNIC, OGHAM,
					// combining diacritics written with those letters (the kana voicing marks are excluded above)
					INHERITED ->
				true;
			default -> false;
		};
	}

	/**
	 * Prohibited characters at the start of a line (SPEC JIS-X4051 8.1.1 + custom).
	 */
	private static final String GYOTO_KINSOKU = "～〜ヽヾゝゞ ー ァ ィ ゥ ェ ォ ッ ャ ュ ョ ヮ ヵ ヶ ぁ ぃ ぅ ぇ ぉ っ ゃ ゅ ょ ゎ ゕ ゖ ㇰ ㇱ ㇳ ㇲ ㇳ ㇴ ㇵ ㇶ ㇷ ㇸ ㇹ ㇺ ㇻ ㇼ ㇽ ㇾ ㇿ 々 〻\u3000・”"
			// JLREQ 3.1.7: kinsoku (line-breaking rules) prohibits hyphens (cl-03) at line start. Category Pd is not
			// handled by the switch, so list it explicitly (U+2010, U+2013, U+30A0; wave dash is already listed).
			+ "\u2010\u2013\u30A0";

	/**
	 * Exclude emphatic dots that are mistakenly treated as line-start prohibited.
	 */
	private static final String GYOTO_KINSOKU_EX = "\uFE45\uFE46"
			// JLREQ 3.1.7: inseparable characters (cl-08) are allowed at line start. Exclude horizontal ellipsis and
			// two dot leader from the blanket Po prohibition (the …… pair itself is inseparable via canSeparate=false).
			+ "\u2026\u2025";

	/**
	 * Line-start prohibition processing. SPEC JIS-X4051 7.3
	 * 
	 * @param c the character to check
	 * @return the character set required before the character
	 */
	protected CharacterSet requiresBefore(final char c) {
		// Line-start prohibition
		// JLREQ cl-08 treats 〳〵 and 〴〵 as two-character units. These
		// characters are Unicode Lm, but applying the generic Lm rule would
		// incorrectly bind 〵 to every preceding character.
		if (c == '〵') {
			return cc -> cc == '〳' || cc == '〴';
		}
		if (c == '〳' || c == '〴') {
			return CharacterSet.NOTHING;
		}
		if (JLREQ_CLOSING_BRACKETS.indexOf(c) != -1) {
			return CharacterSet.ALL;
		}
		if (GYOTO_KINSOKU.indexOf(c) != -1) {
			return CharacterSet.ALL;
		}
		if (GYOTO_KINSOKU_EX.indexOf(c) != -1) {
			return CharacterSet.NOTHING;
		}
		if (THAI_LAO_FOLLOWING_VOWELS.indexOf(c) != -1) {
			return CharacterSet.ALL;
		}
		final int type = Character.getType(c);

		return switch (type) {
			case Character.END_PUNCTUATION, Character.OTHER_PUNCTUATION, Character.MODIFIER_LETTER,
					Character.MODIFIER_SYMBOL ->
				// Characters required before closing parenthesis, delimiters, modifier letters,
				// or modifier symbols.
				CharacterSet.ALL;
			case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK ->
				// A combining mark stays with the letter before it (UAX #14 LB9, 2026-11-29). The marks of the scripts
				// written with spaces were kept by isWordCharacter; a Thai vowel or tone mark started a line on its own.
				CharacterSet.ALL;
			default -> CharacterSet.NOTHING;
		};
	}

	/**
	 * The Thai and Lao vowels written after the consonant as letters of their own (sara a, sara aa, sara am,
	 * lakkhangyao; Lao a, aa, am): a syllable does not start with them, so a line does not either (2026-11-29).
	 */
	private static final String THAI_LAO_FOLLOWING_VOWELS = "ะาำๅະາຳ";

	/**
	 * The letters that join the one after them: the Thai and Lao vowels written before the consonant they follow in
	 * speech (sara e, ae, o, ai maimuan, ai maimalai; Lao e, ei, o, ay, ai), the Khmer coeng and the Myanmar virama
	 * that stacks the next consonant (2026-11-29). A line ended after them, apart from their consonant.
	 */
	private static final String JOINS_NEXT = "เแโใไເແໂໃໄ្္";

	/**
	 * Line-end prohibition processing. SPEC JIS-X4051 7.4
	 * 
	 * @param c the character to check
	 * @return the character set required after the character
	 */
	protected CharacterSet requiresAfter(final char c) {
		if (JLREQ_OPENING_BRACKETS.indexOf(c) != -1) {
			return CharacterSet.ALL;
		}
		final int type = Character.getType(c);

		if (c <= 0xFF || LATIN_OR_DIGIT.contains(c)) {
			// Half-width alphanumeric
			switch (type) {
				case Character.START_PUNCTUATION:
					// Some character is required after an opening parenthesis.
					return CharacterSet.ALL;

				case Character.END_PUNCTUATION:
					// No character is required after a closing parenthesis.
					return CharacterSet.NOTHING;

				default:
					if (c == '\u0020' || c == '-' || c == '!' || c == '?') {
						// Can wrap after a delimiter.
						return CharacterSet.NOTHING;
					}
					// Alphanumeric characters require alphanumeric characters after them.
					return LATIN_OR_DIGIT;
			}
		} else {
			// Other characters
			switch (type) {
				case Character.START_PUNCTUATION:
					// Some character is required after an opening parenthesis.
					return CharacterSet.ALL;
			}
			if (JOINS_NEXT.indexOf(c) != -1) {
				return CharacterSet.ALL;
			}
			// Dash, etc.
			if (c == '─' || c == '“') {
				return CharacterSet.ALL;
			}
			if (JLREQ_CLOSING_QUOTES.indexOf(c) != -1) {
				// Apostrophe when a letter follows; a closing quote otherwise.
				// A space, a bracket or a kanji after the mark still breaks.
				return LATIN_OR_DIGIT;
			}
			// JLREQ 3.1.10: prohibit breaks between consecutive identical inseparable characters (cl-08)
			// (double em dash ——, double ellipsis ……, and ‥‥). ― (U+2015) is an implementation
			// extension per that note. Pairs of different characters may be split (Annex C.2).
			if (c == '—' || c == '…' || c == '‥' || c == '―') {
				return cc -> cc == c;
			}
		}
		return CharacterSet.NOTHING;
	}

	/**
	 * Marks that a line may start with after a hyphen, though they end no word: a printed address of
	 * {@code -%D8%A7-%D9%84} was one word, wider than the paper (2026-12-29, measured round 145, footballi.net).
	 */
	private static final String AFTER_HYPHEN = "%&#@*";

	@Override
	public boolean atomic(final char c1, final char c2) {
		if (c1 == '-' && AFTER_HYPHEN.indexOf(c2) != -1) {
			return false;
		}
		return noBreak(c1) || noBreak(c2) || this.requiresAfter(c1).contains(c2) || this.requiresBefore(c2).contains(c1);
	}

	/**
	 * A hyphen that does not stand behind a word is the sign of the number after it: -50% is not broken, 1234-5678 is
	 * (2026-12-29, as browsers do), and so are 100%-150% and 120\u20ac-350\u20ac.
	 */
	@Override
	public boolean atomic(final char before, final char c1, final char c2) {
		return this.atomic(c1, c2) || c1 == '-' && Character.isDigit(c2) && !LATIN_OR_DIGIT.contains(before);
	}

	/** WJ and GL bind on both sides even next to Japanese characters and inline objects (2026-12-27). */
	protected static boolean noBreak(final char c) {
		return c == '\u2060' || c == '\uFEFF' || c == '\u00A0' || c == '\u202F' || c == '\u2007';
	}

	@Override
	public boolean canSeparate(final char c1, final char c2) {
		if (Character.isWhitespace(c1) || Character.isWhitespace(c2)) {
			return c1 != '\u3000';
		}
		if (this.isCJK(c1) || this.isCJK(c2)) {
			return true;
		}
		return false;
	}

	/**
	 * Returns whether the given character belongs to a CJK Unicode block.
	 *
	 * @param c the character to test
	 * @return {@code true} if the character is a CJK character
	 */
	protected boolean isCJK(final char c) {
		final UnicodeBlock b = UnicodeBlock.of(c);
		if (b == null) {
			return true;
		}
		if (b == UnicodeBlock.CJK_COMPATIBILITY || b == UnicodeBlock.CJK_COMPATIBILITY_FORMS
				|| b == UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS || b == UnicodeBlock.CJK_RADICALS_SUPPLEMENT
				|| b == UnicodeBlock.CJK_STROKES || b == UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
				|| b == UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || b == UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
				|| b == UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
				|| b == UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_C
				|| b == UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_D || b == UnicodeBlock.HIRAGANA
				|| b == UnicodeBlock.KATAKANA || b == UnicodeBlock.KANBUN || b == UnicodeBlock.HANGUL_SYLLABLES
				|| b == UnicodeBlock.HANGUL_JAMO || b == UnicodeBlock.HANGUL_COMPATIBILITY_JAMO
				|| b == UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS) {
			return true;
		}
		return false;
	}
}
