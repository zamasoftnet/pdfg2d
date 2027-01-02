package net.zamasoft.pdfg2d.pdf.font;

import java.util.HashMap;
import java.util.Map;

import net.zamasoft.pdfg2d.font.LineMetrics;
import net.zamasoft.pdfg2d.gc.font.util.FontUtils;

/**
 * What the fonts of Windows and Office ask for the height of a line (2027-01-02). Most pages are written where these are and
 * set where they are not: with the lines of the font that is taken instead, a form in Yu Gothic came out 5% shorter.
 */
final class WindowsFonts {
	private static final Map<String, LineMetrics> METRICS = new HashMap<>();

	/** The fonts of Ricoh that come with Office: HGPGothicM, HGMaruGothicMPRO and some thirty more. */
	private static final LineMetrics HG = metrics(859, 141, 0);

	static {
		put(859, 141, 0, "MS Gothic", "ＭＳ ゴシック", "MS PGothic", "ＭＳ Ｐゴシック", "MS UI Gothic", "MS Mincho", "ＭＳ 明朝", "MS PMincho",
				"ＭＳ Ｐ明朝");
		put(880, 222, 500, "Yu Gothic", "游ゴシック", "Yu Gothic Light", "游ゴシック Light", "Yu Gothic Medium", "游ゴシック Medium", "Yu Mincho",
				"游明朝", "Yu Mincho Light", "游明朝 Light", "Yu Mincho Demibold", "游明朝 Demibold");
		put(1060, 440, 0, "Meiryo", "メイリオ");
		put(1060, 210, 0, "Meiryo UI");
		put(880, 120, 0, "BIZ UDGothic", "BIZ UDゴシック", "BIZ UDPGothic", "BIZ UDPゴシック", "BIZ UDMincho", "BIZ UD明朝", "BIZ UDMincho Medium",
				"BIZ UD明朝 Medium", "BIZ UDPMincho", "BIZ UDP明朝", "BIZ UDPMincho Medium", "BIZ UDP明朝 Medium");
		put(880, 277, 0, "UD Digi Kyokasho N", "UD デジタル 教科書体 N", "UD Digi Kyokasho NP", "UD デジタル 教科書体 NP", "UD Digi Kyokasho NK",
				"UD デジタル 教科書体 NK");
		put(1079, 251, 0, "Yu Gothic UI", "Segoe UI", "Segoe UI Light", "Segoe UI Semilight", "Segoe UI Semibold", "Segoe UI Black");
		put(1058, 262, 0, "Microsoft YaHei", "微软雅黑");
		put(1076, 254, 0, "Microsoft JhengHei", "微軟正黑體");
		put(859, 141, 141, "SimSun", "宋体", "NSimSun", "新宋体");
		put(1088, 242, 0, "Malgun Gothic", "맑은 고딕");
		put(1101, 310, 0, "Arial Black");
		put(936, 212, 0, "Arial Narrow");
		put(923, 282, 0, "Book Antiqua");
		put(942, 232, 0, "Bookman Old Style");
		put(750, 250, 221, "Calibri", "Calibri Light");
		put(950, 222, 0, "Cambria");
		put(725, 275, 221, "Candara");
		put(986, 216, 0, "Century");
		put(1006, 220, 0, "Century Gothic");
		put(1102, 292, 0, "Comic Sans MS");
		put(743, 257, 171, "Consolas");
		put(751, 249, 221, "Constantia");
		put(744, 256, 208, "Corbel");
		put(917, 217, 0, "Franklin Gothic Medium");
		put(862, 263, 0, "Garamond");
		put(917, 219, 0, "Georgia");
		put(1009, 211, 0, "Impact");
		put(789, 211, 0, "Lucida Console");
		put(1097, 440, 0, "Lucida Sans Unicode");
		put(732, 284, 333, "Palatino Linotype");
		put(1000, 207, 0, "Tahoma");
		put(939, 222, 0, "Trebuchet MS");
		put(1005, 210, 0, "Verdana");
	}

	private WindowsFonts() {
		// not instantiable
	}

	private static LineMetrics metrics(final int ascent, final int descent, final int gap) {
		return new LineMetrics((short) ascent, (short) descent, (short) gap);
	}

	private static void put(final int ascent, final int descent, final int gap, final String... names) {
		for (final String name : names) {
			METRICS.put(FontUtils.normalizeName(name), metrics(ascent, descent, gap));
		}
	}

	/** The metrics of a line of the font of this name, or null when it is none of these. */
	static LineMetrics lineMetrics(final String name) {
		final String normalized = FontUtils.normalizeName(name);
		return normalized.startsWith("HG") ? HG : METRICS.get(normalized);
	}
}
