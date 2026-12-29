package net.zamasoft.pdfg2d.gc.text.breaking.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Words of scripts written with spaces between them do not break between their letters, also above U+00FF
 * (2026-11-25). Before, a word in Polish, Czech, Vietnamese, Greek, Russian, Armenian, Hebrew, Arabic or Hindi broke
 * anywhere; han, kana, hangul, the full-width forms and Thai still break between characters.
 */
public class JapaneseBreakingRulesWordTest {
	private static final JapaneseBreakingRules RULES = new JapaneseBreakingRules();

	/** Every two neighbours of each word are kept together. */
	private static void assertWhole(final String... words) {
		for (final String w : words) {
			for (int i = 0; i + 1 < w.length(); ++i) {
				final char a = w.charAt(i), b = w.charAt(i + 1);
				assertTrue(RULES.atomic(a, b),
						() -> String.format("%s: may break between U+%04X and U+%04X", w, (int) a, (int) b));
			}
		}
	}

	/** Every two neighbours of each string may break. */
	private static void assertBreakable(final String... strings) {
		for (final String s : strings) {
			for (int i = 0; i + 1 < s.length(); ++i) {
				final char a = s.charAt(i), b = s.charAt(i + 1);
				assertFalse(RULES.atomic(a, b),
						() -> String.format("%s: no break between U+%04X and U+%04X", s, (int) a, (int) b));
			}
		}
	}

	@Test
	public void wordsBeyondLatin1StayWhole() {
		assertWhole("żółwiątko", "Přeštěpán", "Nguyễn", "trường", "Œuvre", "Dvořák", "σιδηροδρομικών",
				"железнодорожных", "Երևան", "ירושלים", "القاهرة", "भारत", "ঢাকা", "თბილისი", "ሰላም");
	}

	@Test
	public void combiningMarksStayWithTheirLetters() {
		// e + U+0301, an Arabic letter + fatha, a Devanagari consonant + vowel sign
		assertWhole("ét́", "قَا", "का");
	}

	@Test
	public void ideographsKanaHangulFullWidthAndThaiStillBreak() {
		assertBreakable("漢字", "かな", "カナ", "서울", "ＡＢＣ", "１２", "กรง");
	}

	/**
	 * A Thai, Lao or Khmer syllable is not split (2026-11-29): a vowel or tone mark, a following vowel letter, and the
	 * consonant after a preposed vowel or a coeng stay together (a line of กรุงเทพมหานคร started with ุ or ื).
	 * Between syllables a line still breaks.
	 */
	@Test
	public void thaiLaoKhmerSyllablesStayWhole() {
		// consonant + below vowel, + above vowel + tone mark, + sara am, + sara aa; preposed sara e + consonant
		assertWhole("รุ", "มื่", "ทำ", "หา", "เท", "ไป", "ເລ", "ກາ", "ក្រ");
		assertBreakable("งเ", "พม", "าน");
		// a kana voicing mark written as a combining character stays too
		assertWhole("が");
	}

	@Test
	public void westernWordsBreakFromIdeographs() {
		// a Cyrillic or Greek letter next to a kanji is a boundary, as a Latin letter is
		assertBreakable("ж漢", "漢ж", "α線", "a漢");
	}

	@Test
	public void latin1AndAsciiAreUnchanged() {
		assertWhole("naïve", "façade", "Straße", "abc123");
	}

	/** An address breaks after a hyphen before a percent sign, not before a closing or separating mark (2026-12-29). */
	@Test
	public void marksAfterHyphen() {
		for (final char c : "%&#@*(a漢".toCharArray()) {
			assertFalse(RULES.atomic('-', c), String.valueOf(c));
		}
		for (final char c : ",.;:!?/)\"'".toCharArray()) {
			assertTrue(RULES.atomic('-', c), String.valueOf(c));
		}
		assertTrue(RULES.atomic('/', '%'));
		assertTrue(RULES.atomic('8', '%'));
	}

	/** A currency symbol, a numero and a minus stay with their number (2026-12-29); the full-width ones break. */
	@Test
	public void currencySymbolsStayWithTheirNumber() {
		assertWhole("27,49\u20ac", "\u20ac100", "\u20b91,299", "100\u20bd", "\u21165", "\u221250%");
		assertBreakable("5\uffe5", "\uffe05", "\u20ac\u6f22");
	}

	/** A hyphen is the sign of the number after it, but not behind a word, a percentage or a price (2026-12-29). */
	@Test
	public void hyphenBeforeANumberIsItsSign() {
		for (final char before : "\0 (:\u6f22".toCharArray()) {
			assertTrue(RULES.atomic(before, '-', '5'), String.valueOf(before));
		}
		for (final char before : "4aZ\u00e9%\u20ac$".toCharArray()) {
			assertFalse(RULES.atomic(before, '-', '5'), String.valueOf(before));
		}
		assertFalse(RULES.atomic('\0', '-', 'a'));
	}
}
