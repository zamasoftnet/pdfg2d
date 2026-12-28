package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.GradientPaint;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint.CycleMethod;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.RGBAColor;
import net.zamasoft.pdfg2d.gc.paint.RGBColor;
import net.zamasoft.pdfg2d.gc.paint.RadialGradient;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;

/**
 * {@link RepeatedGradient} (2026-12-26): the periods of a repeated gradient as color stops over the painted area, and
 * (2026-12-27) the linear ones that a tile can repeat, left to the output.
 */
class RepeatedGradientTest {
	/** Translucent colors that change smoothly: no tile repeats them. */
	private static final Color A = RGBAColor.create(1, 1, 1, .5f);
	private static final Color B = RGBAColor.create(0, 0, 0, .5f);
	private static final double[] ENDS = { 0, 1 };
	private static final AffineTransform PLAIN = new AffineTransform();

	private static LinearGradient linear(final double x1, final double x2, final AffineTransform at) {
		return new LinearGradient(x1, 0, x2, 0, ENDS, new Color[] { A, B }, at);
	}

	private static Rectangle2D area(final double x, final double width) {
		return new Rectangle2D.Double(x, 0, width, 10);
	}

	/** The color of a linear gradient along x, the last stop at a place deciding. */
	private static Color at(final LinearGradient g, final double x) {
		final double t = (x - g.x1()) / (g.x2() - g.x1());
		Color color = g.colors()[0];
		for (int i = 0; i < g.fractions().length && g.fractions()[i] <= t + 1e-9; ++i) {
			color = g.colors()[i];
		}
		return color;
	}

	@Test
	void whatATileCanRepeatStaysOnePeriod() {
		final Color clear = RGBAColor.create(0, 0, 0, 0);
		for (final Color[] colors : new Color[][] { { RGBColor.WHITE, RGBColor.BLACK }, { A, A, B, B }, { A, A, clear, clear } }) {
			final double[] fractions = colors.length == 2 ? ENDS : new double[] { 0, .5, .5, 1 };
			for (final boolean reflected : new boolean[] { false, true }) {
				final var g = (LinearGradient) RepeatedGradient.over(
						new LinearGradient(10, 0, 20, 0, fractions, colors, PLAIN), reflected, area(0, 40));
				assertEquals(10, g.x1());
				assertEquals(20, g.x2());
				assertArrayEquals(colors, g.colors());
				assertEquals(reflected ? SpreadMethod.REFLECT : SpreadMethod.REPEAT, g.spread());
			}
		}
	}

	@Test
	void stripesLeaveOutWhatIsClear() {
		final Color clear = RGBAColor.create(0, 0, 0, 0);
		final var g = new LinearGradient(0, 0, 10, 0, new double[] { 0, .25, .25, 1 }, new Color[] { clear, clear, A, A },
				PLAIN, SpreadMethod.REFLECT);
		assertEquals(java.util.List.of(new RepeatedGradient.Stripe(.25, 1.75, A)), RepeatedGradient.stripes(g, 2));
	}

	@Test
	void repeatsOnBothSidesOfThePeriod() {
		final var g = (LinearGradient) RepeatedGradient.over(linear(10, 20, PLAIN), false, area(0, 40));
		assertEquals(0, g.x1(), 1e-9);
		assertEquals(40, g.x2(), 1e-9);
		for (final double start : new double[] { 0, 10, 20, 30 }) {
			assertSame(A, at(g, start), "at " + start);
		}
	}

	@Test
	void reflectedRunsBackwardsEveryOtherPeriod() {
		final var g = (LinearGradient) RepeatedGradient.over(linear(10, 20, PLAIN), true, area(0, 40));
		// The period of the gradient itself runs forwards, the ones beside it backwards
		assertSame(B, at(g, 0));
		assertSame(A, at(g, 10));
		assertSame(B, at(g, 20));
		assertSame(A, at(g, 30));
		assertSame(B, at(g, 40));
	}

	@Test
	void stopsInsideTheEndsKeepTheirColorUpToTheEnds() {
		final var g = (LinearGradient) RepeatedGradient.over(
				new LinearGradient(0, 0, 10, 0, new double[] { .2, .8 }, new Color[] { A, B }, PLAIN), false, area(0, 20));
		assertArrayEquals(new double[] { 0, .1, .4, .5, .5, .6, .9, 1 }, g.fractions(), 1e-9);
		assertArrayEquals(new Color[] { A, A, B, B, A, A, B, B }, g.colors());
	}

	@Test
	void theAreaIsTakenBackThroughTheTransform() {
		final var at = AffineTransform.getScaleInstance(2, 2);
		final var g = (LinearGradient) RepeatedGradient.over(linear(0, 10, at), false, area(0, 40));
		assertEquals(20, g.x2(), 1e-9);
		assertSame(at, g.transform());
	}

	@Test
	void radialGrowsUntilItCoversTheArea() {
		final var radial = new RadialGradient(50, 50, 10, 50, 50, ENDS, new Color[] { A, B }, PLAIN);
		final var g = (RadialGradient) RepeatedGradient.over(radial, false, new Rectangle2D.Double(0, 0, 100, 100));
		// the corners are 70.7 from the middle: 8 periods of 10
		assertEquals(80, g.radius(), 1e-9);
		assertEquals(50, g.cx(), 1e-9);
		assertEquals(4 * 8, g.colors().length);
	}

	@Test
	void radialWithAFocusGrowsFromTheFocus() {
		final var radial = new RadialGradient(50, 50, 10, 45, 50, ENDS, new Color[] { A, B }, PLAIN);
		final var g = (RadialGradient) RepeatedGradient.over(radial, false, new Rectangle2D.Double(0, 0, 100, 100));
		final double periods = g.radius() / 10;
		assertEquals(45, g.fx(), 1e-9);
		assertEquals(45 + 5 * periods, g.cx(), 1e-9);
		// The last circle holds every corner
		assertTrue(Math.hypot(g.cx() - 0, 50) <= g.radius() + 1e-9 && Math.hypot(100 - g.cx(), 50) <= g.radius() + 1e-9);
	}

	@Test
	void whatHasNoExtentStaysAsItIs() {
		final var area = area(0, 40);
		for (final var g : new LinearGradient[] { linear(10, 10, PLAIN),
				linear(0, 10, AffineTransform.getScaleInstance(0, 0)) }) {
			assertSame(g, RepeatedGradient.over(g, false, area));
		}
		// The focus on the circle
		final var radial = new RadialGradient(50, 50, 10, 60, 50, ENDS, new Color[] { A, B }, PLAIN);
		assertSame(radial, RepeatedGradient.over(radial, false, area));
		assertSame(A, RepeatedGradient.over(A, false, area));
	}

	@Test
	void aTinyPeriodIsCapped() {
		final var g = (LinearGradient) RepeatedGradient.over(linear(0, 1e-6, PLAIN), false, area(0, 1000));
		assertTrue(g.colors().length <= 4000, g.colors().length + " stops");
	}

	@Test
	void awtPaintsThatRepeat() {
		final var area = area(0, 40);
		final var colors = new java.awt.Color[] { java.awt.Color.WHITE, java.awt.Color.BLACK };
		assertNull(G2DUtils.fromAwtPaint(new GradientPaint(0, 0, colors[0], 10, 0, colors[1]), area));
		assertNull(G2DUtils.fromAwtPaint(java.awt.Color.RED, area));
		final var cyclic = assertInstanceOf(LinearGradient.class,
				G2DUtils.fromAwtPaint(new GradientPaint(0, 0, colors[0], 10, 0, colors[1], true), area));
		assertEquals(10, cyclic.x2(), 1e-6);
		assertEquals(SpreadMethod.REFLECT, cyclic.spread());
		for (final var method : CycleMethod.values()) {
			final var paint = G2DUtils.fromAwtPaint(
					new LinearGradientPaint(0, 0, 10, 0, new float[] { 0, 1 }, colors, method), area);
			if (method == CycleMethod.NO_CYCLE) {
				assertNull(paint);
				continue;
			}
			final var g = assertInstanceOf(LinearGradient.class, paint);
			assertEquals(method == CycleMethod.REFLECT ? SpreadMethod.REFLECT : SpreadMethod.REPEAT, g.spread());
		}
	}
}
