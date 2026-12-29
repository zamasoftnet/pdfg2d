package net.zamasoft.pdfg2d.gc.text.breaking;

/**
 * Represents hyphenation rules for a language.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public interface TextBreakingRules {
	/**
	 * Returns true if the two characters should not be separated.
	 * 
	 * @param c1 the preceding character
	 * @param c2 the following character
	 * @return true if atomic
	 */
	public boolean atomic(char c1, char c2);

	/**
	 * Returns true if two characters should not be separated behind another one.
	 *
	 * @param before the character before {@code c1}, or 0 if none counts
	 * @param c1     the preceding character
	 * @param c2     the following character
	 * @return true if atomic
	 */
	default boolean atomic(final char before, final char c1, final char c2) {
		return this.atomic(c1, c2);
	}

	/**
	 * Returns true if the space between the two characters can be expanded.
	 * 
	 * @param c1 the preceding character
	 * @param c2 the following character
	 * @return true if separable
	 */
	public boolean canSeparate(char c1, char c2);
}
