package net.zamasoft.pdfg2d.font.table;

import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * OpenType GSUB (Glyph Substitution) table.
 * <p>
 * Provides lookup tables for substituting one glyph (or sequence of glyphs)
 * with another, supporting features such as ligature formation, vertical
 * forms, and script-specific alternate glyphs.  The table is structured as a
 * script list, feature list, and lookup list as defined by the OpenType
 * specification.
 * </p>
 * <p>Currently implemented lookup types:
 * <ul>
 *   <li>Type 1 – Single substitution (one glyph → one glyph)</li>
 *   <li>Type 4 – Ligature substitution (multiple glyphs → one glyph)</li>
 *   <li>Type 7 – Extension substitution, when it wraps type 1 or 4</li>
 * </ul>
 * </p>
 *
 * @param scriptList  the script list mapping scripts to language systems and features
 * @param featureList the feature list associating feature tags with lookup indices
 * @param lookupList  the lookup list containing the actual substitution data
 * @author <a href="mailto:david@steadystate.co.uk">David Schweinsberg</a>
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
public record GsubTable(ScriptList scriptList, FeatureList featureList, LookupList lookupList)
		implements Table, LookupSubtableFactory {

	protected GsubTable(final DirectoryEntry de, final RandomAccessFile raf) throws IOException {
		this(readData(de, raf));
	}

	private GsubTable(GsubTable other) {
		this(other.scriptList, other.featureList, other.lookupList);
	}

	private static GsubTable readData(final DirectoryEntry de, final RandomAccessFile raf) throws IOException {
		synchronized (raf) {
			raf.seek(de.offset());

			// GSUB Header
			raf.readInt(); // version
			final int scriptListOffset = raf.readUnsignedShort();
			final int featureListOffset = raf.readUnsignedShort();
			final int lookupListOffset = raf.readUnsignedShort();

			// We need a temporary factory to read the lookup list
			final LookupSubtableFactory factory = GsubTable::readSubtable;

			// Script List
			final ScriptList scriptList = new ScriptList(raf, de.offset() + scriptListOffset);

			// Feature List
			final FeatureList featureList = new FeatureList(raf, de.offset() + featureListOffset);

			// Lookup List
			final LookupList lookupList = new LookupList(raf, de.offset() + lookupListOffset, factory);

			return new GsubTable(scriptList, featureList, lookupList);
		}
	}

	/**
	 * Reads a lookup subtable of the given GSUB lookup type. Only type 1 (single
	 * substitution: one glyph to one glyph) and type 4 (ligature substitution:
	 * several glyphs to one glyph) are read, also when a type 7 extension
	 * subtable wraps them; the other types (2 multiple, 3 alternate, 5 context,
	 * 6 chaining context and 8 reverse chaining single substitution) return
	 * {@code null}.
	 *
	 * @param type   the lookup type
	 * @param raf    the font file
	 * @param offset the offset of the subtable in the file
	 * @return the subtable, or {@code null} for a type that is not read
	 * @throws IOException if an I/O error occurs
	 */
	@Override
	public LookupSubtable read(final int type, final RandomAccessFile raf, final int offset) throws IOException {
		return readSubtable(type, raf, offset);
	}

	/**
	 * Reads one subtable. A type 7 extension subtable (format 1: format, the wrapped lookup type, and a 32-bit
	 * offset from the extension subtable) is followed to the subtable it wraps (2026-12-08, round 21: Material
	 * Symbols puts its rlig ligatures in an extension lookup, and the icon names were printed as text).
	 */
	private static LookupSubtable readSubtable(final int type, final RandomAccessFile raf, final int offset)
			throws IOException {
		return switch (type) {
			case 1 -> SingleSubst.read(raf, offset);
			case 4 -> LigatureSubst.read(raf, offset);
			case 7 -> {
				final int extensionType;
				final long extensionOffset;
				synchronized (raf) {
					raf.seek(offset);
					if (raf.readUnsignedShort() != 1) {
						yield null;
					}
					extensionType = raf.readUnsignedShort();
					extensionOffset = raf.readInt() & 0xFFFFFFFFL;
				}
				// An extension never wraps another extension (OpenType GSUB, Extension Substitution).
				yield extensionType == 7 || offset + extensionOffset > Integer.MAX_VALUE ? null
						: readSubtable(extensionType, raf, (int) (offset + extensionOffset));
			}
			default -> null;
		};
	}

	/** The OpenType feature tag for standard ligatures. */
	private static final int TAG_LIGA = 0x6c696761;

	/**
	 * Collects the {@link LigatureSubstFormat1} subtables of every
	 * {@code liga} feature, across scripts and languages.
	 *
	 * @return the ligature substitution subtables (possibly empty)
	 */
	public java.util.List<LigatureSubstFormat1> collectLigatures() {
		return this.collectLigatures(TAG_LIGA);
	}

	/**
	 * Collects the {@link LigatureSubstFormat1} subtables of every feature
	 * record with the given tag, across scripts and languages. Shared lookups
	 * are deduplicated, and subtables are returned in ascending lookup-list
	 * index order.
	 *
	 * @param tag the packed 4-byte feature tag
	 * @return the ligature substitution subtables (possibly empty)
	 */
	public java.util.List<LigatureSubstFormat1> collectLigatures(final int tag) {
		final var records = this.featureList.featureRecords();
		final var features = this.featureList.features();
		final var byLookup = new java.util.TreeMap<Integer, java.util.List<LigatureSubstFormat1>>();
		for (int i = 0; i < records.length; i++) {
			if (records[i].tag() != tag) {
				continue;
			}
			final var feature = features[i];
			for (int li = 0; li < feature.getLookupCount(); li++) {
				final int lookupIndex = feature.getLookupListIndex(li);
				if (byLookup.containsKey(lookupIndex)) {
					continue;
				}
				final var subs = new java.util.ArrayList<LigatureSubstFormat1>();
				final var lookup = this.lookupList.lookups()[lookupIndex];
				for (int si = 0; si < lookup.getSubtableCount(); si++) {
					if (lookup.getSubtable(si) instanceof LigatureSubstFormat1 ls) {
						subs.add(ls);
					}
				}
				byLookup.put(lookupIndex, subs);
			}
		}
		final var result = new java.util.ArrayList<LigatureSubstFormat1>();
		for (final var subs : byLookup.values()) {
			result.addAll(subs);
		}
		return result;
	}

	/**
	 * Collects the {@link SingleSubst} subtables of every feature record with
	 * the given tag, across scripts and languages (same collection policy as
	 * {@link #collectLigatures()}: no script/language filtering, shared lookups
	 * deduplicated). Subtables are returned in ascending lookup-list order so
	 * that composing them applies the font's intended precedence.
	 *
	 * @param tag the packed 4-byte feature tag (e.g. {@code 0x6a703738} for
	 *            {@code jp78})
	 * @return the single-substitution subtables (possibly empty)
	 */
	public java.util.List<SingleSubst> collectSingleSubstitutions(final int tag) {
		final var records = this.featureList.featureRecords();
		final var features = this.featureList.features();
		final var byLookup = new java.util.TreeMap<Integer, java.util.List<SingleSubst>>();
		for (int i = 0; i < records.length; i++) {
			if (records[i].tag() != tag) {
				continue;
			}
			final var feature = features[i];
			for (int li = 0; li < feature.getLookupCount(); li++) {
				final int lookupIndex = feature.getLookupListIndex(li);
				if (byLookup.containsKey(lookupIndex)) {
					continue;
				}
				final var subs = new java.util.ArrayList<SingleSubst>();
				final var lookup = this.lookupList.lookups()[lookupIndex];
				for (int si = 0; si < lookup.getSubtableCount(); si++) {
					if (lookup.getSubtable(si) instanceof SingleSubst ss) {
						subs.add(ss);
					}
				}
				byLookup.put(lookupIndex, subs);
			}
		}
		final var result = new java.util.ArrayList<SingleSubst>();
		for (final var subs : byLookup.values()) {
			result.addAll(subs);
		}
		return result;
	}

	@Override
	public int getType() {
		return GSUB;
	}

	public ScriptList getScriptList() {
		return this.scriptList;
	}

	public FeatureList getFeatureList() {
		return this.featureList;
	}

	public LookupList getLookupList() {
		return this.lookupList;
	}

	@Override
	public String toString() {
		return "GSUB";
	}
}
