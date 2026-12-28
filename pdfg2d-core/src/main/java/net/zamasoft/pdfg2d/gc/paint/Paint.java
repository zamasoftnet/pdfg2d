package net.zamasoft.pdfg2d.gc.paint;

/**
 * Represents a paint used for drawing operations.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public sealed interface Paint permits Color, Pattern, LinearGradient, RadialGradient, ConicGradient {
	public enum Type {
		COLOR, PATTERN, LINEAR_GRADIENT, RADIAL_GRADIENT, CONIC_GRADIENT
	}

	/**
	 * Returns the type of this paint.
	 * 
	 * @return the paint type
	 */
	public Type getPaintType();

	/**
	 * This paint for use after {@code at} has been applied to the graphics context, looking as it would without it
	 * (2026-12-27): a gradient on text is one for the whole text, however its glyphs are placed.
	 *
	 * @param at the transform applied after the paint was given
	 * @return the paint to set, this one when nothing changes
	 */
	default Paint under(final java.awt.geom.AffineTransform at) {
		if (this instanceof Color || at.isIdentity() || at.getDeterminant() == 0) {
			return this;
		}
		final java.awt.geom.AffineTransform back;
		try {
			back = at.createInverse();
		} catch (final java.awt.geom.NoninvertibleTransformException e) {
			return this;
		}
		return switch (this) {
			case Color color -> color;
			case Pattern p -> {
				if (p.getTransform() != null) {
					back.concatenate(p.getTransform());
				}
				yield new Pattern(p.getImage(), back);
			}
			case LinearGradient g -> {
				back.concatenate(g.transform());
				yield new LinearGradient(g.x1(), g.y1(), g.x2(), g.y2(), g.fractions(), g.colors(), back, g.spread());
			}
			case RadialGradient g -> {
				back.concatenate(g.transform());
				yield new RadialGradient(g.cx(), g.cy(), g.radius(), g.fx(), g.fy(), g.fractions(), g.colors(), back,
						g.spread());
			}
			case ConicGradient g -> {
				back.concatenate(g.transform());
				yield new ConicGradient(g.cx(), g.cy(), g.startAngle(), g.fractions(), g.colors(), back, g.spread());
			}
		};
	}
}
