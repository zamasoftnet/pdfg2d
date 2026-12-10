package net.zamasoft.pdfg2d.g2d.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The blur of filter layers (2026-12-10, real-site round 37, cybozu.com terms: blur(20px) took about 20 seconds a
 * page): below {@link RasterEffects#BOX_BLUR_SIGMA} it is the exact Gaussian; from it on three box blurs that stay
 * close to the Gaussian.
 */
public class RasterEffectsFilterBlurTest {
	private static float[] box(final int w, final int h, final int x0, final int y0, final int x1, final int y1) {
		final float[] p = new float[w * h];
		for (int y = y0; y < y1; ++y) {
			for (int x = x0; x < x1; ++x) {
				p[y * w + x] = 1;
			}
		}
		return p;
	}

	private static double sum(final float[] p) {
		double s = 0;
		for (final float v : p) {
			s += v;
		}
		return s;
	}

	@Test
	public void testSmallSigmaIsTheGaussian() {
		final int w = 120, h = 80;
		final double sigma = RasterEffects.BOX_BLUR_SIGMA - 0.5;
		final float[] exact = box(w, h, 40, 30, 80, 50), filter = exact.clone();
		RasterEffects.gaussianBlur(exact, w, h, sigma);
		RasterEffects.filterBlur(filter, w, h, sigma);
		for (int i = 0; i < exact.length; ++i) {
			assertEquals(Float.floatToIntBits(exact[i]), Float.floatToIntBits(filter[i]), "at " + i);
		}
	}

	@Test
	public void testLargeSigmaIsCloseToTheGaussian() {
		// The site's case at 300 dpi is about σ 62 on a 1,700 by 200 pixel box; smaller here
		for (final double sigma : new double[] { RasterEffects.BOX_BLUR_SIGMA, 12.5, 20, 31 }) {
			final int pad = RasterEffects.kernelRadius(sigma);
			final int w = 300 + 2 * pad, h = 60 + 2 * pad;
			final float[] exact = box(w, h, pad, pad, pad + 300, pad + 60), filter = exact.clone();
			final double mass = sum(exact);
			RasterEffects.gaussianBlur(exact, w, h, sigma);
			RasterEffects.filterBlur(filter, w, h, sigma);
			double maxDiff = 0;
			for (int i = 0; i < exact.length; ++i) {
				maxDiff = Math.max(maxDiff, Math.abs(exact[i] - filter[i]));
			}
			// The boxes are not the Gaussian: they differ, but by little
			assertTrue(maxDiff > 1e-4, "sigma=" + sigma + " the boxes were not used");
			assertTrue(maxDiff < 0.03, "sigma=" + sigma + " maxDiff=" + maxDiff);
			// Nothing is lost inside the padding
			assertEquals(mass, sum(filter), mass * 0.01, "sigma=" + sigma);
		}
	}

	@Test
	public void testEdgesAndTinyPlanes() {
		// Planes narrower than the boxes: the outside counts as 0, as for the Gaussian, and nothing goes negative.
		// Cut at the edge after every box, the shadow of a thin plane came out 18 times too faint (codex review).
		for (final int[] size : new int[][] { { 1, 1 }, { 3, 40 }, { 40, 3 }, { 9, 9 } }) {
			final int w = size[0], h = size[1];
			final float[] p = box(w, h, 0, 0, w, h), exact = p.clone();
			RasterEffects.filterBlur(p, w, h, 20);
			RasterEffects.gaussianBlur(exact, w, h, 20);
			for (int i = 0; i < p.length; ++i) {
				assertTrue(p[i] >= 0 && p[i] <= 1, w + "x" + h + " " + p[i]);
				assertEquals(exact[i], p[i], Math.max(0.002, exact[i] * 0.1), w + "x" + h + " at " + i);
			}
		}
	}

	@Test
	public void testEvenBoxesAreSymmetric() {
		// σ 8.5 gives d = 16: the two boxes between pixels cancel each other also at the edges
		final int w = 101, h = 101;
		final float[] p = box(w, h, 0, 0, w, h);
		RasterEffects.filterBlur(p, w, h, 8.5);
		for (int y = 0; y < h; ++y) {
			for (int x = 0; x < w; ++x) {
				assertEquals(p[y * w + x], p[y * w + w - 1 - x], 1e-5, "at " + x + "," + y);
				assertEquals(p[y * w + x], p[(h - 1 - y) * w + x], 1e-5, "at " + x + "," + y);
			}
		}
	}
}
