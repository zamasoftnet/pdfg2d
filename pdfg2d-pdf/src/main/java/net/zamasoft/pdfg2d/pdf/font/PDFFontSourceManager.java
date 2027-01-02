package net.zamasoft.pdfg2d.pdf.font;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.zamasoft.pdfg2d.font.FontFile;
import net.zamasoft.pdfg2d.font.FontSource;
import net.zamasoft.pdfg2d.font.FontSourceManager;
import net.zamasoft.pdfg2d.font.FontSourceWrapper;
import net.zamasoft.pdfg2d.font.VariableFontInstancer;
import net.zamasoft.pdfg2d.font.otf.OpenTypeFontSource;
import net.zamasoft.pdfg2d.font.table.Table;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamily;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList;
import net.zamasoft.pdfg2d.gc.font.FontPolicyList.FontPolicy;
import net.zamasoft.pdfg2d.gc.font.FontStyle;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Direction;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Style;
import net.zamasoft.pdfg2d.gc.font.FontStyle.Weight;
import net.zamasoft.pdfg2d.gc.font.UnicodeRangeList;
import net.zamasoft.pdfg2d.gc.font.util.FontUtils;
import net.zamasoft.pdfg2d.pdf.ObjectRef;
import net.zamasoft.pdfg2d.pdf.font.PDFFontSource.Type;
import net.zamasoft.pdfg2d.pdf.font.util.MultimapUtils;
import net.zamasoft.pdfg2d.util.NumberUtils;
import net.zamasoft.zstream.resolver.Source;

/**
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public class PDFFontSourceManager implements FontSourceManager, Closeable {

	private static final Logger LOG = Logger.getLogger(PDFFontSourceManager.class.getName());
	protected Map<String, Object> nameToFonts = new HashMap<String, Object>();

	protected Map<String, FontFamilyList> genericToFamily = new HashMap<String, FontFamilyList>();

	protected record GenericFamily(Locale lang, FontFamilyList family) {
	}

	protected Map<String, List<GenericFamily>> genericToLangFamily = new HashMap<String, List<GenericFamily>>();

	protected Map<URI, File> uriToFile = new HashMap<URI, File>();

	/**
	 * Variable font copies created for {@code @font-face} (2026-10-05).
	 * {@link #close()} deletes them along with resources fetched into {@link #uriToFile}.
	 */
	private final List<File> instanceFiles = new ArrayList<File>();

	protected Collection<FontSource> allFonts = new ArrayList<FontSource>();

	/**
	 * Font selection reads family/weight/style/direction/text-orientation/policy/width/lang
	 * (size and OpenType features concern shaping, not selection), so cache keys include only those components.
	 * Using all of FontStyle as the key needlessly fragments the cache among many styles
	 * that differ only in feature sets or sizes (2026-07-31,
	 * consult-codex-2026-07-31-font-features.txt §3.8).
	 */
	protected record SelectionKey(FontFamilyList family, FontStyle.Weight weight,
			FontStyle.Style style, FontStyle.Direction direction, FontStyle.TextOrientation textOrientation,
			FontPolicyList policy, int widthClass, Locale lang) {
		static SelectionKey of(final FontStyle fontStyle) {
			return new SelectionKey(fontStyle.getFamily(), fontStyle.getWeight(), fontStyle.getStyle(),
					fontStyle.getDirection(), fontStyle.getTextOrientation(), fontStyle.getPolicy(),
					fontStyle.getWidthClass(), fontStyle.getLang());
		}
	}

	transient protected Map<SelectionKey, FontSource[]> fontListCache = null;

	protected final boolean strictMatchName;

	/**
	 * Whether the embedded forms of fonts the font policy does not select stay candidates, ranked after those it does
	 * (2026-10-08). Set for the fonts a document loads itself ({@code @font-face}): the author asked for them by name,
	 * and under the default policy (core and CID-keyed fonts only) they were dropped without a word.
	 */
	protected final boolean outsidePolicy;

	public PDFFontSourceManager(boolean strictMatchName) {
		this(strictMatchName, false);
	}

	public PDFFontSourceManager(final boolean strictMatchName, final boolean outsidePolicy) {
		this.strictMatchName = strictMatchName;
		this.outsidePolicy = outsidePolicy;
	}

	public PDFFontSourceManager() {
		this(false);
	}

	/**
	 * Deletes font files created by this manager (fetched resources and variable font copies), closing opened fonts as well.
	 */
	public synchronized void close() {
		for (final FontFile font : this.retainedFonts) {
			font.close();
		}
		this.retainedFonts.clear();
		final List<File> files = new ArrayList<File>(this.uriToFile.values());
		files.addAll(this.instanceFiles);
		for (final File file : files) {
			OpenTypeFontSource.release(file);
			file.delete();
		}
		this.uriToFile.clear();
		this.instanceFiles.clear();
	}

	private File instantiate(final File sfnt, final Map<String, Double> axes) throws IOException {
		final File instance = VariableFontInstancer.instantiate(sfnt, axes);
		this.instanceFiles.add(instance);
		return instance;
	}

	/**
	 * Select from declarations, not the history of reads (2026-12-07): the MongoDB documentation page read
	 * 27 CJK faces, 72MB, and timed out. Only the current score's top group is needed, including all ties.
	 * An unread face has an upper bound; a failed face keeps that bound instead of triggering more downloads.
	 */
	private final Map<String, List<FaceEntry>> documentFaces = new HashMap<>();
	private final Map<FontFace, FaceEntry> faceEntries = new IdentityHashMap<>();
	private final List<FontFile> retainedFonts = new ArrayList<>();

	private enum FaceState { UNREAD, READ, FAILED }

	private static final class FaceEntry {
		final FontFace face;
		FaceState state = FaceState.UNREAD;
		final List<FontSource> sources = new ArrayList<>();
		final List<Instance> instances = new ArrayList<>();
		File file;
		File sfnt;
		boolean vertical;
		long bytes;

		FaceEntry(final FontFace face) {
			this.face = face;
		}
	}

	private static final class Instance {
		final Weight weight;
		final Map<String, Double> axes;
		List<FontSource> sources;

		Instance(final Weight weight, final Map<String, Double> axes) {
			this.weight = weight;
			this.axes = axes;
		}
	}

	/**
	 * Registers a declaration. Named document families are selected when looked up; declarations with only
	 * generic names (or no name) retain their immediate loading behavior.
	 *
	 * @param face the face
	 * @throws IOException if an immediately read source cannot be read
	 */
	public synchronized void addFontFace(final FontFace face) throws IOException {
		this.fontListCache = null;
		final List<String> names = new ArrayList<>();
		for (int i = 0; face.fontFamily != null && i < face.fontFamily.getLength(); ++i) {
			if (!face.fontFamily.get(i).isGenericFamily()) {
				names.add(FontUtils.normalizeName(face.fontFamily.get(i).getName()));
			}
		}
		if (names.isEmpty()) {
			final FaceEntry entry = new FaceEntry(face);
			this.load(entry, true);
			return;
		}
		final FaceEntry entry = this.faceEntries.computeIfAbsent(face, FaceEntry::new);
		for (final String name : names) {
			final List<FaceEntry> faces = this.documentFaces.computeIfAbsent(name, k -> new ArrayList<>());
			if (!faces.contains(entry)) {
				faces.add(entry);
			}
		}
	}

	private void selectFaces(final FontStyle style, final String name, final List<FaceEntry> faces,
			final List<FontSource> result, final boolean verticalOnly) {
		for (final FaceEntry entry : faces) {
			if (entry.state == FaceState.UNREAD && entry.face.local != null) {
				this.tryLoad(entry);
			}
		}
		// A face that could not be read keeps the faces ranked below it out (the next family draws, as in Chrome), but
		// not the faces of its own rank, which Chrome tries in its place. The rank is what the descriptors declare, as
		// CSS matches faces, and each face is kept out on its own, unread if it is still unread (2026-12-07): Genericons
		// declares three faces alike, EOT, WOFF and SVG, and the bound of the two unreadable ones, which might have
		// been variable fonts with a bold instance, kept the static WOFF face out of a bold style, and the search icon
		// of nba.com had no font. Counting a failed face by its bound also stopped the reads before a readable face of
		// another weight, and ranking the family as a whole let a face below the failed one in when another lookup had
		// read it: both made the choice depend on the order of the lookups
		int best;
		int failedRank;
		for (;;) {
			failedRank = -1;
			for (final FaceEntry entry : faces) {
				if (entry.state == FaceState.FAILED) {
					failedRank = Math.max(failedRank, this.declaredScore(entry.face, style, name, verticalOnly));
				}
			}
			best = -1;
			FaceEntry next = null;
			int upper = -1;
			for (final FaceEntry entry : faces) {
				if (entry.state == FaceState.FAILED
						|| this.declaredScore(entry.face, style, name, verticalOnly) < failedRank) {
					continue;
				}
				final int score = this.faceScore(entry, style, name, verticalOnly);
				if (entry.state == FaceState.UNREAD) {
					if (score > upper) {
						upper = score;
						next = entry;
					}
				} else {
					best = Math.max(best, score);
				}
			}
			if (next == null || upper < best) {
				break;
			}
			this.tryLoad(next);
		}
		if (best < 0) {
			return;
		}
		for (final FaceEntry entry : faces) {
			if (entry.state != FaceState.READ
					|| this.declaredScore(entry.face, style, name, verticalOnly) < failedRank) {
				continue;
			}
			for (final FontSource source : entry.sources) {
				if (this.score(style, source, name, verticalOnly) == best) {
					result.add(source);
				}
			}
			for (final Instance instance : entry.instances) {
				if (this.descriptorScore(entry.face, instance.weight, entry.vertical, false, style, name,
						verticalOnly) != best) {
					continue;
				}
				this.createInstance(entry, instance);
				for (final FontSource source : instance.sources) {
					if (this.score(style, source, name, verticalOnly) == best) {
						result.add(source);
					}
				}
			}
		}
	}

	private int faceScore(final FaceEntry entry, final FontStyle style, final String name,
			final boolean verticalOnly) {
		if (entry.state != FaceState.READ) {
			return this.boundScore(entry, style, name, verticalOnly);
		}
		int best = -1;
		for (final FontSource source : entry.sources) {
			best = Math.max(best, this.score(style, source, name, verticalOnly));
		}
		for (final Instance instance : entry.instances) {
			best = Math.max(best, this.descriptorScore(entry.face, instance.weight, entry.vertical, false,
					style, name, verticalOnly));
		}
		return best;
	}

	/** The score of a face by its declared descriptors alone: a weight range counts as each weight in it. */
	private int declaredScore(final FontFace face, final FontStyle style, final String name,
			final boolean verticalOnly) {
		int best = this.descriptorScore(face, face.fontWeight, true, false, style, name, verticalOnly);
		if (face.fontWeightMax != null) {
			for (int w = face.fontWeight.w + 100; w <= face.fontWeightMax.w; w += 100) {
				best = Math.max(best,
						this.descriptorScore(face, Weight.valueOf("W_" + w), true, false, style, name, verticalOnly));
			}
		}
		return best;
	}

	/** The highest score a face can have before it is read. */
	private int boundScore(final FaceEntry entry, final FontStyle style, final String name,
			final boolean verticalOnly) {
		// A static file, a variable file without wght, or an unsuccessful probe can keep the descriptor weight.
		int best = this.descriptorScore(entry.face, entry.face.fontWeight, true, true, style, name, verticalOnly);
		for (final Weight weight : instanceWeights(entry.face, true)) {
			best = Math.max(best, this.descriptorScore(entry.face, weight, true, true, style, name, verticalOnly));
		}
		if (entry.face.fontWeight == Weight.W_400 && entry.face.mayBeLocal) {
			// local() ignores variation settings and a range when inheriting its own default weight.
			for (final Weight weight : Weight.values()) {
				best = Math.max(best, this.descriptorScore(entry.face, weight, true, true, style, name, verticalOnly));
			}
		}
		return best;
	}

	private int descriptorScore(final FontFace face, final Weight weight, final boolean vertical,
			final boolean unknown, final FontStyle style, final String name, final boolean verticalOnly) {
		int best = -1;
		final String sourceName = face.fontFamily.get(0).getName();
		for (final Type type : this.outsidePolicy ? new Type[] { Type.EMBEDDED }
				: new Type[] { Type.EMBEDDED, Type.CID_IDENTITY }) {
			for (final Direction direction : vertical ? new Direction[] { Direction.LTR, Direction.TB }
					: new Direction[] { Direction.LTR }) {
				best = Math.max(best, this.score(style, type, direction, sourceName,
						face.fontStyle == Style.ITALIC, weight, face.widthClass, name, verticalOnly));
				// A loader that may resolve local() keeps the font's own italic under a normal descriptor. (So does a
				// Type 1 file at a URL, which no browser reads: it is taken by its descriptor.)
				if (unknown && face.mayBeLocal && face.fontStyle != Style.ITALIC) {
					best = Math.max(best, this.score(style, type, direction, sourceName, true, weight,
							face.widthClass, name, verticalOnly));
				}
			}
		}
		return best;
	}

	private void tryLoad(final FaceEntry entry) {
		try {
			this.load(entry, false);
		} catch (final IOException | RuntimeException e) {
			LOG.log(Level.WARNING, "Failed to read font face: " + entry.face.fontFamily, e);
		}
	}

	private void load(final FaceEntry entry, final boolean eager) throws IOException {
		final FontFace face = entry.face;
		final FontFace.Loader loader = face.loader;
		face.loader = null;
		entry.state = FaceState.FAILED;
		this.fontListCache = null;
		final long start = System.nanoTime();
		try {
			final FontFace.Reader reader = f -> {
				this.readFontFace(entry);
				if (eager) {
					this.createEagerInstances(entry);
				}
			};
			if (loader == null) {
				reader.read(face);
				entry.state = FaceState.READ;
			} else if (loader.load(face, reader)) {
				entry.state = FaceState.READ;
			}
		} finally {
			LOG.fine(() -> "font-face family=" + face.fontFamily + " weight=" + face.fontWeight
					+ ".." + face.fontWeightMax + " style=" + face.fontStyle + " source=" + sourceName(face)
					+ " bytes=" + entry.bytes + " ms=" + (System.nanoTime() - start) / 1_000_000
					+ " success=" + (entry.state == FaceState.READ));
		}
	}

	private static String sourceName(final FontFace face) {
		return face.local != null ? "local(" + face.local.getFontName() + ")"
				: face.src == null ? "unresolved" : String.valueOf(face.src.getURI());
	}

	private File resourceFile(final FaceEntry entry) throws IOException {
		final FontFace face = entry.face;
		if (face.src.isFile() && isResourceItself(face.src)) {
			final File file = face.src.getFile();
			entry.bytes += file.length();
			return file;
		}
		File file = this.uriToFile.get(face.src.getURI());
		if (file == null) {
			file = File.createTempFile("copper-font-face", ".font");
			try (InputStream in = face.src.getInputStream(); OutputStream out = new FileOutputStream(file)) {
				final byte[] buffer = new byte[8192];
				for (int count; (count = in.read(buffer)) != -1;) {
					entry.bytes += count;
					out.write(buffer, 0, count);
				}
			} catch (final IOException | RuntimeException e) {
				file.delete();
				throw e;
			}
			this.uriToFile.put(face.src.getURI(), file);
		}
		return file;
	}

	private void readFontFace(final FaceEntry entry) throws IOException {
		final FontFace face = entry.face;
		entry.instances.clear();
		entry.sources.clear();
		if (face.local != null) {
			final List<FontSource> sources = this.readSources(face, null);
			this.registerSources(face, sources);
			entry.sources.addAll(sources);
			return;
		}
		final File file = this.resourceFile(entry);
		entry.file = file;
		FontFile probe = null;
		try {
			probe = new FontFile(file);
			final File sfnt = probe.getSfntFile();
			if (VariableFontInstancer.isVariable(sfnt)) {
				final boolean wght = VariableFontInstancer.axisTags(sfnt).contains("wght");
				final Map<String, Double> base = face.variationSettings == null ? Map.of() : face.variationSettings;
				final List<Instance> instances = new ArrayList<>();
				if (wght || !base.isEmpty()) {
					for (final Weight weight : instanceWeights(face, wght)) {
						final Map<String, Double> axes = new LinkedHashMap<>(base);
						if (wght && !axes.containsKey("wght")) {
							axes.put("wght", (double) weight.w);
						}
						instances.add(new Instance(weight, axes));
					}
				}
				if (!instances.isEmpty()) {
					entry.vertical = probe.getFont(face.index).getTable(Table.GSUB) != null;
					entry.sfnt = sfnt;
					entry.instances.addAll(instances);
					this.retainedFonts.add(probe);
					probe = null;
					return;
				}
			}
		} catch (final Exception e) {
			LOG.log(Level.WARNING, "variable font probe failed; using default instance", e);
		} finally {
			if (probe != null) {
				probe.close();
			}
		}
		final List<FontSource> sources = this.readSources(face, file);
		this.registerSources(face, sources);
		entry.sources.addAll(sources);
	}

	private static List<Weight> instanceWeights(final FontFace face, final boolean wght) {
		final Double explicit = face.variationSettings == null ? null : face.variationSettings.get("wght");
		if (explicit != null) {
			return List.of(Weight.valueOf("W_" + Math.max(1, Math.min(9, Math.round(explicit / 100.0))) * 100));
		}
		if (!wght) {
			return List.of(face.fontWeight);
		}
		final int min;
		final int max;
		if (face.fontWeightMax != null && face.fontWeightMax.w > face.fontWeight.w) {
			min = face.fontWeight.w;
			max = face.fontWeightMax.w;
		} else if (face.fontWeight != Weight.W_400) {
			return List.of(face.fontWeight);
		} else {
			min = 100;
			max = 900;
		}
		final List<Weight> weights = new ArrayList<>();
		for (int w = min; w <= max; w += 100) {
			weights.add(Weight.valueOf("W_" + w));
		}
		return weights;
	}

	private void createInstance(final FaceEntry entry, final Instance instance) {
		if (instance.sources != null) {
			return;
		}
		instance.sources = List.of();
		final long start = System.nanoTime();
		try {
			final File file = this.instantiate(entry.sfnt, instance.axes);
			final FontFace weighted = weightedFace(entry.face, instance.weight);
			final List<FontSource> sources = this.readSources(weighted, file);
			this.registerSources(weighted, sources);
			instance.sources = sources;
		} catch (final IOException | RuntimeException e) {
			LOG.log(Level.WARNING, "Failed to create font instance: " + entry.face.fontFamily, e);
		} finally {
			LOG.fine(() -> "font-instance family=" + entry.face.fontFamily + " weight=" + instance.weight
					+ " style=" + entry.face.fontStyle + " source=" + sourceName(entry.face)
					+ " ms=" + (System.nanoTime() - start) / 1_000_000 + " success=" + !instance.sources.isEmpty());
		}
	}

	private static FontFace weightedFace(final FontFace face, final Weight weight) {
		final FontFace weighted = new FontFace();
		weighted.index = face.index;
		weighted.fontFamily = face.fontFamily;
		weighted.fontWeight = weight;
		weighted.fontStyle = face.fontStyle;
		weighted.widthClass = face.widthClass;
		weighted.unicodeRange = face.unicodeRange;
		weighted.panose = face.panose;
		weighted.cmap = face.cmap;
		weighted.vcmap = face.vcmap;
		return weighted;
	}

	private void createEagerInstances(final FaceEntry entry) throws IOException {
		if (entry.instances.isEmpty()) {
			return;
		}
		final List<File> files = new ArrayList<>();
		try {
			for (final Instance instance : entry.instances) {
				final long start = System.nanoTime();
				boolean success = false;
				try {
					files.add(this.instantiate(entry.sfnt, instance.axes));
					success = true;
				} finally {
					LOG.fine("font-instance family=" + entry.face.fontFamily + " weight=" + instance.weight
							+ " style=" + entry.face.fontStyle + " source=" + sourceName(entry.face)
							+ " ms=" + (System.nanoTime() - start) / 1_000_000 + " success=" + success);
				}
			}
		} catch (final Exception e) {
			LOG.log(Level.WARNING, "variable font instantiation failed; using default instance", e);
			final List<FontSource> sources = this.readSources(entry.face, entry.file);
			this.registerSources(entry.face, sources);
			return;
		}
		final List<FontSource> sources = new ArrayList<>();
		for (int i = 0; i < files.size(); ++i) {
			sources.addAll(this.readSources(weightedFace(entry.face, entry.instances.get(i).weight), files.get(i)));
		}
		this.registerSources(entry.face, sources);
	}

	private List<FontSource> readSources(final FontFace face, final File file) throws IOException {
		final List<FontSource> list = new ArrayList<>();
		try (final var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			final var embedded = executor.submit(() -> {
				final var sources = new ArrayList<FontSource>();
				if (face.local != null) {
					sources.add(FontLoader.readSystemFont(face, FontLoader.Type.EMBEDDED, face.local, null));
				} else {
					FontLoader.readTTF(sources, face, FontLoader.Type.EMBEDDED, file, face.index, null);
				}
				return sources;
			});
			final var cidIdentity = !this.outsidePolicy ? executor.submit(() -> {
				final var sources = new ArrayList<FontSource>();
				if (face.local != null) {
					sources.add(FontLoader.readSystemFont(face, FontLoader.Type.CID_IDENTITY, face.local, null));
				} else {
					FontLoader.readTTF(sources, face, FontLoader.Type.CID_IDENTITY, file, face.index, null);
				}
				return sources;
			}) : null;
			list.addAll(await(embedded));
			if (cidIdentity != null) {
				list.addAll(await(cidIdentity));
			}
		}
		return list;
	}

	private void registerSources(final FontFace face, final List<FontSource> list) {
		if (face.unicodeRange != null && !face.unicodeRange.isEmpty()) {
			for (int i = 0; i < list.size(); ++i) {
				PDFFontSource source = (PDFFontSource) list.get(i);
				list.set(i, new PdfFontSourceWrapper(source, face.unicodeRange));
			}
		}
		this.allFonts.addAll(list);

		final List<String> m = new ArrayList<String>();
		if (face.fontFamily != null) {
			for (int i = 0; i < face.fontFamily.getLength(); ++i) {
				final FontFamily family = face.fontFamily.get(i);
				String name = family.getName();
				if (family.isGenericFamily()) {
					// Override generic font name
					final FontFamilyList generics = this.genericToFamily.get(name);
					if (generics == null) {
						this.genericToFamily.put(name, new FontFamilyList(new FontFamily(name)));
					} else {
						boolean found = false;
						for (int j = 0; j < generics.getLength(); ++j) {
							if (generics.get(j).getName().equals(name)) {
								found = true;
								break;
							}
						}
						if (!found) {
							final FontFamily[] families = new FontFamily[generics.getLength() + 1];
							for (int j = 0; j < generics.getLength(); ++j) {
								families[j] = generics.get(j);
							}
							families[generics.getLength()] = new FontFamily(name);
							this.genericToFamily.put(name, new FontFamilyList(families));
						}
					}
				}
				name = FontUtils.normalizeName(name);
				if (m.contains(name)) {
					continue;
				}
				for (int j = 0; j < list.size(); ++j) {
					FontSource source = list.get(j);
					MultimapUtils.putDirect(this.nameToFonts, name, source);
				}
				m.add(name);
			}
		}
	}

	/**
	 * Whether the file behind a file-backed source is the resource itself: a {@code file:} URI that names that file.
	 * Any other file is temporary storage of a resource received from elsewhere (an upload, for one), which its owner
	 * deletes when it is done with it. The parsed-font cache is keyed by path and keeps the font open, so the font is
	 * not opened from such a file: it is copied like a fetched resource, and the copy is released in {@link #close()}.
	 */
	private static boolean isResourceItself(final Source src) {
		final URI uri = src.getURI();
		if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
			return false;
		}
		try {
			return new File(uri).getAbsoluteFile().equals(src.getFile().getAbsoluteFile());
		} catch (final IllegalArgumentException e) {
			// Not a file: URI that java.io.File takes (an authority, a query, no path)
			return false;
		}
	}

	private static <T> T await(final Future<T> future) throws IOException {
		try {
			return future.get();
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while loading font sources.", e);
		} catch (final ExecutionException e) {
			final var cause = e.getCause();
			if (cause instanceof final IOException ioException) {
				throw ioException;
			}
			if (cause instanceof final RuntimeException runtimeException) {
				throw runtimeException;
			}
			if (cause instanceof final Error error) {
				throw error;
			}
			throw new IOException("Failed to load font sources.", cause);
		}
	}

	/**
	 * Appends the candidates of one family of the style's list to {@code fontList}, in this manager's order
	 * (2026-10-08). {@code FontManagerImpl} takes the families in order and, within each, the document's own faces
	 * before the installed fonts.
	 *
	 * @param fontStyle the font style (its family list is not used)
	 * @param family    the family
	 * @param fontList  the list to append to
	 */
	public synchronized void lookupFamily(final FontStyle fontStyle, final FontFamily family,
			final List<FontSource> fontList) {
		this.lookup(fontStyle, new FontFamilyList(family), fontList, false, true);
	}

	/**
	 * Appends the horizontal sources of one family that upright vertical text did not take ({@link #lookupFamily}
	 * takes only vertical ones for it), not already in {@code fontList} (2026-11-26). They go after every family's
	 * vertical sources, for the characters none of those has: their CJK stands upright and their Latin turns, as in
	 * mixed text, where every such character was a missing glyph. Installed fonts read through Java
	 * ({@code <all-system-fonts>}, embedded or cid-identity) have no vertical source, so Yu Mincho or Meiryo under
	 * {@code output.pdf.fonts.policy=embedded} lost all text of {@code text-orientation: upright}.
	 *
	 * @param fontStyle the font style (its family list is not used)
	 * @param family    the family
	 * @param fontList  the list to append to
	 */
	public synchronized void lookupHorizontalForUpright(final FontStyle fontStyle, final FontFamily family,
			final List<FontSource> fontList) {
		final List<FontSource> all = new ArrayList<FontSource>();
		this.lookup(fontStyle, new FontFamilyList(family), all, false, false);
		addOthers(all, fontList);
	}

	/** Appends the fonts that the list has not got, in whatever place. */
	private static void addOthers(final List<FontSource> fonts, final List<FontSource> fontList) {
		for (final FontSource font : fonts) {
			if (fontList.stream().noneMatch(had -> StandInFontSource.drawing(had) == StandInFontSource.drawing(font))) {
				fontList.add(font);
			}
		}
	}

	/** Whether the style is upright vertical text, which takes vertical sources first (see lookupHorizontalForUpright). */
	public static boolean uprightVertical(final FontStyle fontStyle) {
		return fontStyle.getDirection() == Direction.TB
				&& fontStyle.getTextOrientation() == FontStyle.TextOrientation.UPRIGHT;
	}

	public synchronized FontSource[] lookup(final FontStyle fontStyle) {
		if (fontStyle == null) {
			return this.allFonts.toArray(new FontSource[this.allFonts.size()]);
		}

		final SelectionKey key = SelectionKey.of(fontStyle);
		FontSource[] fonts;
		if (this.fontListCache != null) {
			fonts = this.fontListCache.get(key);
			if (fonts != null) {
				return fonts;
			}
		}

		final List<FontSource> fontList = new ArrayList<FontSource>();
		this.lookup(fontStyle, fontStyle.getFamily(), fontList, false, true);
		if (uprightVertical(fontStyle)) {
			final List<FontSource> all = new ArrayList<FontSource>();
			this.lookup(fontStyle, fontStyle.getFamily(), all, false, false);
			addOthers(all, fontList);
		}
		fonts = fontList.toArray(new FontSource[fontList.size()]);
		if (this.fontListCache == null) {
			this.fontListCache = new LRUCache<SelectionKey, FontSource[]>(128);
		}
		this.fontListCache.put(key, fonts);
		return fonts;
	}

	private static class LRUCache<K, V> extends LinkedHashMap<K, V> {
		private static final long serialVersionUID = 0;

		private final int maxEntries;

		LRUCache(final int maxEntries) {
			super(maxEntries + 1, 0.75f, true);
			this.maxEntries = maxEntries;
		}

		protected boolean removeEldestEntry(final Map.Entry<K, V> eldest) {
			return this.size() > this.maxEntries;
		}
	}

	/**
	 * Selects language-specific generic family chains in order: exact match, language + script, language only.
	 * For equal priority, retains the earlier configuration in document order.
	 */
	protected FontFamilyList resolveGenericFamily(final String name, final Locale requestedLang) {
		if (requestedLang == null || requestedLang.getLanguage().isEmpty()) {
			return this.genericToFamily.get(name);
		}
		final Locale requested = Locale.forLanguageTag(requestedLang.toLanguageTag());
		final List<GenericFamily> candidates = this.genericToLangFamily.get(name);
		GenericFamily best = null;
		int bestScore = 0;
		if (candidates != null) {
			for (final GenericFamily candidate : candidates) {
				final Locale configured = candidate.lang();
				int score = 0;
				if (configured.toLanguageTag().equalsIgnoreCase(requested.toLanguageTag())) {
					score = 3;
				} else if (!configured.getScript().isEmpty() && configured.getCountry().isEmpty()
						&& configured.getVariant().isEmpty()
						&& configured.getLanguage().equalsIgnoreCase(requested.getLanguage())
						&& configured.getScript().equalsIgnoreCase(requested.getScript())) {
					score = 2;
				} else if (configured.getScript().isEmpty() && configured.getCountry().isEmpty()
						&& configured.getVariant().isEmpty()
						&& configured.getLanguage().equalsIgnoreCase(requested.getLanguage())) {
					score = 1;
				}
				if (score > bestScore) {
					best = candidate;
					bestScore = score;
				}
			}
		}
		return best == null ? this.genericToFamily.get(name) : best.family();
	}

	protected void lookup(FontStyle fontStyle, FontFamilyList family, List<FontSource> fontList, boolean recurse,
			boolean verticalOnly) {
		final StandIns standIns = new StandIns();
		for (int i = 0; i < family.getLength(); ++i) {
			final int start = fontList.size();
			this.lookup(fontStyle, family.get(i), fontList, recurse, verticalOnly);
			standIns.family(family.get(i), fontList, start);
		}
	}

	private void lookup(final FontStyle fontStyle, final FontFamily family, final List<FontSource> fontList,
			final boolean recurse, final boolean verticalOnly) {
		// Get fonts matching the family name
		if (family.isGenericFamily()) {
			if (recurse) {
				throw new IllegalStateException("Generic font defined by another generic font");
			}
			final FontFamilyList gfamily = this.resolveGenericFamily(family.getName(), fontStyle.getLang());
			if (gfamily != null) {
				this.lookup(fontStyle, gfamily, fontList, true, verticalOnly);
			}
			return;
		}
		final String name = FontUtils.normalizeName(family.getName());
		final List<FaceEntry> faces = this.documentFaces.get(name);
		if (faces != null) {
			this.selectFaces(fontStyle, name, faces, fontList, verticalOnly);
			return;
		}
		final FontSource[] fonts = MultimapUtils.get(this.nameToFonts, name);
		if (fonts == null) {
			return;
		}

		// Match against each condition
		final Object[][] orders = this.score(fontStyle, fonts, name, verticalOnly);
		if (orders == null) {
			return;
		}
		Arrays.sort(orders, FONT_COMP);
		for (int j = 0; j < fonts.length; ++j) {
			if (orders[j][0] != null) {
				fontList.add((FontSource) orders[j][1]);
			}
		}
	}

	/**
	 * The fonts of one family name with their orders ({@code {order, font}}, a null order for a font that does not
	 * match), or null when none matches.
	 *
	 * @param verticalOnly for upright vertical text, whether only vertical sources match
	 */
	private Object[][] score(final FontStyle fontStyle, final FontSource[] fonts, final String name,
			final boolean verticalOnly) {
		boolean any = false;
		final Object[][] orders = new Object[fonts.length][2];
		for (int j = 0; j < fonts.length; ++j) {
			final int order = this.score(fontStyle, fonts[j], name, verticalOnly);
			if (order >= 0) {
				orders[j][0] = NumberUtils.intValue(order);
				orders[j][1] = fonts[j];
				any = true;
			}
		}
		return any ? orders : null;
	}

	private int score(final FontStyle style, final FontSource font, final String name, final boolean verticalOnly) {
		return this.score(style, font instanceof PDFFontSource pdf ? pdf.getType() : null, font.getDirection(),
				font.getFontName(), font.isItalic(), font.getWeight(), font.getWidthClass(), name, verticalOnly);
	}

	private int score(final FontStyle fontStyle, final Type type, final Direction fsDirection,
			final String sourceName, final boolean italic, final Weight sourceWeight, final int widthClass,
			final String name, final boolean verticalOnly) {
		final FontPolicyList policy = fontStyle.getPolicy();
		int order = 0;

		// Font type is the highest priority condition
		if (type != null) {
			for (int k = 0; k < policy.getLength(); ++k) {
				FontPolicy policyCode = policy.get(k);
				switch (policyCode) {
					case CORE:
						// CORE
						if (type != Type.CORE) {
							continue;
						}
						break;

					case CID_KEYED:
						// CID-Keyed
						if (type != Type.CID_KEYED) {
							continue;
						}
						break;

					case CID_IDENTITY:
						// CID Identity
						if (type != Type.CID_IDENTITY) {
							continue;
						}
						break;

					case EMBEDDED:
						// Embedded
						if (type != Type.EMBEDDED) {
							continue;
						}
						break;

					case OUTLINES:
						// Outlines
						continue;

					default:
						throw new IllegalStateException();
				}
				order = policy.getLength() - k + 1;
				break;
			}
			if (order == 0) {
				// Only the embedded form: readers do not have a document's own font installed
				if (!this.outsidePolicy || type != Type.EMBEDDED) {
					return -1;
				}
				order = 1;
			}
		} else {
			order = 1;
		}

		// Select vertical/horizontal font sources according to text-orientation. mixed keeps
		// both as candidates, with each source's canDisplay distinguishing character types.
		Direction direction = fontStyle.getDirection();
		if (direction != Direction.TB && fsDirection == Direction.TB) {
			return -1;
		}
		if (direction == Direction.TB) {
			if (fontStyle.getTextOrientation() == FontStyle.TextOrientation.UPRIGHT && verticalOnly
					&& fsDirection != Direction.TB) {
				return -1;
			}
			if (fontStyle.getTextOrientation() == FontStyle.TextOrientation.SIDEWAYS
					&& fsDirection == Direction.TB) {
				return -1;
			}
		}

		// Prioritize exact family name matches
		order <<= 4;
		String fontName = FontUtils.normalizeName(sourceName);
		if (fontName.equals(name)) {
			order |= 1;
		} else if (this.strictMatchName) {
			return -1;
		}

		// Italic check has higher priority than weight
		order <<= 4;
		Style style = fontStyle.getStyle();
		if (style == Style.ITALIC) {
			if (italic) {
				order |= 1;
			}
		} else if (style == Style.NORMAL) {
			if (!italic) {
				order |= 1;
			}
		}

		// Weight check
		order <<= 4;
		Weight weight = fontStyle.getWeight();
		int delta = Math.abs(sourceWeight.w - weight.w);
		order |= (0xF & ((1000 - delta) / 100));

		// Width class (font-stretch, 2026-08-29). Among fonts tied on italic/weight,
		// select the closest width class. Order follows css-fonts-4 §5.2 step 1:
		// if the requested width is normal or narrower, try all narrower widths first (nearest first), then wider widths.
		// Reverse that order if the requested width is wider than normal. Five bits (penalty 0..16).
		order <<= 5;
		order |= 31 - widthPenalty(fontStyle.getWidthClass(), widthClass);

		// Oblique has lower priority since it can use transformation
		order <<= 4;
		if (style == Style.OBLIQUE) {
			if (italic) {
				order |= 1;
			}
		}
		return order;
	}

	/**
	 * Penalty for font width class {@code have} relative to requested width class {@code want} (0=match).
	 * The preferred side (narrower for want≤5, wider for want>5) uses the distance itself (0..8);
	 * the other side uses 8+distance (9..16), so every font on the preferred side is selected
	 * before any on the opposite side (css-fonts-4 §5.2 step 1, 2026-08-29).
	 */
	static int widthPenalty(final int want, final int have) {
		final boolean preferred = want <= FontSource.NORMAL_WIDTH_CLASS ? have <= want
				: have >= want;
		final int distance = Math.abs(want - have);
		return preferred ? distance : 8 + distance;
	}

	private static final Comparator<Object[]> FONT_COMP = new Comparator<Object[]>() {
		public int compare(Object[] f1, Object[] f2) {
			Integer i1 = (Integer) f1[0];
			Integer i2 = (Integer) f2[0];
			if (i1 == null & i2 == null) {
				return 0;
			}
			if (i1 == null & i2 != null) {
				return 1;
			}
			if (i1 != null & i2 == null) {
				return -1;
			}
			if (i1.intValue() < i2.intValue()) {
				return 1;
			}
			if (i1.intValue() > i2.intValue()) {
				return -1;
			}
			return 0;
		}
	};

	private static class PdfFontSourceWrapper extends FontSourceWrapper implements PDFFontSource {
		private static final long serialVersionUID = 1L;

		protected final UnicodeRangeList includes;

		public PdfFontSourceWrapper(PDFFontSource source, UnicodeRangeList includes) {
			super(source);
			this.includes = includes;
			assert !includes.isEmpty();
		}

		public boolean canDisplay(int c) {
			if (this.includes.canDisplay(c)) {
				return this.source.canDisplay(c);
			}
			return false;
		}

		@Override
		public boolean canDisplayUpright(int c) {
			return this.includes.canDisplay(c) && this.source.canDisplayUpright(c);
		}

		public PDFFont createFont(String name, ObjectRef fontRef) {
			return ((PDFFontSource) this.source).createFont(name, fontRef);
		}

		public Type getType() {
			return ((PDFFontSource) this.source).getType();
		}
	}
}
