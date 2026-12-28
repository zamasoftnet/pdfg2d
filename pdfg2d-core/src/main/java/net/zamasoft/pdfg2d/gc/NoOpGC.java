package net.zamasoft.pdfg2d.gc;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;

import net.zamasoft.pdfg2d.gc.font.FontManager;
import net.zamasoft.pdfg2d.gc.image.GroupImageGC;
import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.text.Text;

/**
 * A dummy graphics context that does nothing.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class NoOpGC implements GC {
	/**
	 * Represents a saved graphics state that is pushed onto the state stack by
	 * {@link NoOpGC#begin()} and popped off when the returned handle is closed.
	 */
	protected record GraphicsState(
			AffineTransform transform,
			double lineWidth,
			double[] linePattern,
			double linePhase,
			LineJoin lineJoin,
			double miterLimit,
			LineCap lineCap,
			Paint strokePaint,
			Paint fillPaint,
			float fillAlpha,
			float strokeAlpha,
			TextMode textMode,
			net.zamasoft.pdfg2d.gc.paint.BlendMode blendMode) {

		public GraphicsState(final NoOpGC gc) {
			this(new AffineTransform(gc.transform), gc.lineWidth, gc.linePattern, gc.linePhase, gc.lineJoin, gc.miterLimit,
					gc.lineCap, gc.strokePaint, gc.fillPaint, gc.fillAlpha, gc.strokeAlpha, gc.textMode, gc.blendMode);
		}

		public void restore(final NoOpGC gc) {
			gc.transform = this.transform;
			gc.lineWidth = this.lineWidth;
			gc.linePattern = this.linePattern;
			gc.linePhase = this.linePhase;
			gc.lineJoin = this.lineJoin;
			gc.miterLimit = this.miterLimit;
			gc.lineCap = this.lineCap;
			gc.fillPaint = this.fillPaint;
			gc.strokePaint = this.strokePaint;
			gc.fillAlpha = this.fillAlpha;
			gc.strokeAlpha = this.strokeAlpha;
			gc.textMode = this.textMode;
			gc.blendMode = this.blendMode;
		}
	}

	protected AffineTransform transform = new AffineTransform();

	protected double lineWidth = 1;

	protected double[] linePattern = GC.STROKE_SOLID;
	protected double linePhase;

	protected LineJoin lineJoin = LineJoin.MITER;

	protected double miterLimit = 10;

	protected LineCap lineCap = GC.LineCap.BUTT;

	protected Paint strokePaint;

	protected Paint fillPaint;

	protected float fillAlpha = 1, strokeAlpha = 1;

	/** Blend mode (2026-08-29); tracked so that recorders and wrappers can replay it. */
	protected net.zamasoft.pdfg2d.gc.paint.BlendMode blendMode = net.zamasoft.pdfg2d.gc.paint.BlendMode.NORMAL;

	protected TextMode textMode = TextMode.FILL;

	protected final ArrayList<GraphicsState> stack = new ArrayList<>();

	protected final FontManager fm;

	/**
	 * Creates a new NoOpGC.
	 * 
	 * @param fm the font manager
	 */
	public NoOpGC(final FontManager fm) {
		this.fm = fm;
	}

	@Override
	public FontManager getFontManager() {
		return this.fm;
	}

	@Override
	public State begin() {
		this.stack.add(new GraphicsState(this));
		return this.newState();
	}

	/**
	 * Restores the most recently saved graphics state; invoked exactly once
	 * when a {@link State} returned by {@link #begin()} is closed.
	 */
	protected void restoreState() {
		final var state = this.stack.removeLast();
		state.restore(this);
	}

	/**
	 * Creates a state handle that calls {@link #restoreState()} on the first
	 * close and ignores subsequent closes.
	 *
	 * @return the state handle
	 */
	protected final State newState() {
		return new State() {
			private boolean closed;

			@Override
			public void close() throws GraphicsException {
				if (this.closed) {
					return;
				}
				this.closed = true;
				NoOpGC.this.restoreState();
			}
		};
	}

	@Override
	public void setLineWidth(final double lineWidth) {
		this.lineWidth = lineWidth;
	}

	@Override
	public double getLineWidth() {
		return this.lineWidth;
	}

	@Override
	public void setLinePattern(final double[] linePattern) {
		this.setLinePattern(linePattern, 0);
	}

	@Override
	public void setLinePattern(final double[] linePattern, final double phase) {
		this.linePattern = linePattern;
		this.linePhase = linePattern == null || linePattern.length == 0 ? 0 : phase;
	}

	@Override
	public double getLinePhase() {
		return this.linePhase;
	}

	@Override
	public double[] getLinePattern() {
		return this.linePattern;
	}

	@Override
	public void setLineJoin(final LineJoin lineJoin) {
		this.lineJoin = lineJoin;
	}

	@Override
	public LineJoin getLineJoin() {
		return this.lineJoin;
	}

	@Override
	public void setMiterLimit(final double miterLimit) {
		this.miterLimit = miterLimit;
	}

	@Override
	public double getMiterLimit() {
		return this.miterLimit;
	}

	@Override
	public void setLineCap(final LineCap lineCap) {
		this.lineCap = lineCap;
	}

	@Override
	public LineCap getLineCap() {
		return this.lineCap;
	}

	@Override
	public void setStrokePaint(final Paint paint) throws GraphicsException {
		this.strokePaint = paint;
		this.strokeAlpha = alphaOf(paint);
	}

	/** The alpha a paint is set with, as in the PDF output, which a caller may set to another after it. */
	private static float alphaOf(final Paint paint) {
		return paint instanceof final net.zamasoft.pdfg2d.gc.paint.Color color ? color.getAlpha() : 1;
	}

	@Override
	public Paint getStrokePaint() {
		return this.strokePaint;
	}

	@Override
	public void setFillPaint(final Paint paint) throws GraphicsException {
		this.fillPaint = paint;
		this.fillAlpha = alphaOf(paint);
	}

	@Override
	public Paint getFillPaint() {
		return this.fillPaint;
	}

	@Override
	public void setStrokeAlpha(final float alpha) {
		this.strokeAlpha = alpha;
	}

	@Override
	public float getStrokeAlpha() {
		return this.strokeAlpha;
	}

	@Override
	public void setFillAlpha(final float alpha) {
		this.fillAlpha = alpha;
	}

	@Override
	public float getFillAlpha() {
		return this.fillAlpha;
	}

	@Override
	public void setBlendMode(final net.zamasoft.pdfg2d.gc.paint.BlendMode mode) {
		this.blendMode = mode == null ? net.zamasoft.pdfg2d.gc.paint.BlendMode.NORMAL : mode;
	}

	@Override
	public net.zamasoft.pdfg2d.gc.paint.BlendMode getBlendMode() {
		return this.blendMode;
	}

	@Override
	public void setTextMode(final TextMode textMode) {
		this.textMode = textMode;
	}

	@Override
	public TextMode getTextMode() {
		return this.textMode;
	}

	@Override
	public void transform(final AffineTransform at) {
		this.transform.concatenate(at);
	}

	@Override
	public AffineTransform getTransform() {
		return this.transform;
	}

	@Override
	public void clip(final Shape clip) {
		// ignore
	}

	@Override
	public void resetState() {
		final var state = this.stack.getLast();
		state.restore(this);
	}

	@Override
	public void drawImage(final Image image) throws GraphicsException {
		// ignore
	}

	@Override
	public void fill(final Shape shape) {
		// ignore
	}

	@Override
	public void draw(final Shape shape) {
		// ignore
	}

	@Override
	public void fillDraw(final Shape shape) {
		// ignore
	}

	@Override
	public void drawText(final Text text, final double x, final double y) throws GraphicsException {
		// ignore
	}

	/**
	 * A dummy image that does nothing.
	 */
	public static class NoOpImage implements Image {
		protected final double width, height;

		/**
		 * Creates a new NoOpImage.
		 * 
		 * @param width  the width
		 * @param height the height
		 */
		public NoOpImage(final double width, final double height) {
			this.width = width;
			this.height = height;
		}

		@Override
		public double getWidth() {
			return this.width;
		}

		@Override
		public double getHeight() {
			return this.height;
		}

		@Override
		public void drawTo(final GC gc) throws GraphicsException {
			// ignore
		}

		@Override
		public String getAltString() {
			return "";
		}
	}

	/**
	 * A dummy group image graphics context that does nothing.
	 */
	public static class NoOpGroupImageGC extends NoOpGC implements GroupImageGC {
		private final double width, height;

		/**
		 * Creates a new NoOpGroupImageGC.
		 * 
		 * @param fm     the font manager
		 * @param width  the width
		 * @param height the height
		 */
		public NoOpGroupImageGC(final FontManager fm, final double width, final double height) {
			super(fm);
			this.width = width;
			this.height = height;
		}

		@Override
		public Image finish() throws GraphicsException {
			return new NoOpImage(this.width, this.height);
		}
	}

	@Override
	public GroupImageGC createGroupImage(final double width, final double height) throws GraphicsException {
		return new NoOpGroupImageGC(this.getFontManager(), width, height);
	}
}
