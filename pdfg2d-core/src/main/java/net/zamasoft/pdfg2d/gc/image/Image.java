package net.zamasoft.pdfg2d.gc.image;

import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GraphicsException;

/**
 * Represents an image.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public interface Image {
	/**
	 * Intrinsic dimension type (css-images-3 §sizing, 2026-08-27).
	 * Raster images always use SIZE. SVGs without width/height attributes have only
	 * the viewBox aspect ratio (RATIO), or no dimension information (NONE) if viewBox is also absent.
	 * For background-size:auto, background drawing uses this to choose the default sizing rule
	 * (SIZE=original size, RATIO=contain constraint, NONE=fill the positioning area).
	 * An SVG with a viewBox and a width or height of 0 is EMPTY: it takes no room by itself, and has the ratio of its
	 * viewBox where one side is given (2026-12-27).
	 */
	public enum Intrinsic {
		SIZE, RATIO, EMPTY, NONE;
	}

	/**
	 * Returns the intrinsic dimension type (see {@link Intrinsic}).
	 * {@link #getWidth()}/{@link #getHeight()} return concrete drawing values
	 * (viewBox dimensions or the default 300x150) even for RATIO/EMPTY/NONE.
	 * This method distinguishes whether those values are intrinsic dimensions or substitutes.
	 *
	 * @return intrinsic dimension type
	 */
	public default Intrinsic getIntrinsic() {
		return Intrinsic.SIZE;
	}

	/**
	 * Whether lengths in the image keep their size when it is drawn larger or smaller (2026-12-27): whoever draws it has to
	 * ask {@link #viewport} for the size of the box itself, not only for its ratio.
	 *
	 * @return whether the size of the box matters
	 */
	public default boolean keepsLengths() {
		return this.getIntrinsic() == Intrinsic.NONE;
	}

	/**
	 * Returns the image width.
	 * 
	 * @return the width
	 */
	public double getWidth();

	/**
	 * Returns the image height.
	 * 
	 * @return the height
	 */
	public double getHeight();

	/**
	 * Draws the image.
	 * 
	 * @param gc the graphics context
	 * @throws GraphicsException if a graphics error occurs
	 */
	public void drawTo(final GC gc) throws GraphicsException;

	/**
	 * Returns the alternative string for the image.
	 * 
	 * @return the alternative string
	 */
	public String getAltString();

	/**
	 * Returns this image laid out anew in a viewport of the given size, in this image's units, or null when it is only
	 * scaled to a size (2026-11-26). An SVG with a viewBox fits its viewBox into the viewport by its
	 * preserveAspectRatio, as browsers draw an SVG in a box of another ratio: a 32 x 32 icon in a 20 x 200 box stays
	 * round. A raster image is stretched.
	 *
	 * @param width  the viewport's width
	 * @param height the viewport's height
	 * @return the image of that size, or null
	 */
	public default Image viewport(final double width, final double height) {
		return null;
	}
}
