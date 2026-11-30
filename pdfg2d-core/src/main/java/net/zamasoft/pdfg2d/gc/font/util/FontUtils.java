package net.zamasoft.pdfg2d.gc.font.util;

import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;

import net.zamasoft.pdfg2d.font.DrawableFont;
import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.ImageFont;
import net.zamasoft.pdfg2d.font.ShapedFont;
import net.zamasoft.pdfg2d.gc.GC;
import net.zamasoft.pdfg2d.gc.GC.TextMode;
import net.zamasoft.pdfg2d.gc.GraphicsException;

import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.paint.Paint;

import net.zamasoft.pdfg2d.gc.text.Text;

/**
 * Utility class for text drawing and font related operations.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public final class FontUtils {
	private FontUtils() {
		// unused
	}

	/**
	 * Normalizes the font name by converting to uppercase and removing hyphens and
	 * spaces.
	 * 
	 * @param fontName the font name
	 * @return the normalized font name
	 */
	public static String normalizeName(final String fontName) {
		final var buff = new StringBuilder();
		for (int i = 0; i < fontName.length(); ++i) {
			final var ch = fontName.charAt(i);
			if (Character.isWhitespace(ch) || ch == '-' || ch == '_') {
				continue;
			}
			buff.append(Character.toUpperCase(ch));
		}
		return buff.toString();
	}

	/**
	 * Creates a transform that turns a horizontal writing font sideways for vertical writing.
	 * Adjusts by the center of the font BBox to center the rotated glyph bounds (ink) on the line after a 90-degree rotation.
	 *
	 * @param source   font source
	 * @param fontSize font size
	 * @return transform for sideways orientation
	 */
	public static AffineTransform createSidewaysTransform(final FontSource source, final double fontSize) {
		final var transform = AffineTransform.getRotateInstance(Math.PI / 2.0);
		final var bbox = source.getBBox();
		final var dy = ((bbox.lly() + bbox.ury()) * fontSize / FontSource.DEFAULT_UNITS_PER_EM) / 2.0;
		transform.translate(0, dy);
		return transform;
	}

	/**
	 * Adds text to the path. Emoji characters are excluded.
	 * 
	 * @param path      the path to add content to
	 * @param font      the font
	 * @param text      the text to draw
	 * @param transform the transform to apply
	 */
	public static void addTextPath(final GeneralPath path, final ShapedFont font, final Text text,
			final AffineTransform transform) {
		final var fontStyle = text.getFontStyle();
		final var direction = fontStyle.getDirection();
		final var fontSize = fontStyle.getSize();
		final var glyphCount = text.getGlyphCount();
		final var glyphIds = text.getGlyphIds();
		final var letterSpacing = text.getLetterSpacing();
		final net.zamasoft.pdfg2d.gc.text.GlyphAdvances xadvances = text.xAdvances();
		final var fm = text.getFontMetrics();

		final var s = fontSize / FontSource.DEFAULT_UNITS_PER_EM;
		final var at = AffineTransform.getScaleInstance(s, s);

		final var verticalFont = direction == Direction.TB && font.getFontSource().getDirection() == direction;
		final var sideways = direction == Direction.TB && !verticalFont
				? createSidewaysTransform(font.getFontSource(), fontSize) : null;
		AffineTransform oblique = null;
		final var style = fontStyle.getStyle();
		if (style != Style.NORMAL && !font.getFontSource().isItalic() && fontStyle.getSynthesisStyle()) {
			// Simulate italic manually
			if (verticalFont) {
				oblique = AffineTransform.getShearInstance(0, 0.25);
			} else {
				oblique = AffineTransform.getShearInstance(-0.25, 0);
			}
		}

		if (verticalFont) {
			// Vertical writing mode
			// Vertical font
			at.preConcatenate(AffineTransform.getTranslateInstance(-fontSize / 2.0, 0));
			int pgid = 0;
			for (int i = 0; i < glyphCount; ++i) {
				final var gid = glyphIds[i];
				if (i == 0 && xadvances != null && xadvances.get(0) != 0) {
					at.preConcatenate(AffineTransform.getTranslateInstance(0, xadvances.get(0)));
				} else if (i > 0) {
					double dy = fm.getAdvance(pgid) + letterSpacing;
					dy -= fm.getKerning(pgid, gid);
					if (xadvances != null) {
						dy += xadvances.get(i);
					}
					at.preConcatenate(AffineTransform.getTranslateInstance(0, dy));
				}
				pgid = gid;
				var shape = ((ShapedFont) font).getShapeByGID(gid);
				if (shape != null) {
					final var at2 = new AffineTransform(transform);
					final var width = (fontSize - fm.getWidth(gid)) / 2.0;
					at2.translate(width, font.getVerticalOrigin(gid) * fontSize / FontSource.DEFAULT_UNITS_PER_EM);
					at2.concatenate(at);
					if (oblique != null) {
						shape = oblique.createTransformedShape(shape);
					}
					path.append(shape.getPathIterator(at2), false);
				}
			}
		} else {
			// Horizontal writing. For vertical writing, rotate the pen advance along local X to point along Y.
			int pgid = 0;
			for (int i = 0; i < glyphCount; ++i) {
				final int gid = glyphIds[i];
				if (i == 0 && xadvances != null && xadvances.get(0) != 0) {
					at.preConcatenate(AffineTransform.getTranslateInstance(xadvances.get(0), 0));
				} else if (i > 0) {
					double dx = fm.getAdvance(pgid) + letterSpacing;
					if (i > 0) {
						dx -= fm.getKerning(pgid, gid);
					}
					if (xadvances != null) {
						dx += xadvances.get(i);
					}
					at.preConcatenate(AffineTransform.getTranslateInstance(dx, 0));
				}
				final var at2 = new AffineTransform(transform);
				if (sideways != null) {
					at2.concatenate(sideways);
				}
				var shape = ((ShapedFont) font).getShapeByGID(gid);
				if (shape != null) {
					// Visual shift of glyph bounds (ink) (palt xPlacement, increment ⑤): do not advance the pen (at);
					// apply only when drawing this glyph.
					final double placement = fm.getPlacementAdjustment(gid);
					if (placement != 0) {
						at2.translate(placement, 0);
					}
					at2.concatenate(at);
					if (oblique != null) {
						shape = oblique.createTransformedShape(shape);
					}
					path.append(shape.getPathIterator(at2), false);
				}
				pgid = gid;
			}
		}
	}

	/**
	 * The width of the stroke that makes a synthetic bold, which widens each glyph's outline by half of it on each side;
	 * 0 when no bold is synthesized. The one rule for the PDF's text, outlines, AWT's glyphs, the paged SVG and the
	 * spacing that measures ink (2026-11-30, it was written out in each).
	 *
	 * <p>
	 * A bold is synthesized for a weight of 600 and more from a face lighter than 600, when synthesis is on, as CSS
	 * Fonts 4 matches weights and Chrome draws: a weight of 500 without a face of its own takes the regular face as it
	 * is. It was synthesized from 500, a little thinner, which printed in bold the whole text of the pages that set 500
	 * for a medium face they do not have (a pension authority's pages: Chrome regular).
	 * </p>
	 *
	 * @param style  the requested style (its weight and whether synthesis is on)
	 * @param source the face drawn
	 * @param size   the font size
	 * @return the stroke width, 0 for none
	 */
	public static double syntheticBoldWidth(final net.zamasoft.pdfg2d.gc.font.FontStyle style, final FontSource source,
			final double size) {
		if (style.getWeight().w < 600 || source.getWeight().w >= 600 || !style.getSynthesisWeight()) {
			return 0;
		}
		return switch (style.getWeight()) {
		case W_600 -> size / 24.0;
		case W_700 -> size / 20.0;
		case W_800 -> size / 16.0;
		case W_900 -> size / 12.0;
		default -> 0;
		};
	}

	/**
	 * Draws text outline directly.
	 * 
	 * @param gc   the graphics context
	 * @param font the font
	 * @param text the text
	 * @throws GraphicsException if a graphics error occurs
	 */
	public static void drawText(final GC gc, final DrawableFont font, final Text text) throws GraphicsException {
		try (final var gcState = gc.begin()) {
			final var fontStyle = text.getFontStyle();
			final var direction = fontStyle.getDirection();
			final var fontSize = fontStyle.getSize();
			final var glyphCount = text.getGlyphCount();
			final var glyphIds = text.getGlyphIds();
			final var letterSpacing = text.getLetterSpacing();
			final net.zamasoft.pdfg2d.gc.text.GlyphAdvances xadvances = text.xAdvances();
			final var fm = text.getFontMetrics();
			AffineTransform at;
			{
				final var s = fontSize / FontSource.DEFAULT_UNITS_PER_EM;
				at = AffineTransform.getScaleInstance(s, s);
			}

			var textMode = gc.getTextMode();
			double enlargement;
			double xlineWidth = 0;
			Paint xstrokePaint = null;
			GC.LineJoin xlineJoin = null;
			double[] xlinePattern = null;
			float xstrokeAlpha = 1;
			if (textMode == TextMode.FILL) {
				// Simulate BOLD manually
				enlargement = syntheticBoldWidth(fontStyle, font.getFontSource(), fontSize);
				if (enlargement > 0) {
					textMode = TextMode.FILL_STROKE;
					// Save the state BEFORE overwriting (the stroke paint used
					// to be captured after setStrokePaint and was lost).
					xlineWidth = gc.getLineWidth();
					xstrokePaint = gc.getStrokePaint();
					xlineJoin = gc.getLineJoin();
					xlinePattern = gc.getLinePattern();
					xstrokeAlpha = gc.getStrokeAlpha();
					gc.setLineWidth(enlargement);
					// A round join makes fill+stroke equal a uniform dilation
					// (Minkowski sum); the default miter join can spike at
					// sharp corners. A solid pattern guards against an
					// inherited dash pattern.
					gc.setLineJoin(GC.LineJoin.ROUND);
					gc.setLinePattern(GC.STROKE_SOLID);
					gc.setStrokePaint(gc.getFillPaint());
					gc.setStrokeAlpha(gc.getFillAlpha());
				}
			} else {
				enlargement = 0;
			}

			final var verticalFont = direction == Direction.TB && font.getFontSource().getDirection() == direction;
			AffineTransform oblique = null;
			final var style = fontStyle.getStyle();
			if (style != Style.NORMAL && !font.getFontSource().isItalic() && fontStyle.getSynthesisStyle()) {
				// Simulate italic manually
				if (verticalFont) {
					oblique = AffineTransform.getShearInstance(0, 0.25);
				} else {
					oblique = AffineTransform.getShearInstance(-0.25, 0);
				}
			}

			GeneralPath path = null;
			if (verticalFont) {
				// Vertical writing mode
				// Vertical font
				gc.transform(AffineTransform.getTranslateInstance(-fontSize / 2.0, 0));
				int pgid = 0;
				for (int i = 0; i < glyphCount; ++i) {
					final var gid = glyphIds[i];
					if (i == 0 && xadvances != null && xadvances.get(0) != 0) {
						at.preConcatenate(AffineTransform.getTranslateInstance(0, xadvances.get(0)));
					} else if (i > 0) {
						double dy = fm.getAdvance(pgid) + letterSpacing;
						dy -= fm.getKerning(pgid, gid);
						if (xadvances != null) {
							dy += xadvances.get(i);
						}
						at.preConcatenate(AffineTransform.getTranslateInstance(0, dy));
					}
					pgid = gid;
					if (font instanceof ShapedFont shapedFont) {
						var shape = shapedFont.getShapeByGID(gid);
						if (shape != null) {
							final var width = (fontSize - fm.getWidth(gid)) / 2.0;
							final var at2 = AffineTransform.getTranslateInstance(width,
									font.getVerticalOrigin(gid) * fontSize / FontSource.DEFAULT_UNITS_PER_EM);
							at2.concatenate(at);
							if (oblique != null) {
								shape = oblique.createTransformedShape(shape);
							}
							if (path == null) {
								path = new GeneralPath();
							}
							path.append(shape.getPathIterator(at2), false);
						}
					} else {
						final var at2 = AffineTransform.getTranslateInstance(0,
								FontSource.DEFAULT_VERTICAL_ORIGIN * fontSize / FontSource.DEFAULT_UNITS_PER_EM);
						at2.concatenate(at);
						((ImageFont) font).drawGlyphForGid(gc, gid, at2);
					}
				}
			} else {
				if (direction == Direction.TB) {
					// Turn a horizontal writing font sideways for a vertical writing line.
					gc.transform(createSidewaysTransform(font.getFontSource(), fontSize));
				}
				// Horizontal writing
				int pgid = 0;
				for (int i = 0; i < glyphCount; ++i) {
					final int gid = glyphIds[i];
					if (i == 0 && xadvances != null && xadvances.get(0) != 0) {
						gc.transform(AffineTransform.getTranslateInstance(xadvances.get(0), 0));
					} else if (i > 0) {
						double dx = fm.getAdvance(pgid) + letterSpacing;
						if (i > 0) {
							dx -= fm.getKerning(pgid, gid);
						}
						if (xadvances != null) {
							dx += xadvances.get(i);
						}
						at.preConcatenate(AffineTransform.getTranslateInstance(dx, 0));
					}
					// Visual shift of glyph bounds (ink) (palt xPlacement, increment ⑤): do not advance the pen (at);
					// apply only when drawing this glyph.
					var gat = at;
					final double placement = fm.getPlacementAdjustment(gid);
					if (placement != 0) {
						gat = new AffineTransform(at);
						gat.preConcatenate(AffineTransform.getTranslateInstance(placement, 0));
					}
					if (font instanceof net.zamasoft.pdfg2d.font.ColorGlyphFont cgf && cgf.isColorGlyph(gid)) {
						// Flush the pending monochrome outline before the color
						// glyph so drawing order (and thus overlap) is preserved.
						if (path != null) {
							drawPath(gc, path, textMode);
							path = null;
						}
						cgf.drawColorGlyph(gc, gid, gat);
					} else if (font instanceof ShapedFont) {
						var shape = ((ShapedFont) font).getShapeByGID(gid);
						if (shape != null) {
							if (oblique != null) {
								shape = oblique.createTransformedShape(shape);
							}
							if (path == null) {
								path = new GeneralPath();
							}
							path.append(shape.getPathIterator(gat), false);
						}
					} else {
						((ImageFont) font).drawGlyphForGid(gc, gid, gat);
					}
					pgid = gid;
				}
			}
			if (path != null) {
				drawPath(gc, path, textMode);
			}

			if (enlargement > 0) {
				gc.setLineWidth(xlineWidth);
				gc.setLineJoin(xlineJoin);
				gc.setLinePattern(xlinePattern);
				gc.setStrokePaint(xstrokePaint);
				gc.setStrokeAlpha(xstrokeAlpha);
			}
		}
	}

	private static void drawPath(final GC gc, final GeneralPath path, final TextMode textMode) {
		switch (textMode) {
			case FILL -> gc.fill(path);
			case STROKE -> gc.draw(path);
			case FILL_STROKE -> gc.fillDraw(path);
			default -> throw new IllegalStateException();
		}
	}
}
