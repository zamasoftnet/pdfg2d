package net.zamasoft.pdfg2d.g2d.util;

import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import net.zamasoft.pdfg2d.util.ColorUtils;

/**
 * Pixel effects for layers (ARGB rasters) (2026-08-29): Gaussian blur, color matrices, and drop shadows.
 *
 * <p>
 * The working representation is {@code float[4][w*h]} (0=A, 1=R, 2=G, 3=B, 0..1).
 * Blur and compositing use premultiplied values to avoid dark edges; only color matrices
 * operate on non-premultiplied RGBA, as in CSS/SVG (feColorMatrix).
 * </p>
 */
public final class RasterEffects {
	private RasterEffects() {
		// utility
	}

	/** Treats contributions beyond the blur radius (3σ) as negligible. */
	public static int kernelRadius(final double sigma) {
		return sigma > 0 ? (int) Math.ceil(3 * sigma) : 0;
	}

	/**
	 * Maps user-space σ to device space (square root of the transform's area scale).
	 * Averages anisotropic transforms (different horizontal and vertical scales).
	 */
	public static double deviceSigma(final AffineTransform at, final double sigma) {
		if (!(sigma > 0)) {
			return 0;
		}
		final double det = Math.abs(at.getDeterminant());
		return sigma * Math.sqrt(det);
	}

	/** Normalized Gaussian kernel (length 2r+1). */
	public static float[] gaussianKernel(final double sigma) {
		final int r = kernelRadius(sigma);
		final float[] k = new float[2 * r + 1];
		double sum = 0;
		for (int i = -r; i <= r; ++i) {
			final double v = Math.exp(-(i * (double) i) / (2 * sigma * sigma));
			k[i + r] = (float) v;
			sum += v;
		}
		for (int i = 0; i < k.length; ++i) {
			k[i] /= (float) sum;
		}
		return k;
	}

	/**
	 * Applies Gaussian blur to one plane (separable convolution; values outside the plane are 0).
	 *
	 * <p>
	 * Goes along the rows, one weight of the kernel at a time, which the JIT compiles to vector instructions
	 * (2026-12-29, measured round 146, aikido.dev: the shadows of 3000 x 4900 pixels took 80 s, most of it in the columns, read
	 * one value a row). Each value adds up its terms in the order of the kernel, so the result is the same to the last bit.
	 * </p>
	 *
	 * @param plane w*h values; modified in place
	 */
	public static void gaussianBlur(final float[] plane, final int w, final int h, final double sigma) {
		if (!(sigma > 0) || w <= 0 || h <= 0) {
			return;
		}
		final float[] k = gaussianKernel(sigma);
		final int r = k.length / 2;
		final float[] tmp = new float[w * h];
		// Horizontal.
		for (int y = 0; y < h; ++y) {
			final int row = y * w;
			for (int i = Math.max(-r, 1 - w); i <= Math.min(r, w - 1); ++i) {
				final int x = Math.max(0, -i);
				addWeighted(tmp, row + x, plane, row + x + i, w - Math.abs(i), k[i + r]);
			}
		}
		Arrays.fill(plane, 0, w * h, 0f);
		// Vertical.
		for (int y = 0; y < h; ++y) {
			for (int i = Math.max(-r, -y); i <= Math.min(r, h - 1 - y); ++i) {
				addWeighted(plane, y * w, tmp, (y + i) * w, w, k[i + r]);
			}
		}
	}

	/** Adds n values of {@code from}, times the weight, to those of {@code to}. */
	private static void addWeighted(final float[] to, final int toAt, final float[] from, final int fromAt, final int n,
			final float weight) {
		for (int i = 0; i < n; ++i) {
			to[toAt + i] += from[fromAt + i] * weight;
		}
	}

	/** Blurs all four planes. */
	public static void gaussianBlur(final float[][] planes, final int w, final int h, final double sigma) {
		for (final float[] plane : planes) {
			gaussianBlur(plane, w, h, sigma);
		}
	}

	/**
	 * From this σ (device pixels) on, {@link #filterBlur(float[], int, int, double)} uses three box blurs. Below it
	 * the exact kernel is short enough.
	 */
	public static final double BOX_BLUR_SIGMA = 8;

	/**
	 * The widest σ (pixels) blurred with the exact kernel in a shadow: the cost of a pixel grows with it, and nothing finer than
	 * a pixel of this blur can be seen in it. Wider ones take three boxes, or larger pixels where the picture may choose them
	 * (2027-01-02, rounds 171-180, geo.de: the shadows of σ 155 behind columns as high as the page took 8 s a page).
	 */
	public static final double EXACT_BLUR_SIGMA = 32;

	/** Blurs all four planes of a filter layer as {@link #filterBlur(float[], int, int, double)} does. */
	public static void filterBlur(final float[][] planes, final int w, final int h, final double sigma) {
		for (final float[] plane : planes) {
			filterBlur(plane, w, h, sigma);
		}
	}

	/**
	 * Gaussian blur for the layers of filter: blur() and drop-shadow(). From {@link #BOX_BLUR_SIGMA} on it is
	 * approximated by three successive box blurs, as SVG 1.1 feGaussianBlur allows, so the cost does not grow with σ
	 * (2026-12-10, real-site round 37, cybozu.com terms: 30 boxes with a blur(20px) pseudo-element took about 20
	 * seconds a page with the exact kernel of 375 pixels, and the 40-page document was stopped after 10 minutes).
	 * Values outside the plane are 0, as in {@link #gaussianBlur(float[], int, int, double)}.
	 *
	 * @param plane w*h values; modified in place
	 */
	public static void filterBlur(final float[] plane, final int w, final int h, final double sigma) {
		if (!(sigma >= BOX_BLUR_SIGMA)) {
			gaussianBlur(plane, w, h, sigma);
			return;
		}
		if (w <= 0 || h <= 0) {
			return;
		}
		// SVG 1.1 15.17: d = floor(s * 3 * sqrt(2 * pi) / 4 + 0.5); an odd d gives three centered boxes of d, an even
		// d two boxes of d centered between pixels (left, then right) and a centered one of d + 1
		final int d = (int) Math.floor(sigma * 3 * Math.sqrt(2 * Math.PI) / 4 + 0.5);
		final int half = d / 2;
		final int[][] spans = (d & 1) == 1 ? new int[][] { { half, half }, { half, half }, { half, half } }
				: new int[][] { { half, half - 1 }, { half - 1, half }, { half, half } };
		// Each line is blurred with zeros around it as far as the three boxes reach, and the middle taken: cut at the
		// edge after every box, what a box spread out and the next brought back was lost, and a shadow of a thin plane
		// came out 18 times too faint (codex review, 2026-12-10). The blur is separable, so cutting the rows before the
		// columns loses nothing.
		final int halo = 3 * (half + 1);
		final float[] a = new float[Math.max(w, h) + 2 * halo], b = new float[a.length];
		for (int y = 0; y < h; ++y) {
			Arrays.fill(a, 0, w + 2 * halo, 0f);
			System.arraycopy(plane, y * w, a, halo, w);
			final float[] r = boxBlurLine(a, b, w + 2 * halo, spans);
			System.arraycopy(r, halo, plane, y * w, w);
		}
		for (int x = 0; x < w; ++x) {
			Arrays.fill(a, 0, h + 2 * halo, 0f);
			for (int y = 0; y < h; ++y) {
				a[halo + y] = plane[y * w + x];
			}
			final float[] r = boxBlurLine(a, b, h + 2 * halo, spans);
			for (int y = 0; y < h; ++y) {
				plane[y * w + x] = r[halo + y];
			}
		}
	}

	/** Applies the boxes {before, after} to the first n values of a, using b; returns the array holding the result. */
	private static float[] boxBlurLine(float[] a, float[] b, final int n, final int[][] spans) {
		for (final int[] span : spans) {
			final int before = span[0], after = span[1];
			final double inv = 1.0 / (before + after + 1);
			double sum = 0;
			for (int i = 0; i <= after && i < n; ++i) {
				sum += a[i];
			}
			for (int x = 0; x < n; ++x) {
				b[x] = (float) Math.max(0, sum * inv);
				final int in = x + 1 + after, out = x - before;
				if (in < n) {
					sum += a[in];
				}
				if (out >= 0) {
					sum -= a[out];
				}
			}
			final float[] t = a;
			a = b;
			b = t;
		}
		return a;
	}

	/**
	 * Expands a TYPE_INT_ARGB / TYPE_INT_ARGB_PRE image into planes.
	 * Planes remain premultiplied if the image is premultiplied, otherwise non-premultiplied.
	 */
	public static float[][] toPlanes(final BufferedImage image) {
		final int w = image.getWidth(), h = image.getHeight();
		final int[] data = intData(image);
		final float[][] p = new float[4][w * h];
		for (int i = 0; i < w * h; ++i) {
			final int v = data[i];
			p[0][i] = (v >>> 24) / 255f;
			p[1][i] = ((v >> 16) & 0xFF) / 255f;
			p[2][i] = ((v >> 8) & 0xFF) / 255f;
			p[3][i] = (v & 0xFF) / 255f;
		}
		return p;
	}

	/** Converts premultiplied planes to a TYPE_INT_ARGB_PRE image. */
	public static BufferedImage toPremultipliedImage(final float[][] p, final int w, final int h) {
		final BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
		final int[] data = intData(image);
		for (int i = 0; i < w * h; ++i) {
			final int a = to8(p[0][i]);
			final int r = Math.min(a, to8(p[1][i]));
			final int g = Math.min(a, to8(p[2][i]));
			final int b = Math.min(a, to8(p[3][i]));
			data[i] = (a << 24) | (r << 16) | (g << 8) | b;
		}
		return image;
	}

	private static int[] intData(final BufferedImage image) {
		if (image.getType() != BufferedImage.TYPE_INT_ARGB && image.getType() != BufferedImage.TYPE_INT_ARGB_PRE) {
			throw new IllegalArgumentException("ARGB image required: " + image.getType());
		}
		return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
	}

	private static int to8(final float v) {
		final int i = Math.round(v * 255f);
		return i < 0 ? 0 : (i > 255 ? 255 : i);
	}

	/** Non-premultiplied -> premultiplied. */
	public static void premultiply(final float[][] p) {
		final float[] a = p[0];
		for (int c = 1; c < 4; ++c) {
			final float[] plane = p[c];
			for (int i = 0; i < plane.length; ++i) {
				plane[i] *= a[i];
			}
		}
	}

	/**
	 * Returns a new image with blur applied to a premultiplied TYPE_INT_ARGB_PRE image.
	 */
	public static BufferedImage blurPremultiplied(final BufferedImage image, final double sigma) {
		final int w = image.getWidth(), h = image.getHeight();
		final float[][] p = toPlanes(image);
		if (sigma > EXACT_BLUR_SIGMA) {
			filterBlur(p, w, h, sigma);
		} else {
			gaussianBlur(p, w, h, sigma);
		}
		return toPremultipliedImage(p, w, h);
	}

	/**
	 * Blurs, in place, a TYPE_INT_ARGB_PRE layer filled with one solid color, giving what
	 * {@link #blurPremultiplied(BufferedImage, double)} gives up to rounding (2026-10-09).
	 *
	 * <p>
	 * Every pixel of such a layer is the color scaled by its coverage, so only the alpha plane is blurred and
	 * the color planes are rebuilt from it; a black layer comes out the same as with {@code blurPremultiplied}.
	 * The blur is {@link #gaussianBlurSparse(float[], int, int, double)}, which convolves only near the edges
	 * of the shape. A blurred box shadow behind a code block costs a thin frame instead of the whole box.
	 * </p>
	 *
	 * @param image a TYPE_INT_ARGB_PRE layer holding {@code red, green, blue} scaled by coverage; overwritten
	 * @param sigma the standard deviation in pixels
	 * @param red the red component of the fill (0..1, not premultiplied)
	 * @param green the green component of the fill (0..1, not premultiplied)
	 * @param blue the blue component of the fill (0..1, not premultiplied)
	 * @return the number of pixels convolved, as {@link #gaussianBlurSparse(float[], int, int, double)} counts them; 0 where σ
	 *         is above {@link #EXACT_BLUR_SIGMA} and nothing is convolved
	 */
	public static long blurSolidInPlace(final BufferedImage image, final double sigma, final float red,
			final float green, final float blue) {
		final int w = image.getWidth(), h = image.getHeight();
		final int[] data = intData(image);
		final float[] a = new float[w * h];
		for (int i = 0; i < a.length; ++i) {
			a[i] = (data[i] >>> 24) / 255f;
		}
		final long work;
		if (sigma > EXACT_BLUR_SIGMA) {
			filterBlur(a, w, h, sigma);
			work = 0;
		} else {
			work = gaussianBlurSparse(a, w, h, sigma);
		}
		// Runs of one value (inside and outside the shape) reuse the last pixel.
		float lastValue = Float.NaN;
		int lastPixel = 0;
		for (int i = 0; i < a.length; ++i) {
			final float av = a[i];
			if (av != lastValue) {
				lastValue = av;
				final int a8 = to8(av);
				if (a8 == 0) {
					lastPixel = 0;
				} else {
					final int r = Math.min(a8, to8(av * red));
					final int g = Math.min(a8, to8(av * green));
					final int b = Math.min(a8, to8(av * blue));
					lastPixel = (a8 << 24) | (r << 16) | (g << 8) | b;
				}
			}
			data[i] = lastPixel;
		}
		return work;
	}

	/**
	 * Applies the same Gaussian blur as {@link #gaussianBlur(float[], int, int, double)} to one plane, convolving
	 * only where the values under the kernel differ (2026-10-09).
	 *
	 * <p>
	 * Each pass copies a value through when the 2r+1 values under the kernel are all equal (zero outside the
	 * plane, as in {@code gaussianBlur}), and convolves the rest exactly as {@code gaussianBlur} does. A filled
	 * shape is uniform inside and outside, so the work is about its perimeter times the kernel width instead of
	 * its area. The copies skip the kernel's rounding (its weights sum to 1 only within float precision), which
	 * can move an 8-bit value by one in rare cases.
	 * </p>
	 *
	 * @param plane w*h values; modified in place
	 * @param w the width
	 * @param h the height
	 * @param sigma the standard deviation in pixels
	 * @return the number of pixels convolved in the two passes (at most 2*w*h), for tests of the work done
	 */
	public static long gaussianBlurSparse(final float[] plane, final int w, final int h, final double sigma) {
		if (!(sigma > 0) || w <= 0 || h <= 0) {
			return 0;
		}
		final float[] k = gaussianKernel(sigma);
		final int r = k.length / 2;
		final float[] tmp = new float[w * h];
		long work = 0;
		// Horizontal. j is the right end of the window of output x = j - r; runStart is where the run of equal
		// values ending at j begins (the zeros left of the plane run from minus infinity).
		for (int y = 0; y < h; ++y) {
			final int row = y * w;
			int runStart = Integer.MIN_VALUE / 2;
			float prev = 0;
			for (int j = 0; j < w + r; ++j) {
				final float v = j < w ? plane[row + j] : 0;
				if (v != prev) {
					runStart = j;
					prev = v;
				}
				final int x = j - r;
				if (x < 0) {
					continue;
				}
				if (runStart <= x - r) {
					tmp[row + x] = v;
					continue;
				}
				float sum = 0;
				final int lo = Math.max(-r, -x), hi = Math.min(r, w - 1 - x);
				for (int i = lo; i <= hi; ++i) {
					sum += plane[row + x + i] * k[i + r];
				}
				tmp[row + x] = sum;
				++work;
			}
		}
		// Vertical, row by row (the bottom row j of each column's window advances together).
		final int[] colRunStart = new int[w];
		Arrays.fill(colRunStart, Integer.MIN_VALUE / 2);
		for (int j = 0; j < h + r; ++j) {
			final int y = j - r;
			for (int x = 0; x < w; ++x) {
				final float v = j < h ? tmp[j * w + x] : 0;
				final float above = j == 0 ? 0 : (j - 1 < h ? tmp[(j - 1) * w + x] : 0);
				if (v != above) {
					colRunStart[x] = j;
				}
				if (y < 0) {
					continue;
				}
				if (colRunStart[x] <= y - r) {
					plane[y * w + x] = v;
					continue;
				}
				float sum = 0;
				final int lo = Math.max(-r, -y), hi = Math.min(r, h - 1 - y);
				for (int i = lo; i <= hi; ++i) {
					sum += tmp[(y + i) * w + x] * k[i + r];
				}
				plane[y * w + x] = sum;
				++work;
			}
		}
		return work;
	}

	/**
	 * Applies a 4x5 color matrix (row-major, same order as CSS/SVG feColorMatrix, range 0..1)
	 * to non-premultiplied planes and clamps to 0..1.
	 *
	 * <pre>
	 * R' = m0·R + m1·G + m2·B + m3·A + m4
	 * G' = m5·R + ...              + m9
	 * B' = m10·R + ...             + m14
	 * A' = m15·R + ...             + m19
	 * </pre>
	 */
	public static void applyColorMatrix(final float[][] p, final float[] m) {
		final float[] a = p[0], r = p[1], g = p[2], b = p[3];
		for (int i = 0; i < a.length; ++i) {
			final float ri = r[i], gi = g[i], bi = b[i], ai = a[i];
			r[i] = ColorUtils.clamp01(m[0] * ri + m[1] * gi + m[2] * bi + m[3] * ai + m[4]);
			g[i] = ColorUtils.clamp01(m[5] * ri + m[6] * gi + m[7] * bi + m[8] * ai + m[9]);
			b[i] = ColorUtils.clamp01(m[10] * ri + m[11] * gi + m[12] * bi + m[13] * ai + m[14]);
			a[i] = ColorUtils.clamp01(m[15] * ri + m[16] * gi + m[17] * bi + m[18] * ai + m[19]);
		}
	}

	/** Multiplies all planes by a factor (opacity). Used for premultiplied planes. */
	public static void scale(final float[][] p, final float k) {
		for (final float[] plane : p) {
			for (int i = 0; i < plane.length; ++i) {
				plane[i] *= k;
			}
		}
	}

	/**
	 * Returns a new plane shifted by (dx, dy) pixels (bilinear interpolation; values outside are 0).
	 */
	public static float[] shift(final float[] plane, final int w, final int h, final double dx, final double dy) {
		final float[] out = new float[w * h];
		final int ix = (int) Math.floor(dx), iy = (int) Math.floor(dy);
		final float fx = (float) (dx - ix), fy = (float) (dy - iy);
		for (int y = 0; y < h; ++y) {
			for (int x = 0; x < w; ++x) {
				// out(x, y) = in(x - dx, y - dy)
				final int sx = x - ix, sy = y - iy;
				final float v00 = sample(plane, w, h, sx, sy);
				final float v10 = fx > 0 ? sample(plane, w, h, sx - 1, sy) : 0;
				final float v01 = fy > 0 ? sample(plane, w, h, sx, sy - 1) : 0;
				final float v11 = fx > 0 && fy > 0 ? sample(plane, w, h, sx - 1, sy - 1) : 0;
				out[y * w + x] = (1 - fx) * (1 - fy) * v00 + fx * (1 - fy) * v10 + (1 - fx) * fy * v01
						+ fx * fy * v11;
			}
		}
		return out;
	}

	private static float sample(final float[] plane, final int w, final int h, final int x, final int y) {
		return x < 0 || y < 0 || x >= w || y >= h ? 0f : plane[y * w + x];
	}

	/**
	 * Adds a drop shadow to a premultiplied layer (shifts and blurs the layer silhouette,
	 * colors it, and places it below the layer). Returns new planes containing the composited result
	 * without modifying the layer itself.
	 *
	 * @param p     premultiplied layer
	 * @param dx    device-space offset
	 * @param sigma device-space σ
	 * @param rgba  shadow color (non-premultiplied, 0..1)
	 */
	public static float[][] dropShadow(final float[][] p, final int w, final int h, final double dx,
			final double dy, final double sigma, final float[] rgba) {
		final float[] sa = shift(p[0], w, h, dx, dy);
		filterBlur(sa, w, h, sigma);
		final float[][] out = new float[4][w * h];
		final float ca = rgba[3];
		final float[] cc = { rgba[0] * ca, rgba[1] * ca, rgba[2] * ca };
		for (int i = 0; i < w * h; ++i) {
			final float shadowA = sa[i] * ca;
			final float ia = p[0][i];
			// Layer over shadow (both premultiplied).
			out[0][i] = ia + shadowA * (1 - ia);
			out[1][i] = p[1][i] + sa[i] * cc[0] * (1 - ia);
			out[2][i] = p[2][i] + sa[i] * cc[1] * (1 - ia);
			out[3][i] = p[3][i] + sa[i] * cc[2] * (1 - ia);
		}
		return out;
	}
}
