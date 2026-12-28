package net.zamasoft.pdfg2d.gc.text.breaking.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.font.FontListMetrics;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.Graphemes;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.gc.text.layout.control.Control;
import net.zamasoft.pdfg2d.gc.text.layout.control.SoftHyphen;
import net.zamasoft.pdfg2d.gc.text.layout.control.Tab;
import net.zamasoft.pdfg2d.gc.text.layout.control.WhiteSpace;

class BreakBoundaryTest {

	private static final FontListMetrics METRICS = new FontListMetrics(new FontMetrics[] {
			(FontMetrics) Proxy.newProxyInstance(FontMetrics.class.getClassLoader(), new Class<?>[] { FontMetrics.class },
					(proxy, method, args) -> method.getReturnType() == double.class ? 4.0 : null) });

	private static String atoms(String input) {
		var text = new StringBuilder();
		var atomizer = new TextAtomizer(new JapaneseBreakingRules());
		atomizer.setGlyphHandler(new GlyphHandler() {
			@Override
			public void startTextRun(int offset, FontStyle style, FontMetrics metrics) {
			}

			@Override
			public void endTextRun() {
			}

			@Override
			public void glyph(int offset, char[] ch, int off, byte len, int gid) {
				text.append(ch, off, len);
			}

			@Override
			public void control(TextControl value) {
				text.append(((Control) value).getControlChar());
			}

			@Override
			public void flush() {
				text.append('|');
			}

			@Override
			public void close() {
			}
		});
		var chars = input.toCharArray();
		for (int i = 0; i < chars.length;) {
			int size = Character.charCount(input.codePointAt(i));
			switch (chars[i]) {
				case ' ' -> {
					var space = new WhiteSpace(METRICS, i);
					space.setTrailing(true);
					atomizer.control(space);
				}
				case '\t' -> atomizer.control(new Tab(METRICS, i));
				case '\u00ad' -> atomizer.control(new SoftHyphen(i, null));
				default -> atomizer.glyph(i, chars, i, (byte) size, 1);
			}
			i += size;
		}
		atomizer.close();
		return text.toString();
	}

	/** A nonbreaking character could start or end an ideographic line (2026-12-28). */
	@Test
	void noBreak() throws Exception {
		var rules = new JapaneseBreakingRules();
		for (char c : "\u00a0\u202f\u2007\u2060\ufeff".toCharArray()) {
			assertTrue(rules.atomic('日', c) && rules.atomic(c, '本'), "Break beside U+" + Integer.toHexString(c));
		}
	}

	/** A hanging space allowed a line break before a word joiner (2026-12-28). */
	@Test
	void behindSpace() throws Exception {
		for (String joiner : new String[] { "\u2060", "\ufeff" }) {
			String input = "日 " + joiner + "本";
			assertEquals(input, atoms(input), "Unexpected break before or after joiner");
		}
		assertEquals("日 |\u00a0本", atoms("日 \u00a0本"), "NBSP may follow a breakable space");
	}

	/** A break before a soft hyphen left the hyphen on the next line (2026-12-28). */
	@Test
	void softHyphen() throws Exception {
		assertEquals("ab\u00ad|cd", atoms("ab\u00adcd"), "Break only after the conditional hyphen");
	}

	/** A preserved tab stuck to a neighbouring word (2026-12-28). */
	@Test
	void tab() throws Exception {
		assertEquals("ab|\t|cd", atoms("ab\tcd"), "A tab needs a break opportunity on each side");
	}

	/** A collapsed space still contributed negative word spacing (2026-12-28). */
	@Test
	void collapsedSpacing() throws Exception {
		var space = new WhiteSpace(METRICS, 0);
		space.setWordSpacing(2);
		space.collapse();
		assertEquals(0, space.getWordSpacing(), "Collapsed spaces cannot offset hanging punctuation");
	}

	/** A break split a mark or pictographic sequence across lines (2026-12-28). */
	@Test
	void splitEmoji() throws Exception {
		for (String unit : new String[] { "か\u3099", "👩🏽‍💻", "❤\ufe0f" }) {
			assertEquals(unit, atoms(unit), "Break inside " + unit);
		}
	}

	/** A run of regional indicators broke within a flag (2026-12-28). */
	@Test
	void flags() throws Exception {
		assertEquals("🇯🇵|🇫🇷", atoms("🇯🇵🇫🇷"), "Regional indicators must pair from the left");
	}

	/** A third regional indicator was consumed by the preceding flag (2026-12-28). */
	@Test
	void clusterEnd() throws Exception {
		char[] run = "x🇯🇵🇨🇦🇫".toCharArray();
		assertEquals(5, Graphemes.end(run, 1, run.length), "Expected a boundary after the first flag");
		assertEquals(4, Graphemes.count(run), "Expected x, two flags and one unpaired indicator");
	}
}
