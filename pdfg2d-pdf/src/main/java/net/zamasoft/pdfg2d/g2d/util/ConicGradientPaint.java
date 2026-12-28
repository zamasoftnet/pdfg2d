package net.zamasoft.pdfg2d.g2d.util;

import net.zamasoft.pdfg2d.gc.paint.ConicGradient;

/**
 * Java2D paint that accurately renders {@link ConicGradient} (2026-08-29): the angle from (cx, cy) clockwise with 0 straight
 * up, less {@code startAngle}, one turn being 0..1.
 */
public final class ConicGradientPaint extends PointGradientPaint {
	private final double cx, cy, startAngle;

	public ConicGradientPaint(final ConicGradient gradient) {
		super(gradient.fractions(), gradient.colors(), gradient.transform(), gradient.spread(), true);
		this.cx = gradient.cx();
		this.cy = gradient.cy();
		this.startAngle = gradient.startAngle();
	}

	@Override
	double positionAt(final double x, final double y) {
		// Angle starting at 0 straight up (0, -1) and increasing clockwise (screen coordinates).
		final double angle = Math.atan2(x - this.cx, this.cy - y) - this.startAngle;
		final double t = angle / (2 * Math.PI);
		final double turn = t - Math.floor(t);
		return turn >= 1 ? 0 : turn;
	}
}
