package net.zamasoft.pdfg2d.g2d.util;

import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.LinearGradient;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.paint.RadialGradient;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;

/**
 * Repeats a gradient over the painted area. PDF repeats what one of its tiles can show. Of the others the periods are
 * written out as color stops, as many as the area shows (2026-12-27).
 *
 * @author MIYABE Tatsuhiko
 * @since 1.3
 */
public final class RepeatedGradient {
	/** More color stops are not told apart: the last color goes on after them. */
	private static final int MAX_STOPS = 2000;

	/** Java 2D and CSS callers keep the two colors of a hard edge this far apart at most. */
	private static final double HARD = 1e-4;

	private RepeatedGradient() {
		// static use only
	}

	/**
	 * Returns the gradient with its repetitions.
	 *
	 * @param paint     one period of the gradient
	 * @param reflected whether every other period runs backwards
	 * @param area      the area that is painted, in user space
	 * @return the gradient over the area, or the paint itself when it is no gradient or has no extent
	 */
	public static Paint over(final Paint paint, final boolean reflected, final Rectangle2D area) {
		return switch (paint) {
			case LinearGradient g when isTile(g.fractions(), g.colors()) -> new LinearGradient(g.x1(), g.y1(), g.x2(),
					g.y2(), g.fractions(), g.colors(), g.transform(),
					reflected ? SpreadMethod.REFLECT : SpreadMethod.REPEAT);
			case LinearGradient linear -> over(linear, reflected, area);
			case RadialGradient radial -> over(radial, reflected, area);
			default -> paint;
		};
	}

	/** Whether a tile can repeat the colors: opaque ones or stripes. A tile under a soft mask is masked twice by PDFium. */
	public static boolean isTile(final double[] fractions, final Color[] colors) {
		for (final Color color : colors) {
			if (color.getAlpha() < 1) {
				return isStriped(fractions, colors);
			}
		}
		return true;
	}

	/** Whether the color changes at once everywhere. */
	public static boolean isStriped(final double[] fractions, final Color[] colors) {
		for (int i = 1; i < colors.length; ++i) {
			if (fractions[i] - fractions[i - 1] > HARD && !isSame(colors[i], colors[i - 1])) {
				return false;
			}
		}
		return true;
	}

	private static boolean isSame(final Color a, final Color b) {
		return a.equals(b) || a.getAlpha() == 0 && b.getAlpha() == 0;
	}

	/** A part of one color, in periods. */
	public record Stripe(double start, double end, Color color) {
	}

	/** The parts of some periods that show something. */
	public static List<Stripe> stripes(final LinearGradient g, final int periods) {
		final Stops stops = stops(g.fractions(), g.colors(), 0, periods, g.spread() == SpreadMethod.REFLECT);
		final List<Stripe> stripes = new ArrayList<>();
		double start = 0;
		for (int i = 1; i <= stops.colors.length; ++i) {
			if (i < stops.colors.length && isSame(stops.colors[i], stops.colors[i - 1])) {
				continue;
			}
			final double end = i < stops.colors.length ? stops.fractions[i] * periods : periods;
			if (end > start && stops.colors[i - 1].getAlpha() > 0) {
				stripes.add(new Stripe(start, end, stops.colors[i - 1]));
			}
			start = end;
		}
		return stripes;
	}

	private static Paint over(final LinearGradient g, final boolean reflected, final Rectangle2D area) {
		final double dx = g.x2() - g.x1();
		final double dy = g.y2() - g.y1();
		final double square = dx * dx + dy * dy;
		final Point2D[] corners = corners(g.transform(), area);
		if (square == 0 || corners == null) {
			return g;
		}
		double min = Double.POSITIVE_INFINITY;
		double max = Double.NEGATIVE_INFINITY;
		for (final Point2D p : corners) {
			final double t = ((p.getX() - g.x1()) * dx + (p.getY() - g.y1()) * dy) / square;
			min = Math.min(min, t);
			max = Math.max(max, t);
		}
		final double first = Math.floor(min);
		final int periods = periods(Math.ceil(max) - first, g.colors());
		final Stops stops = stops(g.fractions(), g.colors(), first, periods, reflected);
		return new LinearGradient(g.x1() + first * dx, g.y1() + first * dy, g.x1() + (first + periods) * dx,
				g.y1() + (first + periods) * dy, stops.fractions(), stops.colors(), g.transform());
	}

	/** The circles of a radial gradient grow from the focus on, the next period where the first one ends. */
	private static Paint over(final RadialGradient g, final boolean reflected, final Rectangle2D area) {
		final double dx = g.cx() - g.fx();
		final double dy = g.cy() - g.fy();
		final double a = g.radius() * g.radius() - dx * dx - dy * dy;
		final Point2D[] corners = corners(g.transform(), area);
		if (!(a > 0) || corners == null) {
			return g;
		}
		double max = 1;
		for (final Point2D p : corners) {
			final double x = p.getX() - g.fx();
			final double y = p.getY() - g.fy();
			final double b = x * dx + y * dy;
			max = Math.max(max, (Math.sqrt(b * b + a * (x * x + y * y)) - b) / a);
		}
		final int periods = periods(Math.ceil(max), g.colors());
		final Stops stops = stops(g.fractions(), g.colors(), 0, periods, reflected);
		return new RadialGradient(g.fx() + periods * dx, g.fy() + periods * dy, periods * g.radius(), g.fx(), g.fy(),
				stops.fractions(), stops.colors(), g.transform());
	}

	private static int periods(final double wanted, final Color[] colors) {
		return (int) Math.max(1, Math.min(wanted, MAX_STOPS / Math.max(2, colors.length)));
	}

	private static Point2D[] corners(final AffineTransform transform, final Rectangle2D area) {
		final Point2D[] corners = { new Point2D.Double(area.getMinX(), area.getMinY()),
				new Point2D.Double(area.getMaxX(), area.getMinY()), new Point2D.Double(area.getMinX(), area.getMaxY()),
				new Point2D.Double(area.getMaxX(), area.getMaxY()) };
		if (transform != null) {
			try {
				for (final Point2D corner : corners) {
					transform.inverseTransform(corner, corner);
				}
			} catch (NoninvertibleTransformException e) {
				return null;
			}
		}
		return corners;
	}

	private record Stops(double[] fractions, Color[] colors) {
	}

	private static Stops stops(final double[] fractions, final Color[] colors, final double first, final int periods,
			final boolean reflected) {
		final List<Color> all = new ArrayList<>();
		final double[] at = new double[(fractions.length + 2) * periods];
		for (int k = 0; k < periods; ++k) {
			final boolean backwards = reflected && Math.floorMod((long) first + k, 2L) == 1;
			for (int i = -1; i <= fractions.length; ++i) {
				// a period begins with its first color and ends with its last one
				final int j = Math.clamp(backwards ? fractions.length - 1 - i : i, 0, fractions.length - 1);
				final double t = i < 0 ? 0 : i == fractions.length ? 1 : backwards ? 1 - fractions[j] : fractions[j];
				at[all.size()] = (k + t) / periods;
				all.add(colors[j]);
			}
		}
		return new Stops(at, all.toArray(new Color[0]));
	}
}
