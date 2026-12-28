package net.zamasoft.pdfg2d.pdf;

/**
 * A handle to a declared logical-structure element of a tagged PDF
 * (see {@link PDFPageOutput#declareStructElement}).
 * <p>
 * Declaring elements up front decouples the <em>logical</em> order of the
 * structure tree (the {@code /K} arrays, which follow declaration order)
 * from the <em>paint</em> order of the content streams: content painted in
 * any order can be attached to its declared element with
 * {@link PDFPageOutput#beginStructContent(StructureRef)}. This is what a
 * layout engine needs when z-ordering reorders painting but the document
 * structure must stay in document order (2026-07-30, B-2).
 * </p>
 *
 * @since 1.3
 */
public interface StructureRef {
	/** Names a figure even when a transparency group paints several elements together (2026-12-27). */
	default void setFigureAlt(String alt) {
	}

	/**
	 * How many columns and rows a table cell covers (2026-12-27): without them every table with a joined cell broke the
	 * PDF/UA rule that rows have the same number of columns. What goes past the last row of the group is cut off.
	 */
	default void setSpans(int columns, int rows) {
	}

	/** The nearest element of the role around what goes here, this one or one it is in; null for none (2026-12-27). */
	default StructureRef enclosing(String role) {
		return null;
	}

	/** The next place in the same element ({@link PDFPageOutput#structPlace}): content there is read after this one's. */
	default StructureRef nextPlace() {
		return this;
	}
}
