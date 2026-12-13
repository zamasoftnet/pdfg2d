package net.zamasoft.pdfg2d.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A font that fails to read closes its file at once (2026-12-12). Nothing else holds the font, so the file stayed open
 * until a garbage collection, and Windows does not delete an open file: a font face whose URL answered 403 or 429 with
 * an HTML or text body, or a broken font in an EPUB, stayed in the temporary directory after every run.
 */
public class OpenTypeFontFailedReadTest {
	@ParameterizedTest
	@ValueSource(strings = { "<html>\r\n<head><title>403 Forbidden</title></head>\r\n<body></body>\r\n</html>\r\n",
			"Too Many Requests", "not a font at all" })
	public void aFontThatFailsToReadClosesItsFile(final String body, @TempDir final Path dir) throws Exception {
		final File file = dir.resolve("copper-font-face.font").toFile();
		Files.writeString(file.toPath(), body, StandardCharsets.ISO_8859_1);
		final RandomAccessFile raf = new RandomAccessFile(file, "r");
		final AtomicBoolean released = new AtomicBoolean();
		assertThrows(IOException.class, () -> new OpenTypeFont(raf, () -> released.set(true)));
		assertFalse(raf.getFD().valid());
		assertTrue(released.get());
	}

	/** A release that fails is added to the read error, which stays the one thrown (2026-12-12, codex's review). */
	@Test
	public void aFailingReleaseKeepsTheReadError(@TempDir final Path dir) throws Exception {
		final File file = dir.resolve("copper-font-face.font").toFile();
		Files.writeString(file.toPath(), "Too Many Requests", StandardCharsets.ISO_8859_1);
		final RandomAccessFile raf = new RandomAccessFile(file, "r");
		final IOException e = assertThrows(IOException.class, () -> new OpenTypeFont(raf, () -> {
			throw new IllegalStateException("release");
		}));
		assertEquals(1, e.getSuppressed().length);
		assertEquals("release", e.getSuppressed()[0].getMessage());
		assertFalse(raf.getFD().valid());
	}
}
