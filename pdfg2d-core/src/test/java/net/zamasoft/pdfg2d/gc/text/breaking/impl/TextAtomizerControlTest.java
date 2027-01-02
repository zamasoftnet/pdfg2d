package net.zamasoft.pdfg2d.gc.text.breaking.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import net.zamasoft.pdfg2d.gc.font.FontListMetrics;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.gc.text.layout.control.LineBreak;
import net.zamasoft.pdfg2d.gc.text.layout.control.WhiteSpace;
import org.junit.jupiter.api.Test;

/**
 * Where a string ends at spaces, line feeds and the starts and ends of boxes (2026-12-26). In the notation of the tests
 * {@code _} is a space, {@code /} a line feed, {@code <} and {@code >} the start and the end of a box, {@code [} the
 * start of a box that takes room; {@code |} in the result is an end of a string.
 */
public class TextAtomizerControlTest {
	/** The metrics of a font whose measures are all alike. */
	private static final FontListMetrics METRICS = new FontListMetrics(new FontMetrics[] {
			(FontMetrics) Proxy.newProxyInstance(FontMetrics.class.getClassLoader(), new Class<?>[] { FontMetrics.class },
					(proxy, method, args) -> method.getReturnType() == double.class ? 1d : null) });

	/** The start or the end of a box. */
	private static final class Tag extends TextControl {
		private final char mark;

		Tag(final char mark) {
			this.mark = mark;
		}

		@Override
		public String getString() {
			return this.mark == '>' ? CONTINUE_AFTER : CONTINUE_BEFORE;
		}

		@Override
		public double getAdvance() {
			return this.mark == '[' ? 5 : 0;
		}
	}

	private static String atomize(final String source, final boolean trailing) {
		final var out = new StringBuilder();
		final var atomizer = new TextAtomizer(new JapaneseBreakingRules());
		atomizer.setGlyphHandler(new GlyphHandler() {
			@Override
			public void startTextRun(final int charOffset, final FontStyle style, final FontMetrics metrics) {
			}

			@Override
			public void endTextRun() {
			}

			@Override
			public void glyph(final int charOffset, final char[] ch, final int off, final byte len, final int gid) {
				out.append(ch, off, len);
			}

			@Override
			public void control(final TextControl control) {
				out.append(control instanceof final Tag tag ? tag.mark : control instanceof LineBreak ? '/' : '_');
			}

			@Override
			public void flush() {
				out.append('|');
			}

			@Override
			public void close() {
			}
		});
		for (int i = 0; i < source.length(); ++i) {
			final char c = source.charAt(i);
			switch (c) {
				case '_' -> {
					final var space = new WhiteSpace(METRICS, i);
					space.setTrailing(trailing);
					atomizer.control(space);
				}
				case '/' -> {
					final var feed = new LineBreak(METRICS, i);
					feed.setTrailing(trailing);
					atomizer.control(feed);
				}
				case '<', '>', '[' -> atomizer.control(new Tag(c));
				default -> atomizer.glyph(i, new char[] { c }, 0, (byte) 1, i);
			}
		}
		atomizer.close();
		return out.toString();
	}

	private static void assertAtoms(final String expected) {
		assertEquals(expected, atomize(expected.replace("|", ""), true));
	}

	@Test
	public void aSpaceGoesWithTheWordBeforeIt() {
		assertAtoms("ab_|cd_|ef");
		assertAtoms("ab_>|cd");
		assertAtoms("ab>_|cd");
	}

	@Test
	public void aLineFeedGoesWithTheStringBeforeIt() {
		assertAtoms("ab/|cd");
		assertAtoms("ab_/|cd");
		assertAtoms("ab/|/|cd");
		assertAtoms("ab/|_|cd");
	}

	@Test
	public void theEndOfABoxStaysWithItsLineFeed() {
		assertAtoms("<ab/>|cd");
		assertAtoms("<ab_/>|cd");
	}

	/** The box of a {@code <br>} behind a space opens on the line that the feed ends. */
	@Test
	public void emptyBoxesBetweenASpaceAndALineFeedStayOnTheLine() {
		assertAtoms("ab_</>|cd");
		assertAtoms("ab_<></>|cd");
	}

	@Test
	public void aBoxBehindASpaceStartsAString() {
		assertAtoms("ab_|<cd");
		assertAtoms("ab_|<<cd>>");
		assertAtoms("ab_|<>cd");
		assertAtoms("ab_|<_|cd");
	}

	@Test
	public void aBoxInsideAWordOrAtTheEndEndsNoString() {
		assertAtoms("ab<cd>ef");
		assertAtoms("<ab>cd");
		assertAtoms("ab_<>");
	}

	@Test
	public void aBoxThatTakesRoomStartsAStringAlsoBeforeALineFeed() {
		assertAtoms("ab_|[/>|cd");
	}

	/** Kept spaces and their line feeds are strings of their own. */
	@Test
	public void keptControlsBreakOnBothSides() {
		assertEquals("ab|_|cd|/|ef", atomize("ab_cd/ef", false));
	}

	/** A mark of direction gives no break: neither before nor behind it, nor does it take one away (2027-01-01). */
	@Test
	public void aMarkOfDirectionIsNoPlaceToBreak() {
		assertAtoms("\u200Eab_|\u200Ecd");
		assertAtoms("ab\u200E_|cd");
		assertAtoms("1\u200E2\u200E3");
		assertAtoms("\u6771|\u4EAC");
		assertAtoms("\u6771\u200E|\u4EAC");
	}
}
