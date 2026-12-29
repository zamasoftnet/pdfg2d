package net.zamasoft.pdfg2d.gc;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import net.zamasoft.pdfg2d.gc.font.FontManager;
import net.zamasoft.pdfg2d.gc.image.GroupImageGC;
import net.zamasoft.pdfg2d.gc.image.Image;
import net.zamasoft.pdfg2d.gc.paint.Paint;
import net.zamasoft.pdfg2d.gc.text.Text;
import net.zamasoft.pdfg2d.gc.text.TextClip;

/**
 * A graphics context that records all graphics operations.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class RecorderGC extends NoOpGC {
	public sealed interface Command permits
			Begin, End, BeginScope, EndScope, BeginTextReplacement, EndTextReplacement, BeginTextRole, EndTextRole, SetReadingOrder,
			SetLineWidth, SetLinePattern, SetLineCap, SetLineJoin, SetMiterLimit,
			SetTextMode, SetStrokePaint, SetFillPaint, SetStrokeAlpha, SetFillAlpha, SetBlendMode,
			Transform, Clip, ClipText, ResetState, DrawImage, DrawImageEffects, Fill, FillBlurred, Draw, FillDraw, DrawText {
	}

	public record Begin() implements Command {
	}

	public record End() implements Command {
	}

	/** A null name opens an artifact, otherwise a figure (2026-12-27). */
	public record BeginScope(String alt) implements Command {
	}

	public record EndScope() implements Command {
	}

	/** Opens a semantic text-replacement scope during replay. */
	public record BeginTextReplacement(String logicalText) implements Command {
	}

	/** Closes the current semantic text-replacement scope during replay. */
	public record EndTextReplacement() implements Command {
	}

	/**
	 * Opens a text role scope during replay ({@link GC#beginTextRole}).
	 *
	 * @since 1.3
	 */
	public record BeginTextRole(net.zamasoft.pdfg2d.gc.text.TextRole role) implements Command {
	}

	/**
	 * Closes the innermost text role scope during replay.
	 *
	 * @since 1.3
	 */
	public record EndTextRole() implements Command {
	}

	public record SetReadingOrder(long order) implements Command {
	}

	public record SetLineWidth(double width) implements Command {
	}

	public record SetLinePattern(double[] pattern, double phase) implements Command {
		public SetLinePattern(final double[] pattern) {
			this(pattern, 0);
		}
	}

	public record SetLineCap(LineCap lineCap) implements Command {
	}

	public record SetLineJoin(LineJoin lineJoin) implements Command {
	}

	public record SetMiterLimit(double miterLimit) implements Command {
	}

	public record SetTextMode(TextMode textMode) implements Command {
	}

	public record SetStrokePaint(Paint paint) implements Command {
	}

	public record SetFillPaint(Paint paint) implements Command {
	}

	public record SetStrokeAlpha(float alpha) implements Command {
	}

	public record SetFillAlpha(float alpha) implements Command {
	}

	/** Blend mode change (2026-08-29). */
	public record SetBlendMode(net.zamasoft.pdfg2d.gc.paint.BlendMode mode) implements Command {
	}

	public record Transform(AffineTransform at) implements Command {
	}

	public record Clip(Shape shape) implements Command {
	}

	/**
	 * Painting clipped to text (2026-10-09): the commands the painter recorded, replayed through
	 * {@link GC#clipToText} so that the replay target clips the way it does when drawn directly.
	 */
	public record ClipText(TextClip clip, List<Command> commands) implements Command {
	}

	public record ResetState() implements Command {
	}

	public record DrawImage(Image image) implements Command {
	}

	/** Image drawing with effects (2026-08-29). Renders accurately if the replay target supports it, or without effects otherwise. */
	public record DrawImageEffects(Image image, GroupEffects effects) implements Command {
	}

	public record Fill(Shape shape) implements Command {
	}

	/** Blurred fill (2026-08-29). Becomes a regular fill if the replay target does not support it. */
	public record FillBlurred(Shape shape, double sigma) implements Command {
	}

	public record Draw(Shape shape) implements Command {
	}

	public record FillDraw(Shape shape) implements Command {
	}

	public record DrawText(Text text, double x, double y) implements Command {
	}

	protected final List<Command> contents = new ArrayList<>();

	/** Where commands are recorded: {@link #contents}, or the commands of a {@link ClipText} being recorded. */
	private List<Command> target = this.contents;

	/** What {@link #supports(Capability)} answers while recording. */
	private final java.util.function.Predicate<Capability> capabilities;

	/** Union of visible recorded content in this recorder's local user space. */
	private Rectangle2D contentBounds;

	/** A non-finite drawing operation makes a reduced bound unsafe to use. */
	private boolean contentBoundsUnknown;

	/** Whether anything was drawn, also what has no area of its own (a line of no width). */
	private boolean drawn;

	/** Nested replacement scopes are collapsed to their outermost scope. */
	private boolean inTextReplacement;

	private int scopeDepth;
	private StringBuilder figureNames;

	private void noteFigure(final String alt) {
		if (alt == null || this.scopeDepth != 0 || !(this instanceof RecorderGroupImageGC)) {
			return;
		}
		// A flattened PDF layer has only one paint for all its pictures (2026-12-27).
		if (this.figureNames == null) {
			this.figureNames = new StringBuilder();
		}
		if (!alt.isEmpty() && !this.figureNames.isEmpty()) {
			this.figureNames.append(' ');
		}
		this.figureNames.append(alt);
	}

	/**
	 * Creates a new RecorderGC.
	 * 
	 * @param fm the font manager
	 */
	public RecorderGC(final FontManager fm) {
		this(fm, false);
	}

	/**
	 * Creates a recorder, optionally advertising every capability while it
	 * captures deferred content. The all-capabilities variant prevents callers
	 * from committing to an approximation before the eventual replay backend is
	 * known.
	 *
	 * @param fm              the font manager
	 * @param allCapabilities whether {@link #supports(Capability)} returns true
	 */
	public RecorderGC(final FontManager fm, final boolean allCapabilities) {
		this(fm, allCapabilities ? capability -> true : capability -> false);
	}

	/**
	 * Creates a recorder that answers {@link #supports(Capability)} like the
	 * backend the recording will be replayed onto, so that callers take the same
	 * exact or approximate path as when drawing there directly. Groups created
	 * while recording answer the same.
	 *
	 * @param fm           the font manager
	 * @param capabilities what {@link #supports(Capability)} answers
	 */
	public RecorderGC(final FontManager fm, final java.util.function.Predicate<Capability> capabilities) {
		super(fm);
		this.capabilities = capabilities;
	}

	@Override
	public boolean supports(final Capability capability) {
		return capability != null && this.capabilities.test(capability);
	}

	@Override
	public State begin() {
		final var state = super.begin();
		this.target.add(new Begin());
		return state;
	}

	@Override
	public State beginArtifactScope() {
		// A held page otherwise replays shadows as additional body text (2026-12-27).
		return this.recordScope(null);
	}

	@Override
	public State beginFigureScope(final String alt) {
		this.noteFigure(alt);
		return this.recordScope(alt);
	}

	private State recordScope(final String alt) {
		++this.scopeDepth;
		this.target.add(new BeginScope(alt));
		return new State() {
			private boolean closed;

			@Override
			public void close() {
				if (!this.closed) {
					this.closed = true;
					--RecorderGC.this.scopeDepth;
					RecorderGC.this.target.add(new EndScope());
				}
			}
		};
	}

	@Override
	protected void restoreState() {
		super.restoreState();
		this.target.add(new End());
	}

	/**
	 * Records one semantic replacement scope for later vector replay. A nested
	 * request is a no-op so the replacement is never duplicated.
	 */
	@Override
	public State beginTextReplacement(final String logicalText) {
		if (this.inTextReplacement) {
			return GC.NO_OP_STATE;
		}
		final String replacement = java.util.Objects.requireNonNull(logicalText, "logicalText");
		this.inTextReplacement = true;
		this.target.add(new BeginTextReplacement(replacement));
		return new State() {
			private boolean closed;

			@Override
			public void close() {
				if (this.closed) {
					return;
				}
				this.closed = true;
				RecorderGC.this.target.add(new EndTextReplacement());
				RecorderGC.this.inTextReplacement = false;
			}
		};
	}

	/**
	 * Records one text role scope for later replay. Unlike text replacement, role scopes nest.
	 */
	@Override
	public State beginTextRole(final net.zamasoft.pdfg2d.gc.text.TextRole role) {
		this.target.add(new BeginTextRole(java.util.Objects.requireNonNull(role, "role")));
		return new State() {
			private boolean closed;

			@Override
			public void close() {
				if (this.closed) {
					return;
				}
				this.closed = true;
				RecorderGC.this.target.add(new EndTextRole());
			}
		};
	}

	@Override
	public void setReadingOrder(final long order) {
		this.target.add(new SetReadingOrder(order));
	}

	@Override
	public void setLineWidth(final double lineWidth) {
		super.setLineWidth(lineWidth);
		this.target.add(new SetLineWidth(lineWidth));
	}

	@Override
	public void setLinePattern(final double[] linePattern) {
		this.setLinePattern(linePattern, 0);
	}

	@Override
	public void setLinePattern(final double[] linePattern, final double phase) {
		final double[] statePattern = linePattern == null ? null : linePattern.clone();
		super.setLinePattern(statePattern, phase);
		this.target.add(new SetLinePattern(statePattern == null ? null : statePattern.clone(), this.linePhase));
	}

	@Override
	public void setLineJoin(final LineJoin lineJoin) {
		super.setLineJoin(lineJoin);
		this.target.add(new SetLineJoin(lineJoin));
	}

	@Override
	public void setMiterLimit(final double miterLimit) {
		super.setMiterLimit(miterLimit);
		this.target.add(new SetMiterLimit(miterLimit));
	}

	@Override
	public void setLineCap(final LineCap lineCap) {
		super.setLineCap(lineCap);
		this.target.add(new SetLineCap(lineCap));
	}

	@Override
	public void setStrokePaint(final Paint paint) throws GraphicsException {
		super.setStrokePaint(paint);
		this.target.add(new SetStrokePaint(paint));
	}

	@Override
	public void setFillPaint(final Paint paint) throws GraphicsException {
		super.setFillPaint(paint);
		this.target.add(new SetFillPaint(paint));
	}

	@Override
	public void setStrokeAlpha(final float alpha) {
		super.setStrokeAlpha(alpha);
		this.target.add(new SetStrokeAlpha(alpha));
	}

	@Override
	public void setFillAlpha(final float alpha) {
		super.setFillAlpha(alpha);
		this.target.add(new SetFillAlpha(alpha));
	}

	@Override
	public void setBlendMode(final net.zamasoft.pdfg2d.gc.paint.BlendMode mode) {
		super.setBlendMode(mode);
		this.target.add(new SetBlendMode(this.blendMode));
	}

	@Override
	public void setTextMode(final TextMode textMode) {
		super.setTextMode(textMode);
		this.target.add(new SetTextMode(textMode));
	}

	@Override
	public void transform(final AffineTransform at) {
		super.transform(at);
		this.target.add(new Transform(new AffineTransform(at)));
	}

	@Override
	public void clip(final Shape clip) {
		super.clip(clip);
		this.target.add(new Clip(snapshot(clip)));
	}

	@Override
	public void clipToText(final TextClip clip, final Painter painter) throws GraphicsException {
		if (clip.isEmpty()) {
			return;
		}
		final List<Command> outer = this.target;
		final List<Command> commands = new ArrayList<>();
		this.target = commands;
		try (final State state = this.begin()) {
			painter.paint(this);
		} finally {
			this.target = outer;
		}
		this.target.add(new ClipText(clip, List.copyOf(commands)));
	}

	@Override
	public void resetState() {
		super.resetState();
		this.target.add(new ResetState());
	}

	@Override
	public void drawImage(final Image image) throws GraphicsException {
		super.drawImage(image);
		this.noteImage(image, null);
		this.target.add(new DrawImage(image));
	}

	@Override
	public void drawImage(final Image image, final GroupEffects effects) throws GraphicsException {
		this.noteImage(image, effects);
		this.target.add(new DrawImageEffects(image, snapshot(effects)));
	}

	@Override
	public void fill(final Shape shape) {
		super.fill(shape);
		this.growShapeBounds(shape, 0);
		this.target.add(new Fill(snapshot(shape)));
	}

	@Override
	public void fillBlurred(final Shape shape, final double sigma) {
		this.growShapeBounds(shape, finitePositive(sigma) ? 3 * sigma : 0);
		this.target.add(new FillBlurred(snapshot(shape), sigma));
	}

	@Override
	public void draw(final Shape shape) {
		super.draw(shape);
		this.growShapeBounds(shape, Math.abs(this.lineWidth) / 2);
		this.target.add(new Draw(snapshot(shape)));
	}

	@Override
	public void fillDraw(final Shape shape) {
		super.fillDraw(shape);
		this.growShapeBounds(shape, Math.abs(this.lineWidth) / 2);
		this.target.add(new FillDraw(snapshot(shape)));
	}

	@Override
	public void drawText(final Text text, final double x, final double y) throws GraphicsException {
		super.drawText(text, x, y);
		if (text != null) {
			this.drawn = true;
			final double advance = text.getAdvance();
			final double ascent = text.getAscent();
			final double descent = text.getDescent();
			final double squareRadius = Math.max(Math.abs(advance), Math.abs(ascent + descent));
			this.growTransformedBounds(new Rectangle2D.Double(x, y - ascent, advance, ascent + descent));
			this.growTransformedBounds(new Rectangle2D.Double(x - squareRadius, y - squareRadius,
					2 * squareRadius, 2 * squareRadius));
		}
		this.target.add(new DrawText(text, x, y));
	}

	private void growShapeBounds(final Shape shape, final double padding) {
		if (shape == null) {
			return;
		}
		this.drawn = true;
		final Rectangle2D bounds = shape.getBounds2D();
		if (!finite(bounds) || !Double.isFinite(padding)) {
			this.contentBoundsUnknown = true;
			return;
		}
		this.growTransformedBounds(expand(bounds, Math.max(0, padding)));
	}

	private void noteImage(final Image image, final GroupEffects effects) {
		if (image == null) {
			return;
		}
		Rectangle2D bounds = null;
		if (image instanceof RecorderImage recorded) {
			this.noteFigure(recorded.getAltString());
			bounds = recorded.getContentBounds();
			if (recorded.isBlank()) {
				return;
			}
		}
		this.drawn = true;
		if (bounds == null || bounds.isEmpty()) {
			bounds = new Rectangle2D.Double(0, 0, image.getWidth(), image.getHeight());
		}
		if (!finite(bounds)) {
			this.contentBoundsUnknown = true;
			return;
		}
		if (effects != null) {
			final double blurRadius = finitePositive(effects.blurSigma()) ? 3 * effects.blurSigma() : 0;
			final Rectangle2D filtered = expand(bounds, blurRadius);
			bounds = filtered;
			final GroupEffects.DropShadow shadow = effects.dropShadow();
			if (shadow != null) {
				if (!Double.isFinite(shadow.dx()) || !Double.isFinite(shadow.dy())
						|| !Double.isFinite(shadow.sigma())) {
					this.contentBoundsUnknown = true;
					return;
				}
				final double shadowRadius = finitePositive(shadow.sigma()) ? 3 * shadow.sigma() : 0;
				final Rectangle2D shadowBounds = expand(filtered, shadowRadius);
				shadowBounds.setRect(shadowBounds.getX() + shadow.dx(), shadowBounds.getY() + shadow.dy(),
						shadowBounds.getWidth(), shadowBounds.getHeight());
				bounds = bounds.createUnion(shadowBounds);
			}
		}
		this.growTransformedBounds(bounds);
	}

	private void growTransformedBounds(final Rectangle2D bounds) {
		if (bounds == null || bounds.isEmpty()) {
			return;
		}
		final Rectangle2D transformed = this.transform.createTransformedShape(bounds).getBounds2D();
		if (!finite(transformed)) {
			this.contentBoundsUnknown = true;
			return;
		}
		if (this.contentBounds == null) {
			this.contentBounds = new Rectangle2D.Double(transformed.getX(), transformed.getY(),
					transformed.getWidth(), transformed.getHeight());
		} else {
			this.contentBounds = this.contentBounds.createUnion(transformed);
		}
	}

	protected final Rectangle2D contentBoundsSnapshot() {
		if (this.contentBoundsUnknown || this.contentBounds == null) {
			return null;
		}
		return new Rectangle2D.Double(this.contentBounds.getX(), this.contentBounds.getY(),
				this.contentBounds.getWidth(), this.contentBounds.getHeight());
	}

	private static Rectangle2D expand(final Rectangle2D bounds, final double padding) {
		return new Rectangle2D.Double(bounds.getX() - padding, bounds.getY() - padding,
				bounds.getWidth() + 2 * padding, bounds.getHeight() + 2 * padding);
	}

	private static boolean finitePositive(final double value) {
		return Double.isFinite(value) && value > 0;
	}

	private static boolean finite(final Rectangle2D bounds) {
		return bounds != null
				&& Double.isFinite(bounds.getMinX()) && Double.isFinite(bounds.getMinY())
				&& Double.isFinite(bounds.getMaxX()) && Double.isFinite(bounds.getMaxY());
	}

	private static Shape snapshot(final Shape shape) {
		if (shape == null) {
			return null;
		}
		// Keep the kind of shape (2026-10-04). Java2D fills an axis-aligned
		// rectangle on its own path (crisp pixel edges); the same rectangle as a
		// path is antialiased at fractional edges, so a replayed page differed
		// from the page drawn directly
		if (shape instanceof java.awt.geom.RectangularShape rectangular) {
			return (Shape) rectangular.clone();
		}
		if (shape instanceof java.awt.geom.Line2D line) {
			return (Shape) line.clone();
		}
		return new Path2D.Double(shape);
	}

	private static GroupEffects snapshot(final GroupEffects effects) {
		if (effects == null || effects.colorMatrix() == null) {
			return effects;
		}
		return new GroupEffects(effects.colorMatrix().clone(), effects.blurSigma(), effects.dropShadow(),
				effects.opacity());
	}

	/**
	 * An image that records graphics operations.
	 */
	public static class RecorderImage extends NoOpImage {
		protected final Page page;
		private final Rectangle2D contentBounds;

		/** Whether nothing was drawn. */
		boolean blank;
		private String alt;

		@Override
		public String getAltString() {
			return this.alt;
		}

		/**
		 * The recorder's state when the group was created, or {@code null} when
		 * unknown (see {@link Page#drawTo}).
		 */
		CreationState created;

		/**
		 * Creates a new RecorderImage.
		 * 
		 * @param width  the width
		 * @param height the height
		 * @param page   the page containing recorded operations
		 */
		public RecorderImage(final double width, final double height, final Page page) {
			this(width, height, page, null);
		}

		/**
		 * Creates a recorded image with its conservative visible-content bounds.
		 *
		 * @param width         the nominal width
		 * @param height        the nominal height
		 * @param page          the page containing recorded operations
		 * @param contentBounds visible content in group-local user space, or
		 *                      {@code null} when no bound is available
		 */
		public RecorderImage(final double width, final double height, final Page page,
				final Rectangle2D contentBounds) {
			super(width, height);
			this.page = page;
			this.contentBounds = contentBounds == null ? null
					: new Rectangle2D.Double(contentBounds.getX(), contentBounds.getY(),
							contentBounds.getWidth(), contentBounds.getHeight());
		}

		/**
		 * Returns a defensive copy of the recorded content bounds.
		 *
		 * @return content bounds in group-local user space, or {@code null} when
		 *         nothing was drawn (or a finite conservative bound was unavailable)
		 */
		public Rectangle2D getContentBounds() {
			return this.contentBounds == null ? null
					: new Rectangle2D.Double(this.contentBounds.getX(), this.contentBounds.getY(),
							this.contentBounds.getWidth(), this.contentBounds.getHeight());
		}

		/**
		 * Whether nothing was drawn: neither pixels nor a layer are needed for it.
		 *
		 * @return {@code true} for a group that only set states or clips
		 */
		public boolean isBlank() {
			return this.blank;
		}

		@Override
		public void drawTo(final GC gc) throws GraphicsException {
			this.page.drawTo(gc);
		}

		/**
		 * Returns the recorded operations of this group.
		 *
		 * @return the recorded page
		 */
		public Page getPage() {
			return this.page;
		}
	}

	/**
	 * A group image graphics context that records operations.
	 */
	public static class RecorderGroupImageGC extends RecorderGC implements GroupImageGC {
		private final double width, height;

		/** The parent's state when this group was created. */
		CreationState created;

		/**
		 * Creates a new RecorderGroupImageGC.
		 * 
		 * @param fm     the font manager
		 * @param width  the width
		 * @param height the height
		 */
		public RecorderGroupImageGC(final FontManager fm, final double width, final double height) {
			this(fm, width, height, false);
		}

		/**
		 * Creates a recording group with an explicit capability-advertising mode.
		 *
		 * @param fm              the font manager
		 * @param width           the width
		 * @param height          the height
		 * @param allCapabilities whether all capabilities are advertised while recording
		 */
		public RecorderGroupImageGC(final FontManager fm, final double width, final double height,
				final boolean allCapabilities) {
			this(fm, width, height, allCapabilities ? capability -> true : capability -> false);
		}

		/**
		 * Creates a recording group that answers {@link #supports(Capability)} with
		 * the given predicate.
		 *
		 * @param fm           the font manager
		 * @param width        the width
		 * @param height       the height
		 * @param capabilities what {@link #supports(Capability)} answers
		 */
		public RecorderGroupImageGC(final FontManager fm, final double width, final double height,
				final java.util.function.Predicate<Capability> capabilities) {
			super(fm, capabilities);
			this.width = width;
			this.height = height;
		}

		@Override
		public Image finish() throws GraphicsException {
			final var page = this.getPage();
			final RecorderImage image = new RecorderImage(this.width, this.height, page,
					this.contentBoundsSnapshot());
			image.created = this.created;
			image.blank = !super.drawn;
			final StringBuilder names = super.figureNames;
			image.alt = names == null ? null : names.toString();
			return image;
		}
	}

	/**
	 * The transparency and blend state of the recorder when a group was created
	 * (2026-10-04). Some backends (Java2D) start a group with the parent's
	 * current state. Callers create a group first and set the opacity before
	 * drawing it, but a replay creates the group just before drawing it, so it
	 * restores this state around the creation.
	 */
	record CreationState(float fillAlpha, float strokeAlpha, net.zamasoft.pdfg2d.gc.paint.BlendMode blendMode) {
	}

	@Override
	public GroupImageGC createGroupImage(final double width, final double height) throws GraphicsException {
		final RecorderGroupImageGC group = new RecorderGroupImageGC(this.getFontManager(), width, height,
				this.capabilities);
		group.created = new CreationState(this.getFillAlpha(), this.getStrokeAlpha(), this.blendMode);
		return group;
	}

	/**
	 * Returns the page containing the recorded operations.
	 * 
	 * @return the recorded page
	 */
	public Page getPage() {
		return new Page(List.copyOf(this.contents));
	}

	/**
	 * Represents a page of recorded graphics operations.
	 */
	public record Page(List<Command> commands) {

		/**
		 * Replays the recorded operations to the given graphics context.
		 * 
		 * @param gc the graphics context
		 */
		public void drawTo(final GC gc) {
			replay(this.commands, gc);
		}

		private static void replay(final List<Command> commands, final GC gc) {
			// Balanced Begin/End records are guaranteed by construction: an
			// End is only recorded when a State handle is closed.
			final var states = new ArrayDeque<GC.State>();
			final var replacements = new ArrayDeque<GC.State>();
			final var roles = new ArrayDeque<GC.State>();
			for (final var cmd : commands) {
				switch (cmd) {
					case Begin() -> states.push(gc.begin());
					case End() -> states.pop().close();
					case BeginScope(String alt) -> states.push(alt == null ? gc.beginArtifactScope() : gc.beginFigureScope(alt));
					case EndScope() -> states.pop().close();
					case BeginTextReplacement(String logicalText) ->
						replacements.push(gc.beginTextReplacement(logicalText));
					case EndTextReplacement() -> replacements.pop().close();
					case BeginTextRole(net.zamasoft.pdfg2d.gc.text.TextRole role) -> roles.push(gc.beginTextRole(role));
					case EndTextRole() -> roles.pop().close();
					case SetReadingOrder(long order) -> gc.setReadingOrder(order);
					case SetLineWidth(double width) -> gc.setLineWidth(width);
					case SetLinePattern(double[] pattern, double phase) ->
						gc.setLinePattern(pattern == null ? null : pattern.clone(), phase);
					case SetLineCap(LineCap lineCap) -> gc.setLineCap(lineCap);
					case SetLineJoin(LineJoin lineJoin) -> gc.setLineJoin(lineJoin);
					case SetMiterLimit(double miterLimit) -> gc.setMiterLimit(miterLimit);
					case SetTextMode(TextMode textMode) -> gc.setTextMode(textMode);
					case SetStrokePaint(Paint paint) -> gc.setStrokePaint(paint);
					case SetFillPaint(Paint paint) -> gc.setFillPaint(paint);
					case SetStrokeAlpha(float alpha) -> gc.setStrokeAlpha(alpha);
					case SetFillAlpha(float alpha) -> gc.setFillAlpha(alpha);
					case SetBlendMode(net.zamasoft.pdfg2d.gc.paint.BlendMode mode) -> gc.setBlendMode(mode);
					case Transform(AffineTransform at) -> gc.transform(new AffineTransform(at));
					case Clip(Shape shape) -> gc.clip(shape);
					case ClipText(TextClip clip, List<Command> painted) -> gc.clipToText(clip, g -> replay(painted, g));
					case ResetState() -> gc.resetState();
					case DrawImage(Image image) -> gc.drawImage(materialize(image, gc, false));
					case DrawImageEffects(Image image, GroupEffects effects) -> {
						// A PDF Form loses the inner filter. Java2D must clip after filtering (2026-12-27).
						if (image instanceof RecorderImage && gc.rasterizesGroupEffects()
								&& gc.drawGroupEffects(image, effects) != GC.GroupEffectsResult.UNSUPPORTED) {
							break;
						}
						gc.drawImage(materialize(image, gc, true), effects);
					}
					case Fill(Shape shape) -> gc.fill(shape);
					case FillBlurred(Shape shape, double sigma) -> gc.fillBlurred(shape, sigma);
					case Draw(Shape shape) -> gc.draw(shape);
					case FillDraw(Shape shape) -> gc.fillDraw(shape);
					case DrawText(Text text, double x, double y) -> gc.drawText(text, x, y);
				}
			}
		}

		private static Image materialize(final Image image, final GC gc, final boolean filter) {
			if (!(image instanceof RecorderImage recorded)) {
				return image;
			}
			// Create the group under the state it was created under when recorded.
			// The replay reaches this point after the opacity of the group was set
			// (a Java2D group would take it over and the opacity would apply twice)
			final CreationState created = recorded.created;
			final float fillAlpha = gc.getFillAlpha();
			final float strokeAlpha = gc.getStrokeAlpha();
			final net.zamasoft.pdfg2d.gc.paint.BlendMode blendMode = gc.getBlendMode();
			final boolean swap = created != null && (created.fillAlpha() != fillAlpha
					|| created.strokeAlpha() != strokeAlpha || created.blendMode() != blendMode);
			final GroupImageGC group;
			if (swap) {
				gc.setFillAlpha(created.fillAlpha());
				gc.setStrokeAlpha(created.strokeAlpha());
				gc.setBlendMode(created.blendMode());
			}
			try {
				group = filter ? gc.createFilterGroup(recorded.getWidth(), recorded.getHeight())
						: gc.createGroupImage(recorded.getWidth(), recorded.getHeight());
			} finally {
				if (swap) {
					gc.setFillAlpha(fillAlpha);
					gc.setStrokeAlpha(strokeAlpha);
					gc.setBlendMode(blendMode);
				}
			}
			// A gray SVG page may itself be recorded. Do not copy the layer just to record it again (2026-12-27).
			if (group instanceof RecorderGroupImageGC) {
				return recorded;
			}
			recorded.page.drawTo(group);
			return group.finish();
		}
	}
}
