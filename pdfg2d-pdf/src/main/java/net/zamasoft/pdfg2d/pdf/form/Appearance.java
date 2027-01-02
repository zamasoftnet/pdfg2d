package net.zamasoft.pdfg2d.pdf.form;

import java.util.function.Consumer;

import net.zamasoft.pdfg2d.gc.GC;

/**
 * How a control is drawn. The coordinates are those of its rectangle, from the upper left corner.
 *
 * @param initial draws it as it is in the document
 * @param other   draws a check box or a radio button as it is after the reader's choice, null for a plain square
 */
public record Appearance(Consumer<GC> initial, Consumer<GC> other) {
	public Appearance(final Consumer<GC> initial) {
		this(initial, null);
	}
}
