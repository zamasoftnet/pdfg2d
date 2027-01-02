package net.zamasoft.pdfg2d.font;

import java.io.Serializable;

/**
 * What a font asks for the height of a line, in 1/1000 em.
 *
 * @param ascent  above the baseline
 * @param descent below the baseline
 * @param gap     between two lines
 */
public record LineMetrics(short ascent, short descent, short gap) implements Serializable {
	/** Reads the three numbers of a font setting. */
	public static LineMetrics parse(final String text) {
		final String[] values = text.trim().split("\\s+");
		return new LineMetrics(Short.parseShort(values[0]), Short.parseShort(values[1]), Short.parseShort(values[2]));
	}
}
