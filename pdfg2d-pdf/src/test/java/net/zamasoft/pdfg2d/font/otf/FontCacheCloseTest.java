package net.zamasoft.pdfg2d.font.otf;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The fonts of the shared cache close when the process ends (2026-12-12), so that deleteOnExit can delete their
 * temporary files: Windows does not delete an open file, and the WOFF/WOFF2 extractions of local {@code @font-face}
 * files and the static instances of the variable fonts of a font directory stayed in the temporary directory after
 * every command-line run.
 */
public class FontCacheCloseTest {
	@TempDir
	Path tempDir;

	@Test
	public void closeAllClosesTheFontsAndDeletesAWoffExtraction() throws Exception {
		final File woff = this.tempDir.resolve("test.woff").toFile();
		Files.copy(Path.of("src/test/resources/woff/test.woff"), woff.toPath());
		assertNotNull(OpenTypeFontSource.getOpenTypeFont(woff, 0));
		final File sfnt;
		synchronized (OpenTypeFontSource.fileToFont) {
			sfnt = OpenTypeFontSource.fileToFont.get(woff.getPath()).get().getSfntFile();
		}
		assertTrue(sfnt.isFile());

		OpenTypeFontSource.closeAll();
		assertFalse(sfnt.exists());
		synchronized (OpenTypeFontSource.fileToFont) {
			assertNull(OpenTypeFontSource.fileToFont.get(woff.getPath()));
		}
		assertTrue(woff.isFile());
	}
}
