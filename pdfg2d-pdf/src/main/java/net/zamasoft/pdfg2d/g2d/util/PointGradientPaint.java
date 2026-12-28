package net.zamasoft.pdfg2d.g2d.util;

import java.awt.Paint;
import java.awt.PaintContext;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Transparency;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Rectangle2D;
import java.awt.image.ColorModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.util.Arrays;

import net.zamasoft.pdfg2d.gc.paint.Color;
import net.zamasoft.pdfg2d.gc.paint.SpreadMethod;

/**
 * A gradient drawn pixel by pixel, for the shapes of gradient Java2D has no paint for: a subclass says where on the gradient
 * a point is.
 *
 * <p>
 * Maps device pixel centers back to gradient space using the inverse of (GC transform ∘ gradient transform). Linearly
 * interpolates colors in non-premultiplied sRGB, as CSS does; stops at the same position form hard edges.
 * {@link SpreadMethod#PAD} fills outside the stop range with the endpoint colors, REPEAT / REFLECT repeat using the stop
 * range as the period.
 * </p>
 */
abstract class PointGradientPaint implements Paint {
	private final double[] fractions;

	/** Non-premultiplied RGBA, 0..1. */
	private final float[][] rgba;

	private final AffineTransform transform;

	private final SpreadMethod spread;

	private final boolean opaque;

	/** @param covers whether every point has a color */
	PointGradientPaint(final double[] fs, final Color[] cs, final AffineTransform transform, final SpreadMethod spread,
			final boolean covers) {
		final int n = Math.min(fs.length, cs.length);
		this.fractions = new double[n];
		this.rgba = new float[n][4];
		boolean opaque = covers;
		for (int i = 0; i < n; ++i) {
			this.fractions[i] = fs[i];
			final Color c = cs[i];
			this.rgba[i][0] = c.getRed();
			this.rgba[i][1] = c.getGreen();
			this.rgba[i][2] = c.getBlue();
			this.rgba[i][3] = c.getAlpha();
			opaque &= c.getAlpha() >= 1f;
		}
		this.opaque = opaque && n > 0;
		this.transform = transform != null ? new AffineTransform(transform) : new AffineTransform();
		this.spread = spread != null ? spread : SpreadMethod.PAD;
	}

	/** The position of a point of the gradient's space on the gradient, NaN where nothing is painted. */
	abstract double positionAt(double x, double y);

	@Override
	public int getTransparency() {
		return this.opaque ? Transparency.OPAQUE : Transparency.TRANSLUCENT;
	}

	@Override
	public PaintContext createContext(final ColorModel cm, final Rectangle deviceBounds,
			final Rectangle2D userBounds, final AffineTransform xform, final RenderingHints hints) {
		final AffineTransform toDevice = xform != null ? new AffineTransform(xform) : new AffineTransform();
		toDevice.concatenate(this.transform);
		AffineTransform deviceToGradient;
		try {
			deviceToGradient = toDevice.createInverse();
		} catch (final NoninvertibleTransformException e) {
			deviceToGradient = null;
		}
		return new Context(deviceToGradient);
	}

	/**
	 * Returns the non-premultiplied ARGB color at position {@code t} (any real number).
	 * Exposed for testing.
	 */
	public int colorAt(final double t) {
		final int n = this.fractions.length;
		if (n == 0) {
			return 0;
		}
		if (n == 1) {
			return pack(this.rgba[0]);
		}
		final double f0 = this.fractions[0];
		final double fl = this.fractions[n - 1];
		final double len = fl - f0;
		double u = t;
		switch (this.spread) {
			case REPEAT -> {
				if (len > 0) {
					u = f0 + mod(t - f0, len);
				}
			}
			case REFLECT -> {
				if (len > 0) {
					final double p = mod(t - f0, 2 * len);
					u = f0 + (p <= len ? p : 2 * len - p);
				}
			}
			default -> {
				// PAD: endpoint colors outside the stop range.
			}
		}
		if (u <= f0) {
			return pack(this.rgba[0]);
		}
		if (u >= fl) {
			return pack(this.rgba[n - 1]);
		}
		// Last stop at or below u (choose the later stop for equal positions, producing a hard edge).
		int i = 0;
		for (int k = 1; k < n - 1; ++k) {
			if (this.fractions[k] <= u) {
				i = k;
			} else {
				break;
			}
		}
		final double fa = this.fractions[i], fb = this.fractions[i + 1];
		final float[] ca = this.rgba[i], cb = this.rgba[i + 1];
		final float w = fb > fa ? (float) ((u - fa) / (fb - fa)) : 0f;
		int argb = to8(ca[3] + (cb[3] - ca[3]) * w) << 24;
		argb |= to8(ca[0] + (cb[0] - ca[0]) * w) << 16;
		argb |= to8(ca[1] + (cb[1] - ca[1]) * w) << 8;
		argb |= to8(ca[2] + (cb[2] - ca[2]) * w);
		return argb;
	}

	private static double mod(final double v, final double m) {
		final double r = v % m;
		return r < 0 ? r + m : r;
	}

	private static int pack(final float[] c) {
		return (to8(c[3]) << 24) | (to8(c[0]) << 16) | (to8(c[1]) << 8) | to8(c[2]);
	}

	private static int to8(final float v) {
		final int i = Math.round(v * 255f);
		return i < 0 ? 0 : (i > 255 ? 255 : i);
	}

	private final class Context implements PaintContext {
		private final AffineTransform deviceToGradient;

		Context(final AffineTransform deviceToGradient) {
			this.deviceToGradient = deviceToGradient;
		}

		@Override
		public void dispose() {
			// nothing to release
		}

		@Override
		public ColorModel getColorModel() {
			return ColorModel.getRGBdefault();
		}

		@Override
		public Raster getRaster(final int x, final int y, final int w, final int h) {
			final WritableRaster raster = this.getColorModel().createCompatibleWritableRaster(w, h);
			final int[] pixels = new int[w * h];
			final AffineTransform inv = this.deviceToGradient;
			if (inv == null) {
				Arrays.fill(pixels, colorAt(0));
			} else {
				final double m00 = inv.getScaleX(), m01 = inv.getShearX(), m02 = inv.getTranslateX();
				final double m10 = inv.getShearY(), m11 = inv.getScaleY(), m12 = inv.getTranslateY();
				int p = 0;
				for (int j = 0; j < h; ++j) {
					final double dy = y + j + 0.5;
					for (int i = 0; i < w; ++i) {
						final double dx = x + i + 0.5;
						final double t = positionAt(m00 * dx + m01 * dy + m02, m10 * dx + m11 * dy + m12);
						pixels[p++] = Double.isNaN(t) ? 0 : colorAt(t);
					}
				}
			}
			raster.setDataElements(0, 0, w, h, pixels);
			return raster;
		}
	}
}
