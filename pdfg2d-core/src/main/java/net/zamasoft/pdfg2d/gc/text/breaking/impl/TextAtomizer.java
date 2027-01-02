package net.zamasoft.pdfg2d.gc.text.breaking.impl;

import java.util.ArrayList;
import java.util.List;

import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.text.FilterGlyphHandler;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.Graphemes;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.gc.text.breaking.TextBreakingRules;
import net.zamasoft.pdfg2d.gc.text.layout.control.LineBreak;

/**
 * Decomposes text into unbreakable units for line breaking.
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class TextAtomizer implements FilterGlyphHandler {
	/** {@link #prevChar} behind a line feed that ends its line. */
	private static final char LINE_FEED = '\u2028';

	// An internal join must survive anywhere, unlike a literal WORD JOINER (2026-12-27).
	private static final char JOIN_NEXT = '\uFFFF';
	private int previousCodePoint;

	protected TextBreakingRules rules;

	private GlyphHandler glyphHandler;

	/**
	 * Previous character.
	 */
	private char prevChar = 0;

	/** The character before {@link #prevChar}, 0 if a control stands between them. */
	private char beforePrevChar = 0;

	private TextControl beforeControl = null;

	/**
	 * Starts and ends of boxes behind a space, that take no room and wait for what follows them: the string ends before
	 * them, but not where a line feed follows, which goes with the string to the end of its line.
	 */
	private List<TextControl> behindSpace = new ArrayList<>();

	/**
	 * Constructs a new TextAtomizer with the given line-breaking rules.
	 *
	 * @param rules the text breaking rules to apply
	 */
	public TextAtomizer(final TextBreakingRules rules) {
		this.rules = rules;
	}

	/** A copy that goes on from the same state on its own, for subclasses that measure what is to come. */
	@Override
	protected TextAtomizer clone() throws CloneNotSupportedException {
		final var copy = (TextAtomizer) super.clone();
		copy.behindSpace = new ArrayList<>(this.behindSpace);
		return copy;
	}

	/**
	 * Returns the current text breaking rules.
	 *
	 * @return the text breaking rules
	 */
	public TextBreakingRules getTextBreakingRules() {
		return this.rules;
	}

	/**
	 * Sets the text breaking rules to apply.
	 *
	 * @param rules the new text breaking rules
	 */
	public void setTextBreakingRules(final TextBreakingRules rules) {
		this.rules = rules;
	}

	@Override
	public void setGlyphHandler(final GlyphHandler glyphHandler) {
		this.glyphHandler = glyphHandler;
	}

	@Override
	public void startTextRun(final int charOffset, final FontStyle fontStyle, final FontMetrics fontMetrics) {
		this.glyphHandler.startTextRun(charOffset, fontStyle, fontMetrics);
	}

	@Override
	public void endTextRun() {
		this.glyphHandler.endTextRun();
	}

	@Override
	public void glyph(final int charOffset, final char[] ch, final int coff, final byte clen, final int gid) {
		final char c1 = ch[coff];
		// The mark does not change the base's line-breaking class (2026-12-27).
		// A mark of direction with no character before it goes with the one behind it (2027-01-01).
		final char c2 = Graphemes.hidden(c1) ? JOIN_NEXT
				: clen > 1 && Graphemes.joins(c1, ch[coff + 1]) ? c1 : ch[Graphemes.shownEnd(ch, coff, coff + clen) - 1];
		// A line can break between a space and a no-break space, not before a word joiner (UAX #14 LB11, LB12a)
		final boolean bound = this.prevChar == '\u200B' && (c1 == '\u2060' || c1 == '\uFEFF')
				&& this.rules.atomic(' ', c1);
		this.releaseBehindSpace(!bound);
		final boolean continuation = Graphemes.joins(this.previousCodePoint, Character.codePointAt(ch, coff, coff + clen));
		this.previousCodePoint = Graphemes.after(this.previousCodePoint, ch, coff, clen);
		if (!continuation) {
			this.nextGlyph(c1, c2, bound);
		}
		if (this.beforeControl != null) {
			this.glyphHandler.control(this.beforeControl);
			this.beforeControl = null;
		}
		this.glyphHandler.glyph(charOffset, ch, coff, clen, gid);
	}

	@Override
	public void control(final TextControl control) {
		final var str = control.getString();
		if (!str.equals(TextControl.CONTINUE_BEFORE) && !str.equals(TextControl.CONTINUE_AFTER)) {
			this.previousCodePoint = 0;
		}
		if (control.getAdvance() == 0 && (this.behindSpace.isEmpty()
				? this.prevChar == '\u200B' && str.equals(TextControl.CONTINUE_BEFORE)
				: str.equals(TextControl.CONTINUE_BEFORE) || str.equals(TextControl.CONTINUE_AFTER))) {
			this.behindSpace.add(control);
			return;
		}
		this.releaseBehindSpace(!(control instanceof LineBreak));
		switch (str) {
			case TextControl.BREAK -> {
				// Separates strings except for CONTINUE_BEFORE, CONTINUE_AFTER
				if (this.prevChar != 0 && this.prevChar != JOIN_NEXT) {
					this.internalFlush();
				}
				this.prevChar = '\u200B';
			}
			case TextControl.BREAK_AFTER -> {
				// Goes with the string before it, to the end of the line; behind a line feed is another line
				if (this.prevChar == LINE_FEED) {
					this.internalFlush();
				}
				this.prevChar = control instanceof LineBreak ? LINE_FEED : '\u200B';
			}
			case TextControl.HYPHEN -> {
				// A conditional break inside a word: the unit ends *after* the
				// control, because breaking there is what materializes the hyphen.
				// Ending it before would offer a break in front of the hyphen and
				// split the word with nothing to show for it.
				if (this.beforeControl != null) {
					this.glyphHandler.control(this.beforeControl);
					this.beforeControl = null;
				}
				this.glyphHandler.control(control);
				this.internalFlush();
				// Word joiner: the characters around the hyphen are one word, so
				// the next glyph must not open a second opportunity by itself.
				this.prevChar = JOIN_NEXT;
				return;
			}
			case TextControl.CONTINUE_BEFORE -> {
				// Treat as previous character (attach to following string <span>...)
				if (this.isBreak()) {
					this.internalFlush();
					this.prevChar = JOIN_NEXT;
				} else {
					if (this.beforeControl != null) {
						this.glyphHandler.control(this.beforeControl);
					}
					this.beforeControl = control;
					return;
				}
			}
			case TextControl.CONTINUE_AFTER -> {
				// Treat as previous character (attach to previous string ...</span>): a break after a space or a line
				// feed at its end comes behind it, so that the end of a box stays with the text it closes
			}
			case TextControl.JOIN -> {
				// Treat as previous character (attach to previous/following)
				if (this.isBreak()) {
					this.internalFlush();
				}
				this.prevChar = JOIN_NEXT;
			}
			default -> {
				// Use corresponding string
				final var strlen = str.length();
				final var c1 = str.charAt(0);
				final var c2 = str.charAt(strlen - 1);
				this.nextGlyph(c1, c2, false);
			}
		}

		if (this.beforeControl != null) {
			this.glyphHandler.control(this.beforeControl);
			this.beforeControl = null;
		}
		this.glyphHandler.control(control);
	}

	private void internalFlush() {
		this.glyphHandler.flush();
	}

	/** Passes on what waits behind a space, with the end of the string before it where one is. */
	private void releaseBehindSpace(final boolean ends) {
		if (this.behindSpace.isEmpty()) {
			return;
		}
		if (ends) {
			this.internalFlush();
			this.prevChar = JOIN_NEXT;
		}
		for (final var control : this.behindSpace) {
			this.glyphHandler.control(control);
		}
		this.behindSpace.clear();
	}

	@Override
	public void flush() {
		this.releaseBehindSpace(true);
		if (this.beforeControl != null) {
			this.glyphHandler.control(this.beforeControl);
			this.beforeControl = null;
		}
		this.internalFlush();
	}

	@Override
	public void close() {
		this.releaseBehindSpace(false);
		if (this.beforeControl != null) {
			this.glyphHandler.control(this.beforeControl);
			this.beforeControl = null;
		}
		this.glyphHandler.close();
	}

	/**
	 * 
	 * @param c1        the first character corresponding to the glyph
	 * @param c2        the last character corresponding to the glyph
	 * @param bound     whether the glyph binds to a preceding space
	 */
	private void nextGlyph(final char c1, final char c2, final boolean bound) {
		if (!bound && this.prevChar != 0 && this.prevChar != JOIN_NEXT
				&& (this.isBreak() || !this.rules.atomic(this.beforePrevChar, this.prevChar, c1))) {
			this.internalFlush();
		}
		this.beforePrevChar = this.prevChar;
		this.prevChar = c2;
	}

	/** Whether the string ends behind what came last, whatever follows. */
	private boolean isBreak() {
		return this.prevChar == '\u200B' || this.prevChar == LINE_FEED;
	}
}
