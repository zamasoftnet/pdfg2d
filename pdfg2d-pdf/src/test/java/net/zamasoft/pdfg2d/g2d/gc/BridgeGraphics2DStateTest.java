package net.zamasoft.pdfg2d.g2d.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.GC;

/**
 * The GC states that {@link BridgeGraphics2D#create()} opens are closed on the drawing thread, newest first, also for
 * children never disposed (2026-11-26). {@link java.awt.Graphics#finalize()} disposed them on the finalizer thread
 * while the drawing thread used the same GC: a page of SVG images failed now and then, and the same document gave
 * different PDFs.
 */
class BridgeGraphics2DStateTest {
	/** What a method that does nothing returns; an alpha is 1. */
	static Object nothing(final Class<?> type) {
		if (type == boolean.class) {
			return false;
		}
		if (type == float.class) {
			return 1f;
		}
		return type.isPrimitive() && type != void.class ? (Object) 0 : null;
	}

	/** A GC that records which of its states are opened and closed, and its clips and fills, in order. */
	private static GC recordingGC(final List<String> log) {
		final int[] next = { 0 };
		return (GC) Proxy.newProxyInstance(GC.class.getClassLoader(), new Class<?>[] { GC.class }, (p, m, a) -> {
			if (m.getName().equals("begin")) {
				final String name = "s" + next[0]++;
				log.add("open " + name);
				return (GC.State) () -> log.add("close " + name);
			}
			if (m.getName().equals("clip") || m.getName().equals("fill")) {
				log.add(m.getName());
			}
			return nothing(m.getReturnType());
		});
	}

	@Test
	void undisposedChildIsClosedBeforeItsParent() {
		final List<String> log = new ArrayList<>();
		final BridgeGraphics2D root = new BridgeGraphics2D(recordingGC(log));
		final var a = root.create();
		a.create(); // never disposed
		a.dispose();
		assertEquals(List.of("open s0", "open s1", "close s1", "close s0"), log);
		root.dispose();
		assertEquals(4, log.size());
	}

	@Test
	void rootClosesEveryChildLeftOpen() {
		final List<String> log = new ArrayList<>();
		final BridgeGraphics2D root = new BridgeGraphics2D(recordingGC(log));
		final var a = root.create();
		// b's state goes on the root's, not on a's (2026-11-30): a's is closed, and opened again when a is used
		final var b = root.create();
		b.dispose();
		final var c = a.create();
		// a and c are never disposed
		root.dispose();
		assertEquals(List.of("open s0", "close s0", "open s1", "close s1", "open s2", "open s3", "close s3", "close s2"),
				log);
		// disposing them later does nothing
		c.dispose();
		a.dispose();
		assertEquals(8, log.size());
	}

	/**
	 * Batik 1.19 paints a node with a clip-path and an opacity (or a filter, a mask) offscreen: it creates a child for
	 * the clip, a child of that one to draw on, and disposes only the second (2026-11-30). The first one's state, clip
	 * and all, is closed when an older Graphics2D draws again, so the node's later siblings are not clipped by it, and
	 * opened again with its clip if the first one is used.
	 */
	@Test
	void olderGraphicsClosesTheStatesOfNewerChildren() {
		final List<String> log = new ArrayList<>();
		final BridgeGraphics2D root = new BridgeGraphics2D(recordingGC(log));
		final var clipped = (Graphics2D) root.create();
		clipped.clip(new Rectangle(0, 0, 10, 10));
		final var offscreen = (Graphics2D) clipped.create();
		offscreen.fill(new Rectangle(0, 0, 5, 5));
		offscreen.dispose();
		root.fill(new Rectangle(20, 0, 5, 5));
		assertEquals(List.of("open s0", "clip", "open s1", "fill", "close s1", "close s0", "fill"), log);
		log.clear();
		clipped.fill(new Rectangle(0, 0, 5, 5));
		assertEquals(List.of("open s2", "clip", "fill"), log);
		root.dispose();
		assertEquals(List.of("open s2", "clip", "fill", "close s2"), log);
	}

	@Test
	@SuppressWarnings({ "deprecation", "removal" })
	void finalizeDoesNotCloseAnything() {
		final List<String> log = new ArrayList<>();
		final BridgeGraphics2D root = new BridgeGraphics2D(recordingGC(log));
		final var a = (BridgeGraphics2D) root.create();
		a.finalize();
		assertEquals(List.of("open s0"), log);
		a.dispose();
		assertEquals(List.of("open s0", "close s0"), log);
	}

	/** A GC whose alphas are those set, 0.5 at first, and that forgets them with its other state in resetState(). */
	private static GC alphaGC(final float[] alphas) {
		alphas[0] = alphas[1] = .5f;
		return (GC) Proxy.newProxyInstance(GC.class.getClassLoader(), new Class<?>[] { GC.class }, (p, m, a) -> {
			switch (m.getName()) {
			case "begin":
				return (GC.State) () -> {
				};
			case "getFillAlpha":
				return alphas[0];
			case "getStrokeAlpha":
				return alphas[1];
			case "setFillAlpha":
				alphas[0] = (Float) a[0];
				break;
			case "setStrokeAlpha":
				alphas[1] = (Float) a[0];
				break;
			case "resetState":
				alphas[0] = alphas[1] = .5f;
				break;
			default:
				break;
			}
			return nothing(m.getReturnType());
		});
	}

	/**
	 * The composite's alpha is under the one the GC had, stays through a change of the transform (2026-12-26: Batik sets
	 * the transform right before it draws what it has rasterized, and a masked SVG element with an opacity came out
	 * opaque), and an alpha of 1 is that of the GC.
	 */
	@Test
	void alphaIsUnderThatOfTheGC() {
		final float[] alphas = new float[2];
		final BridgeGraphics2D root = new BridgeGraphics2D(alphaGC(alphas));
		final var child = (Graphics2D) root.create();
		child.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, .5f));
		assertEquals(List.of(.25f, .25f), List.of(alphas[0], alphas[1]));
		child.setTransform(AffineTransform.getTranslateInstance(10, 10));
		assertEquals(List.of(.25f, .25f), List.of(alphas[0], alphas[1]));
		child.setPaintMode();
		assertEquals(List.of(.5f, .5f), List.of(alphas[0], alphas[1]));
		assertEquals(AlphaComposite.SrcOver, child.getComposite());
		root.dispose();
	}
}
