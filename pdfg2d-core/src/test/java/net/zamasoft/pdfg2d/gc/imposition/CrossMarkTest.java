package net.zamasoft.pdfg2d.gc.imposition;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Shape;
import java.awt.geom.Line2D;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.NoOpGC;

class CrossMarkTest {

	/** Twice a large bleed put the crossing outside the sheet (2026-12-28). */
	@Test
	void crossInsideMargin() throws Exception {
		for (double bleed : new double[] { 2, 14 }) {
			var lines = new ArrayList<Line2D>();
			var gc = new NoOpGC(null) {
				@Override
				public void draw(Shape shape) {
					lines.add((Line2D) shape);
				}
			};
			PrinterMarks.drawCross(gc, 100, 80, Trims.uniform(24, bleed));
			double gap = bleed == 2 ? 4 : 19;
			assertTrue(lines.stream().anyMatch(line -> line.getY1() == 24 - gap && line.getY2() == 24 - gap
					&& line.getX1() < 74 && line.getX2() > 74), "Missing top crossing for bleed " + bleed);
		}
	}
}
