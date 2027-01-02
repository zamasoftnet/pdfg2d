package net.zamasoft.pdfg2d.pdf.font;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.zamasoft.pdfg2d.font.DefaultFontStore;
import net.zamasoft.pdfg2d.font.Font;
import net.zamasoft.pdfg2d.font.FontMetricsImpl;
import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.FontSourceManager;
import net.zamasoft.pdfg2d.font.FontStore;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontListMetrics;
import net.zamasoft.pdfg2d.gc.font.FontManager;
import net.zamasoft.pdfg2d.gc.font.FontMetrics;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.text.ArabicJoining;
import net.zamasoft.pdfg2d.gc.text.GlyphHandler;
import net.zamasoft.pdfg2d.gc.text.Graphemes;
import net.zamasoft.pdfg2d.gc.text.TextControl;
import net.zamasoft.pdfg2d.gc.text.TextShaper;
import net.zamasoft.pdfg2d.pdf.font.cid.missing.MissingCIDFontSource;
import net.zamasoft.pdfg2d.pdf.font.cid.missing.SpaceCIDFontSource;

/**
 * Implementation of FontManager for PDF.
 * 
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class FontManagerImpl implements FontManager, Closeable {
	private static final long serialVersionUID = 1L;

	protected final FontSourceManager globaldb;

	protected PDFFontSourceManager localdb = null;

	protected final FontStore fontStore;

	protected final Map<FontStyle, FontListMetrics> fontListMetricsCache = new HashMap<FontStyle, FontListMetrics>();

	/**
	 * Constructs a FontManagerImpl with the given font source manager and font store.
	 *
	 * @param fontdb    the global font source manager used for font lookup
	 * @param fontStore the font store used to cache loaded fonts
	 */
	public FontManagerImpl(FontSourceManager fontdb, FontStore fontStore) {
		assert fontdb != null;
		this.globaldb = fontdb;
		this.fontStore = fontStore;
	}

	/**
	 * Returns the font store that names and caches the fonts this manager hands out.
	 * Another output (e.g. a PDF written alongside an SVG) can build metrics for the
	 * same font source against this store, so the text drawn into that output uses
	 * fonts registered there.
	 *
	 * @return the font store
	 */
	public FontStore getFontStore() {
		return this.fontStore;
	}

	/**
	 * Constructs a FontManagerImpl with the given font source manager and a default font store.
	 *
	 * @param fontdb the global font source manager used for font lookup
	 */
	public FontManagerImpl(FontSourceManager fontdb) {
		this(fontdb, new DefaultFontStore());
	}

	/**
	 * Whether to move core fonts without glyph outlines (Type 1 fonts with AFM only) to the end of the candidates (2026-10-04).
	 */
	private boolean coreFontsLast;

	/**
	 * Moves core fonts without glyph outlines (Type 1 fonts with AFM only) to the end of the selected font candidates.
	 * <p>
	 * Raster output (PNG/JPEG) draws core fonts using Java2D fonts, but Java2D does not recognize names such as
	 * Times-Roman and uses the default sans font (Dialog). Placing those glyphs with AFM advances distorted both
	 * shapes and spacing (Times was the default for Latin text). Uses a candidate with outlines if available;
	 * otherwise, uses core fonts as before (characters do not disappear).
	 * PDF remains unchanged because the viewer renders its core fonts.
	 * </p>
	 *
	 * @param coreFontsLast true to move them to the end
	 */
	public void setCoreFontsLast(final boolean coreFontsLast) {
		if (this.coreFontsLast != coreFontsLast) {
			this.coreFontsLast = coreFontsLast;
			this.fontListMetricsCache.clear();
		}
	}

	private static boolean isCoreFont(final FontSource source) {
		return source instanceof final PDFFontSource pdf && pdf.getType() == PDFFontSource.Type.CORE;
	}

	/**
	 * Closes this font manager and releases any resources held by the local font source manager.
	 */
	public void close() {
		if (this.localdb != null) {
			this.localdb.close();
		}
		for (final PDFFontSourceManager cleared : this.clearedLocaldbs) {
			cleared.close();
		}
		this.clearedLocaldbs.clear();
	}

	/**
	 * Local font source managers of documents that have ended ({@link #clearFontFaces}). Their temporary font files
	 * stay until {@link #close()}: the fonts are embedded when the output is finished.
	 */
	private final List<PDFFontSourceManager> clearedLocaldbs = new ArrayList<>();

	/**
	 * Registers a font face into the local font source manager.
	 * The local font source manager is created on first use and takes priority
	 * over the global one within each family of a style's list (see {@link #getFontListMetrics}).
	 *
	 * @param face the font face to register
	 * @throws IOException if an error occurs while loading the font face
	 */
	public void addFontFace(FontFace face) throws IOException {
		if (this.localdb == null) {
			this.localdb = new PDFFontSourceManager(true, true);
		}
		this.localdb.addFontFace(face);
		// A selection made before this face may have to take it (2026-10-08)
		this.fontListMetricsCache.clear();
	}

	/**
	 * Forgets the font faces registered so far (2026-10-08): the next document of the output declares its own.
	 * Fonts already used stay in the font store and in the output.
	 */
	@Override
	public void clearFontFaces() {
		if (this.localdb != null) {
			this.clearedLocaldbs.add(this.localdb);
			this.localdb = null;
			this.fontListMetricsCache.clear();
		}
	}

	/**
	 * The candidate fonts of a style in order (2026-10-08). The families of the style's list are taken in their
	 * order, and within a family the document's own faces ({@code @font-face}) come before the installed fonts
	 * (css-fonts-4 §5.2). Until then every document face came before every installed family, so
	 * {@code font-family: Installed, Own} set Latin text in Own although Installed has the characters.
	 */
	private List<FontSource> candidates(final FontStyle fontStyle) {
		final List<FontSource> list = new ArrayList<>();
		if (this.localdb == null) {
			// (upright vertical text gets the horizontal sources after the vertical ones there, as below)
			Collections.addAll(list, this.globaldb.lookup(fontStyle));
			return list;
		}
		if (!(this.globaldb instanceof final PDFFontSourceManager global)) {
			Collections.addAll(list, this.localdb.lookup(fontStyle));
			Collections.addAll(list, this.globaldb.lookup(fontStyle));
			return list;
		}
		final FontFamilyList families = fontStyle.getFamily();
		StandIns standIns = new StandIns();
		for (int i = 0; i < families.getLength(); ++i) {
			final int start = list.size();
			this.localdb.lookupFamily(fontStyle, families.get(i), list);
			global.lookupFamily(fontStyle, families.get(i), list);
			standIns.family(families.get(i), list, start);
		}
		if (PDFFontSourceManager.uprightVertical(fontStyle)) {
			// Upright vertical text: every family's vertical sources first, then the horizontal ones, for the
			// characters none of those has (2026-11-26, PDFFontSourceManager.lookupHorizontalForUpright)
			standIns = new StandIns();
			for (int i = 0; i < families.getLength(); ++i) {
				final int start = list.size();
				this.localdb.lookupHorizontalForUpright(fontStyle, families.get(i), list);
				global.lookupHorizontalForUpright(fontStyle, families.get(i), list);
				standIns.family(families.get(i), list, start);
			}
		}
		return list;
	}

	/**
	 * Returns the {@link FontListMetrics} for the given font style, building and caching it if necessary.
	 * The list is assembled from the candidates of the style's families ({@link #candidates}), a space font,
	 * and a missing-glyph fallback font, in that priority order.
	 *
	 * @param fontStyle the font style to look up
	 * @return the font list metrics for the given style
	 */
	public FontListMetrics getFontListMetrics(FontStyle fontStyle) {
		FontListMetrics flm = (FontListMetrics) this.fontListMetricsCache.get(fontStyle);
		if (flm != null) {
			return flm;
		}
		final List<FontSource> fonts = this.candidates(fontStyle);
		FontMetrics[] fms = new FontMetrics[fonts.size() + 2];
		int j = 0;

		final List<FontSource> core = this.coreFontsLast ? new ArrayList<>() : null;
		for (final FontSource font : fonts) {
			if (core != null && isCoreFont(font)) {
				core.add(font);
				continue;
			}
			fms[j++] = new FontMetricsImpl(this.fontStore, font, fontStyle);
		}
		if (core != null) {
			for (final FontSource source : core) {
				fms[j++] = new FontMetricsImpl(this.fontStore, source, fontStyle);
			}
		}

		if (fontStyle.getDirection() == Direction.TB
				&& fontStyle.getTextOrientation() != FontStyle.TextOrientation.SIDEWAYS) {
			fms[fms.length - 2] = new FontMetricsImpl(this.fontStore, SpaceCIDFontSource.INSTANCES_TB, fontStyle);
			fms[fms.length - 1] = new FontMetricsImpl(this.fontStore, MissingCIDFontSource.INSTANCES_TB, fontStyle);
		} else {
			fms[fms.length - 2] = new FontMetricsImpl(this.fontStore, SpaceCIDFontSource.INSTANCES_LTR, fontStyle);
			fms[fms.length - 1] = new FontMetricsImpl(this.fontStore, MissingCIDFontSource.INSTANCES_LTR, fontStyle);
		}
		flm = new FontListMetrics(fms);
		this.fontListMetricsCache.put(fontStyle, flm);
		return flm;
	}

	/**
	 * Creates and returns a new {@link TextShaper} that handles Unicode character-to-glyph
	 * mapping, ligature formation, surrogate pair processing, and font fallback.
	 *
	 * @return a new text shaper instance
	 */
	public TextShaper getTextShaper() {
		return new CharacterHandler();
	}

	/**
	 * A {@link TextShaper} implementation that converts a stream of Unicode characters into
	 * a sequence of glyphs. It handles font selection, font fallback, ligature formation,
	 * surrogate pairs, zero-width characters (ZWS/ZWJ), and NBSP normalization.
	 */
	protected class CharacterHandler implements TextShaper {
		private GlyphHandler glyphHandler;

		/** The characters of the pending glyph; a long ligature (getLongLigature) replaces it with a larger one. */
		private char[] ch = new char[12];

		private int charOffset;

		/**
		 * The source offset of the first character of the pending glyph. The
		 * pending glyph is emitted lazily (when the next character cannot
		 * extend it), at which point {@link #charOffset} has already advanced
		 * to the following character — emitting with {@code charOffset} would
		 * shift every glyph's source mapping by one character.
		 */
		private int glyphOffset;

		private byte len;

		private int gid;

		private FontListMetrics fontListMetrics = null;

		private int fontBound = 0;

		private boolean zw = false; // ZWS(u200B), ZWJ(u200D) and subsequent chars keep the same font

		private FontStyle fontStyle;

		private FontMetricsImpl fontMetrics = null;

		/** A font that draws a joiner this wide, in ems, only lists it. */
		private static final double JOINER = .1;

		/** Whether the pending glyph takes no ligature with what follows: a character that shows nothing came between. */
		private boolean sealed = false;

		private int pgid = -1;

		private boolean outOfRun = true;

		/** The contextual forms of the Arabic letters of the characters of a call (ArabicJoining, 2026-11-30). */
		private byte[] forms = new byte[16];

		private final ArabicJoining.FeatureCache formFeatures = new ArabicJoining.FeatureCache();

		/** The form of the pending glyph's letter (a lam that may take the alef after it). */
		private byte pendingForm = ArabicJoining.NONE;

		/**
		 * Constructs a new CharacterHandler.
		 */
		public CharacterHandler() {
			// ignore
		}

		/**
		 * Sets the glyph handler that receives the shaped glyph output.
		 *
		 * @param glyphHandler the glyph handler to receive output
		 */
		public void setGlyphHandler(GlyphHandler glyphHandler) {
			this.glyphHandler = glyphHandler;
		}

		/**
		 * Signals a font style change. Any pending glyph run is flushed before
		 * switching to the new font style.
		 *
		 * @param fontStyle the new font style to apply
		 */
		public void fontStyle(FontStyle fontStyle) {
			this.glyphBreak();
			this.fontListMetrics = null;
			this.fontStyle = fontStyle;
		}

		private void glyphBreak() {
			if (!this.outOfRun) {
				this.glyph();
				this.endRun();
				this.zw = false;
			}
		}

		/**
		 * Processes a sequence of characters, performing font selection, ligature formation,
		 * surrogate pair handling, and NBSP normalization before forwarding glyphs to the
		 * glyph handler.
		 *
		 * @param charOffset the character offset of the first character in the source text
		 * @param ch         the character array containing the text to process
		 * @param off        the offset within {@code ch} at which to start reading
		 * @param len        the number of characters to process
		 */
		public void characters(int charOffset, char[] ch, int off, int len) {
			if (this.fontListMetrics == null) {
				this.fontListMetrics = FontManagerImpl.this.getFontListMetrics(this.fontStyle);
				this.initFont();
			}

			// A character event may end between a base and its accent. Only the pending glyph can still change (2026-12-27).
			if (!this.outOfRun && len > 0 && this.len > 0
					&& Graphemes.joins(Character.codePointBefore(this.ch, this.len), Character.codePointAt(ch, off, off + len))) {
				final int extra = Graphemes.end(ch, off, off + len) - off;
				if (this.len + extra <= 8) {
					final char[] joined = Arrays.copyOf(this.ch, this.len + extra);
					System.arraycopy(ch, off, joined, this.len, extra);
					if (Graphemes.composedCharacter(joined, 0, joined.length) >= 0) {
						this.endRun();
						this.characters(this.glyphOffset, joined, 0, joined.length);
						off += extra;
						len -= extra;
						charOffset += extra;
					}
				}
			}

			// The contextual forms of Arabic letters, within the characters of this call (a word): the form's feature
			// substitutes the glyph, and the required ligatures (lam-alef) are found between the joined forms
			final boolean joining = ArabicJoining.hasJoining(ch, off, len);
			if (joining) {
				if (this.forms.length < len) {
					this.forms = new byte[len];
				}
				ArabicJoining.forms(ch, off, len, this.forms);
			}

			// The word whose font is chosen for the whole of it, as indexes of this call
			int wordEnd = 0;
			int wordFont = -1;
			int clusterEnd = 0, clusterFont = -1;
			for (int k = 0; k < len; ++k) {
				final int start = k;
				this.charOffset = charOffset + k;
				char c = ch[k + off];

				// Convert NBSP (\u00A0) to space
				int cc = c == '\u00A0' ? '\u0020' : c;

				// Handle surrogate pairs
				char ls = 0;
				if (Character.isHighSurrogate((char) cc)) {
					if (k + 1 < len && Character.isLowSurrogate(ch[k + off + 1])) {
						++k;
						cc = Character.toCodePoint((char) cc, ls = ch[k + off]);
					}
				}

				// One font for a word (2026-11-29): a Latin, Greek or Cyrillic word is set in the first font that has
				// all of its letters. Each character took the first font that has it, so with Arial as the base-14
				// Helvetica (WinAnsi only) the Vietnamese letters of a word (ễ, ượ) came from the next font, Myriad
				// Pro, in the middle of the word. When no font has the whole word, its letters still go one by one.
				if (k >= wordEnd && ls == 0 && isWordLetter(c)) {
					wordEnd = k + 1;
					while (wordEnd < len && isWordLetter(ch[off + wordEnd])) {
						++wordEnd;
					}
					// A letter and its marks are drawn as one glyph where a font has it: é in two characters does not put the
					// word in the first font with a separate accent (2026-12-27)
					final char[] composed = Graphemes.composed(ch, off + k, off + wordEnd);
					wordFont = this.fontForWord(composed, 0, composed.length);
					if (wordFont == -1 && composed.length < wordEnd - k) {
						wordFont = this.fontForWord(ch, off + k, wordEnd - k);
					}
				}
				// Choose before falling back on a mark in isolation. Keep the source span for copy and search (2026-12-27).
				if (start >= clusterEnd) {
					clusterEnd = Graphemes.end(ch, off + start, off + len) - off;
					clusterFont = -1;
					if (clusterEnd > k + 1) {
						final int word = k < wordEnd ? wordFont : -1;
						final int composed = Graphemes.composedCharacter(ch, off + start, clusterEnd - start);
						if (composed >= 0) {
							clusterFont = this.fontForCluster(Character.toChars(composed), 0, Character.charCount(composed), word);
						}
						if (clusterFont >= 0) {
							cc = composed;
							k = clusterEnd - 1;
						} else {
							clusterFont = this.fontForCluster(ch, off + start, clusterEnd - start, word);
						}
					} else {
						// The Greek question mark for a semicolon was a box: no font of the page had it (2027-01-02)
						final int standard = Graphemes.standard(cc);
						if (standard != cc && this.fontForCluster(Character.toChars(cc), 0, Character.charCount(cc), -1) < 0) {
							clusterFont = this.fontForCluster(Character.toChars(standard), 0, Character.charCount(standard), -1);
							if (clusterFont >= 0) {
								cc = standard;
							}
						}
					}
				}
				// A variation selector, a joiner or a mark of direction changes the glyph before it or shows nothing
				// (2027-01-01): a font that lists it drew an empty em for it after a letter it has no variant of, another font a
				// box or a sign of its own, and the letter before it came from that font too
				final boolean silent = Graphemes.silent(cc), pending = !this.outOfRun && this.gid != -1;
				final boolean spelling = pending && Graphemes.spells(this.ch[this.len - 1], cc);
				if (silent && pending && !spelling && this.len + k - start + 1 <= this.ch.length
						&& !(this.fontMetrics.canDisplay(cc) && this.fontMetrics.getLigature(this.gid, cc) != -1)) {
					System.arraycopy(ch, off + start, this.ch, this.len, k - start + 1);
					this.len += k - start + 1;
					this.sealed |= !Graphemes.selector(cc);
					continue;
				}
				// Invisible characters come from the space font before any font of the list (2026-12-05): Noto Serif and
				// Noto Sans at the end of the generic chains draw the word joiner as a glyph 0.6em wide, which widened
				// a book's tate-chu-yoko page numbers ("\2060" before the number) and shrank the number in it
				final boolean invisible = SpaceCIDFontSource.isInvisible(cc)
						|| silent && !pending || spelling && !(this.fontMetrics.canDisplay(cc)
								&& this.fontMetrics.getAdvance(this.fontMetrics.getFont().toGID(cc)) < this.fontStyle.getSize() * JOINER)
						|| cc == 0x200B && (this.outOfRun || !this.fontMetrics.canDisplay(cc));
				if (invisible) {
					final FontMetricsImpl space = (FontMetricsImpl) this.fontListMetrics
							.getFontMetrics(this.fontListMetrics.getLength() - 2);
					if (space != this.fontMetrics) {
						this.glyphBreak();
						this.fontMetrics = space;
					}
					this.fontBound = this.fontListMetrics.getLength() - 2;
					this.zw = false;
				}
				final int selected = invisible ? -1 : clusterFont >= 0 ? clusterFont : k < wordEnd ? wordFont : -1;
				if (selected >= 0) {
					final FontMetricsImpl metrics = (FontMetricsImpl) this.fontListMetrics.getFontMetrics(selected);
					if (metrics != this.fontMetrics) {
						this.glyphBreak();
						this.fontMetrics = metrics;
					}
					this.fontBound = selected;
					this.zw = false;
				}

				// Create text run range
				if (this.fontMetrics.canDisplay(cc)) {
					if (cc >= 0x200B && cc <= 0x200D) {
						this.zw = true;
					}
				} else {
					this.glyphBreak();
					this.initFont();
				}
				if (!this.zw && selected < 0 && !invisible) {
					// Switch to a higher-priority font if available
					for (int j = 0; j < this.fontBound; ++j) {
						FontMetricsImpl metrics = (FontMetricsImpl) this.fontListMetrics.getFontMetrics(j);
						if (metrics.canDisplay(cc)) {
							this.glyphBreak();
							this.fontMetrics = (FontMetricsImpl) this.fontListMetrics.getFontMetrics(j);
							this.fontBound = j;
							break;
						}
					}
				}

				// Process as normal character
				Font font = this.fontMetrics.getFont();
				final byte form = joining ? this.forms[start] : ArabicJoining.NONE;
				final var features = this.formFeatures.get(this.fontStyle.getFeatures(), form);
				int gid = ArabicJoining.glyph(font, cc, form, this.fontStyle.getFeatures(), this.formFeatures);

				if (this.outOfRun) {
					this.outOfRun = false;
					this.gid = -1;
					this.pgid = -1;
					this.sealed = false;
					this.len = 0;
					this.glyphHandler.startTextRun(this.charOffset, this.fontStyle, this.fontMetrics);
				}

				// A ligature of three or more characters starting here (2026-11-29): an icon font's name such as
				// navigate_before is one glyph with no shorter ligature on the way, so the pairs below never reach it
				if (k == start && !this.zw && k + 1 < len) {
					final long longLig = this.fontMetrics.getLongLigature(gid, ch, k + off + 1, len - k - 1);
					if (longLig != -1) {
						final int count = (int) longLig;
						if (this.gid != -1) {
							this.glyph();
						}
						this.glyphOffset = this.charOffset;
						if (this.ch.length < count) {
							this.ch = new char[count];
						}
						System.arraycopy(ch, k + off, this.ch, 0, count);
						this.len = (byte) count;
						this.sealed = false;
						this.pgid = this.gid;
						this.gid = (int) (longLig >>> 32);
						k += count - 1;
						continue;
					}
				}

				// Check for ligature
				int lgid = this.sealed || this.len + k - start + 1 > Math.min(Byte.MAX_VALUE, this.ch.length) ? -1
						: form == ArabicJoining.NONE ? this.fontMetrics.getLigature(this.gid, cc)
								: font.getLigature(this.gid, cc, features);
				if (lgid == -1 && form != ArabicJoining.NONE && !this.sealed && this.len == 1 && this.gid != -1) {
					// a lam-alef the font gives as a presentation form only
					lgid = ArabicJoining.lamAlef(font, this.ch[0], this.pendingForm, cc, form, this.fontStyle.getFeatures());
				}
				if (lgid != -1) {
					// Can form ligature
					this.gid = this.pgid;
					gid = lgid;
					this.pendingForm = ArabicJoining.NONE;
				} else {
					if (this.gid != -1) {
						this.glyph();
					}
					this.glyphOffset = this.charOffset;
					this.pendingForm = form;
					this.sealed = false;
					this.len = 0;
					this.zw = (cc >= 0x200B && cc <= 0x200D);
				}
				System.arraycopy(ch, off + start, this.ch, this.len, k - start + 1);
				this.len += k - start + 1;

				this.pgid = this.gid;
				this.gid = gid;
			}
		}

		/**
		 * Processes a text control event. Any pending glyph run is flushed before
		 * forwarding the control to the glyph handler.
		 *
		 * @param control the text control event to forward
		 */
		public void control(TextControl control) {
			this.glyphBreak();
			this.glyphHandler.control(control);
		}

		private void glyph() {
			this.glyphHandler.glyph(this.glyphOffset, this.ch, 0, this.len, this.gid);
		}

		/** The first font with every character of a grapheme, the word's font before the others; -1 if none has them. */
		private int fontForCluster(final char[] chars, final int off, final int len, final int word) {
			if (word >= 0 && this.canDisplay(word, chars, off, len)) {
				return word;
			}
			for (int j = 0; j < this.fontListMetrics.getLength() - 2; ++j) {
				if (this.canDisplay(j, chars, off, len)) {
					return j;
				}
			}
			return -1;
		}

		private boolean canDisplay(final int font, final char[] chars, final int off, final int len) {
			final var metrics = (FontMetricsImpl) this.fontListMetrics.getFontMetrics(font);
			for (int i = off; i < off + len;) {
				final int cp = Character.codePointAt(chars, i, off + len);
				// What shows nothing needs no font, but for the sequences of an emoji font and the variants of a letter
				if (!metrics.canDisplay(cp) && (i == off || !Graphemes.silent(cp) || Graphemes.selector(cp)
						|| Character.isExtendedPictographic(Character.codePointAt(chars, off, off + len)))) {
					return false;
				}
				i += Character.charCount(cp);
			}
			return true;
		}

		/**
		 * The first font of the list that has every character of a word, or -1. The space and missing-glyph fonts at the
		 * end of the list (getFontListMetrics) are not candidates: the missing-glyph font "has" every character.
		 *
		 * <p>
		 * A Chinese, Japanese or Korean font is passed over when a font before it, not one of those, has some letter of
		 * the word and a later one of that kind has all of it (2026-12-05). The Latin letters of those fonts belong to
		 * their own text: with the generic serif, the Azerbaijani "Azərbaycanın" (Minion Pro has no ə) came from the
		 * Adobe-Japan1 Mincho, in its half-width letters with a full-width ə, where Noto Serif further down has it all.
		 * A word whose letters the fonts before do not have at all (Greek in a Japanese text with the base-14 Times,
		 * or any word in a Japanese font the author chose first) still takes it.
		 * </p>
		 */
		private int fontForWord(final char[] ch, final int off, final int len) {
			// the first CJK font with the whole word, taken when no other font has it
			int cjk = -1;
			// whether a font before, not a CJK one, has some letter of the word
			boolean western = false;
			for (int j = 0; j < this.fontListMetrics.getLength() - 2; ++j) {
				final FontMetricsImpl metrics = (FontMetricsImpl) this.fontListMetrics.getFontMetrics(j);
				boolean all = true, some = false;
				for (int i = 0; i < len && (all || !some && !western); ++i) {
					if (metrics.canDisplay(ch[off + i]) || i > 0 && Graphemes.silent(ch[off + i])) {
						some = true;
					} else {
						all = false;
					}
				}
				if (all) {
					if (!western || !isCjk(metrics)) {
						return j;
					}
					if (cjk == -1) {
						cjk = j;
					}
				} else if (some && !western && !isCjk(metrics)) {
					western = true;
				}
			}
			return cjk;
		}

		/** A font of Chinese, Japanese or Korean text: it has a kana, an ideograph or a Hangul syllable. */
		private static boolean isCjk(final FontMetricsImpl metrics) {
			return metrics.canDisplay(0x3042) || metrics.canDisplay(0x4E00) || metrics.canDisplay(0xAC00);
		}

		private void endRun() {
			assert this.outOfRun == false;
			this.glyphHandler.endTextRun();
			this.outOfRun = true;
		}

		/** A letter or combining mark of a script written with spaces between words (Latin, Greek, Cyrillic). */
		private static boolean isWordLetter(final char c) {
			if (c < 0x80) {
				return (c | 0x20) >= 'a' && (c | 0x20) <= 'z';
			}
			switch (Character.getType(c)) {
				case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
						Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.NON_SPACING_MARK,
						Character.COMBINING_SPACING_MARK:
					break;
				default:
					return false;
			}
			return switch (Character.UnicodeScript.of(c)) {
				case LATIN, GREEK, CYRILLIC, INHERITED -> true;
				default -> false;
			};
		}

		private void initFont() {
			this.fontBound = this.fontListMetrics.getLength();
			this.fontMetrics = (FontMetricsImpl) this.fontListMetrics.getFontMetrics(this.fontBound - 1);
			this.zw = false;
		}

		/**
		 * Flushes any pending glyph run and forwards the flush signal to the glyph handler.
		 */
		public void flush() {
			this.glyphBreak();
			this.glyphHandler.flush();
		}

		/**
		 * Flushes any pending glyph run and closes the glyph handler, releasing all resources.
		 */
		public void close() {
			this.glyphBreak();
			this.glyphHandler.close();
		}
	}
}
