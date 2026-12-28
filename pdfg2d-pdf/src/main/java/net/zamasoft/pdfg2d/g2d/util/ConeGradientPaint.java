package net.zamasoft.pdfg2d.g2d.util;

import net.zamasoft.pdfg2d.gc.paint.RadialGradient;

/**
 * Java2D paint of a {@link RadialGradient} whose focus stands outside its circle (2026-12-27). It colors a cone from the
 * focus around the circle and nothing beside it. {@code RadialGradientPaint} moves such a focus into the circle and drew an
 * ellipse in the first color over a label.
 */
final class ConeGradientPaint extends PointGradientPaint {
	private final double fx, fy, dx, dy, r2;

	ConeGradientPaint(final RadialGradient gradient) {
		super(gradient.fractions(), gradient.colors(), gradient.transform(), gradient.spread(), false);
		this.fx = gradient.fx();
		this.fy = gradient.fy();
		this.dx = gradient.cx() - this.fx;
		this.dy = gradient.cy() - this.fy;
		this.r2 = gradient.radius() * gradient.radius();
	}

	@Override
	double positionAt(final double x, final double y) {
		// The largest t whose circle, at focus + t (center - focus) and of radius t r, goes through the point
		final double px = x - this.fx, py = y - this.fy;
		final double a = this.dx * this.dx + this.dy * this.dy - this.r2;
		final double b = px * this.dx + py * this.dy;
		final double root = b * b - a * (px * px + py * py);
		return b < 0 || root < 0 ? Double.NaN : (b + Math.sqrt(root)) / a;
	}
}
