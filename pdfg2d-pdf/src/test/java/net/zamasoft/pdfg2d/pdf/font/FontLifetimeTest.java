package net.zamasoft.pdfg2d.pdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;
import net.zamasoft.zstream.resolver.protocol.stream.StreamSource;

class FontLifetimeTest {

	@TempDir
	Path temp;

	/** A failed index replacement left its temporary sibling behind (2026-12-28). */
	@Test
	void failedReplacement() throws Exception {
		var target = temp.resolve("index.bin");
		var index = new FontIndex(target.toFile());
		index.put(temp.resolve("font").toFile(), "test", 0, List.of());
		Files.createDirectory(target);
		var keep = Files.createFile(target.resolve("keep"));
		index.save();
		assertTrue(Files.exists(keep), "Failed replacement damaged the original directory");
		try (var entries = Files.list(temp)) {
			assertEquals(List.of(target), entries.toList(), "Leaked partial font index");
		}
	}

	private static Set<Path> copies() throws IOException {
		var paths = new HashSet<Path>();
		try (var files = Files.newDirectoryStream(Path.of(System.getProperty("java.io.tmpdir")), "copper-font-face*")) {
			files.forEach(paths::add);
		}
		return paths;
	}

	/** An abandoned writer left web font copies until JVM exit (2026-12-28). */
	@Test
	void discard() throws Exception {
		var before = copies();
		var font = Path.of("src/test/resources/ipaexm-novert2500.ttf");
		try (var out = new StreamFragmentedOutput(new ByteArrayOutputStream())) {
			var writer = new PDFWriterImpl(out);
			try {
				try (var in = Files.newInputStream(font)) {
					var face = new FontFace();
					face.src = new StreamSource(URI.create("memory:/a.ttf"), in, "font/ttf", Files.size(font));
					writer.getFontManager().addFontFace(face);
				}
				var made = copies();
				made.removeAll(before);
				assertFalse(made.isEmpty(), "Expected a downloaded font copy");
				writer.discard();
				made.retainAll(copies());
				assertTrue(made.isEmpty(), "Discard leaked font files: " + made);
			} finally {
				writer.close();
			}
		}
	}

	/** Closing a WOFF2 after probing metadata left its decoded font behind (2026-12-28). */
	@Test
	void woff2() throws Exception {
		var compressed = new File("../pdfg2d-font/src/test/resources/data/noto-sans-arabic-subset-overlap.woff2");
		File copy;
		try (var font = new net.zamasoft.pdfg2d.font.FontFile(compressed)) {
			copy = font.getSfntFile();
			assertNotEquals(compressed.getCanonicalFile(), copy.getCanonicalFile(), "Expected a separate sfnt");
			assertTrue(copy.isFile(), "Missing decoded sfnt");
		}
		try {
			assertFalse(copy.exists(), "Closed WOFF2 retained its decoded sfnt");
		} finally {
			Files.deleteIfExists(copy.toPath());
		}
	}
}
