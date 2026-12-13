package net.zamasoft.pdfg2d.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Ensures that {@link FontFile#close()} deletes decompressed WOFF files and leaves raw font files untouched (2026-10-05).
 * Calls that used only sfnt, such as variable font detection, left decompressed files without an owner.
 */
public class FontFileCloseTest {
	@Test
	public void closeDeletesTheExtractedFile() throws Exception {
		final File woff = new File("src/test/resources/data/test.woff");
		final File sfnt;
		try (final FontFile fontFile = new FontFile(woff)) {
			sfnt = fontFile.getSfntFile();
			assertNotEquals(woff, sfnt);
			assertTrue(sfnt.isFile());
		}
		assertFalse(sfnt.exists());
		assertTrue(woff.isFile());
	}

	@Test
	public void closeAfterOpeningAFontDeletesTheExtractedFile() throws Exception {
		final File sfnt;
		try (final FontFile fontFile = new FontFile(new File("src/test/resources/data/test.woff"))) {
			sfnt = fontFile.getSfntFile();
			fontFile.getFont();
		}
		assertFalse(sfnt.exists());
	}

	@Test
	public void closeLeavesARawFontAlone() throws Exception {
		final File ttf = new File("src/test/resources/data/test.ttf");
		try (final FontFile fontFile = new FontFile(ttf)) {
			assertEquals(ttf, fontFile.getSfntFile());
			fontFile.getFont();
		}
		assertTrue(ttf.isFile());
	}

	/**
	 * A collection whose offset is negative fails before the font owns its file, and the file is closed (2026-12-12,
	 * codex's review of the temporary files left on Windows).
	 */
	@Test
	public void aBrokenCollectionClosesItsFile(@TempDir final Path dir) throws Exception {
		final File ttc = dir.resolve("broken.ttc").toFile();
		try (final DataOutputStream out = new DataOutputStream(new FileOutputStream(ttc))) {
			out.writeBytes("ttcf");
			out.writeInt(0x00010000);
			out.writeInt(1);
			out.writeInt(-16);
		}
		final FontFile fontFile = new FontFile(ttc);
		assertThrows(IOException.class, fontFile::getFont);
		assertNotOpen(ttc);
	}

	/**
	 * A WOFF font nobody closes releases its extraction once it is unreachable (2026-12-12, codex's review): the release
	 * held the FontFile, which held the font through fonts[], so the Cleaner never ran and the file stayed until exit.
	 */
	@Test
	public void anUnreachableWoffFontReleasesItsExtraction(@TempDir final Path dir) throws Exception {
		final File woff = dir.resolve("test.woff").toFile();
		Files.copy(new File("src/test/resources/data/test.woff").toPath(), woff.toPath());
		final File sfnt = openAndDrop(woff);
		for (int i = 0; i < 100 && sfnt.exists(); i++) {
			System.gc();
			Thread.sleep(50);
		}
		assertFalse(sfnt.exists());
	}

	private static File openAndDrop(final File woff) throws IOException {
		final FontFile fontFile = new FontFile(woff);
		fontFile.getFont();
		final File sfnt = fontFile.getSfntFile();
		assertTrue(sfnt.isFile());
		return sfnt;
	}

	/** Linux lists the open files of the process; Windows does not delete an open file. */
	static void assertNotOpen(final File file) throws IOException {
		final Path fds = Path.of("/proc/self/fd");
		if (!Files.isDirectory(fds)) {
			assertTrue(file.delete(), "still open: " + file);
			return;
		}
		final Path real = file.toPath().toRealPath();
		try (Stream<Path> list = Files.list(fds)) {
			for (final Path fd : (Iterable<Path>) list::iterator) {
				final Path target;
				try {
					target = Files.readSymbolicLink(fd);
				} catch (final IOException e) {
					continue;
				}
				assertNotEquals(real, target, "still open: " + file);
			}
		}
	}
}
