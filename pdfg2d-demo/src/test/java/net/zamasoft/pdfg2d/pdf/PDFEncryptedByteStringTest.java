package net.zamasoft.pdfg2d.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.Color;
import java.awt.Font;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.demo.DemoUtils;
import net.zamasoft.pdfg2d.g2d.gc.BridgeGraphics2D;
import net.zamasoft.pdfg2d.gc.font.FontFace;
import net.zamasoft.pdfg2d.gc.font.FontFamilyList;
import net.zamasoft.pdfg2d.pdf.font.PDFFontSourceManager;
import net.zamasoft.pdfg2d.pdf.gc.PDFGC;
import net.zamasoft.pdfg2d.pdf.impl.PDFWriterImpl;
import net.zamasoft.pdfg2d.pdf.params.EncryptionParams;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.pdf.params.V1EncryptionParams;
import net.zamasoft.pdfg2d.pdf.params.V2EncryptionParams;
import net.zamasoft.pdfg2d.pdf.params.V4EncryptionParams;
import net.zamasoft.pdfg2d.pdf.params.V4EncryptionParams.CFM;
import net.zamasoft.pdfg2d.pdf.params.V5EncryptionParams;
import net.zamasoft.pdfg2d.test.TestOutputFiles;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * The byte strings of an encrypted document are encrypted like its other strings: the /Panose of a font descriptor,
 * the /CheckSum of an embedded file, and a file name that is written as a hex string. They were written as they
 * are, so a reader decrypted them into other bytes (2026-12-24).
 */
public class PDFEncryptedByteStringTest {
	private static final String USER = "u-test", OWNER = "o-test";

	/** A name outside ASCII: the file name is then written as a hex string. */
	private static final String ATTACHED_NAME = "\u6dfb\u4ed8.txt";

	private static final byte[] ATTACHED = "attached text".getBytes(StandardCharsets.US_ASCII);

	private record ByteStrings(byte[] panose, byte[] checkSum, byte[] fileName) {
	}

	private File generate(final String name, final PDFParams.Version version, final EncryptionParams encryption)
			throws Exception {
		final var file = TestOutputFiles.outputFile(this.getClass(), name);
		try (final var fsm = new PDFFontSourceManager()) {
			final var face = new FontFace();
			face.src = new net.zamasoft.zstream.resolver.protocol.file.FileSource(
					DemoUtils.getResourceFile("ipaexm.ttf"));
			face.fontFamily = FontFamilyList.create("EncryptedByteStringTest");
			fsm.addFontFace(face);
			var params = PDFParams.createDefault().withVersion(version).withFontSourceManager(fsm);
			if (encryption != null) {
				encryption.setUserPassword(USER);
				encryption.setOwnerPassword(OWNER);
				params = params.withEncryption(encryption);
			}
			try (final var out = new FileOutputStream(file)) {
				final var builder = new StreamFragmentedOutput(out);
				final var pdf = new PDFWriterImpl(builder, params);
				try (final var gc = new PDFGC(pdf.nextPage(595, 842))) {
					final var g2d = new BridgeGraphics2D(gc);
					g2d.setColor(Color.BLACK);
					g2d.setFont(new Font("EncryptedByteStringTest", Font.PLAIN, 14));
					g2d.drawString("\u6697\u53f7\u5316 ABC", 50, 100);
					g2d.dispose();
				}
				try (final var attached = pdf.addAttachment(ATTACHED_NAME, new Attachment("a note", "text/plain"))) {
					attached.write(ATTACHED);
				}
				pdf.close();
				builder.close();
			}
		}
		return file;
	}

	/** The three byte strings as a reader gets them after it has decrypted the objects. */
	private static ByteStrings read(final File file, final String password) throws Exception {
		try (final var doc = password == null ? Loader.loadPDF(file) : Loader.loadPDF(file, password)) {
			byte[] panose = null, checkSum = null, fileName = null;
			for (final var object : doc.getDocument().getObjectsByType(COSName.FONT_DESC)) {
				final var style = ((COSDictionary) object.getObject()).getCOSDictionary(COSName.getPDFName("Style"));
				if (style != null) {
					panose = ((COSString) style.getDictionaryObject(COSName.getPDFName("Panose"))).getBytes();
				}
			}
			for (final var object : doc.getDocument().getObjectsByType(COSName.getPDFName("Filespec"))) {
				final var spec = (COSDictionary) object.getObject();
				fileName = ((COSString) spec.getDictionaryObject(COSName.F)).getBytes();
				final var stream = spec.getCOSDictionary(COSName.EF).getCOSStream(COSName.F);
				checkSum = ((COSString) stream.getCOSDictionary(COSName.PARAMS)
						.getDictionaryObject(COSName.getPDFName("CheckSum"))).getBytes();
			}
			return new ByteStrings(panose, checkSum, fileName);
		}
	}

	private void check(final String name, final PDFParams.Version version, final EncryptionParams encryption)
			throws Exception {
		final var plain = read(this.generate("plain_" + name, version, null), null);
		assertNotNull(plain.panose(), "the font descriptor of the embedded font has a /Panose");
		assertEquals(12, plain.panose().length);
		assertArrayEquals(MessageDigest.getInstance("MD5").digest(ATTACHED), plain.checkSum());
		assertArrayEquals(ATTACHED_NAME.getBytes(StandardCharsets.UTF_8), plain.fileName());

		final var file = this.generate(name, version, encryption);
		// What the file holds is not the string itself ...
		final var raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1)
				.toUpperCase(Locale.ROOT);
		final var hex = HexFormat.of().withUpperCase();
		assertFalse(raw.contains(hex.formatHex(plain.panose())), name + ": /Panose is written unencrypted");
		assertFalse(raw.contains(hex.formatHex(plain.checkSum())), name + ": /CheckSum is written unencrypted");
		assertFalse(raw.contains(hex.formatHex(plain.fileName())), name + ": the file name is written unencrypted");
		// ... and a reader that decrypts it gets the string, with either password
		for (final var password : new String[] { USER, OWNER }) {
			final var read = read(file, password);
			assertArrayEquals(plain.panose(), read.panose(), name + ": /Panose");
			assertArrayEquals(plain.checkSum(), read.checkSum(), name + ": /CheckSum");
			assertArrayEquals(plain.fileName(), read.fileName(), name + ": file name");
		}
	}

	@Test
	public void rc4With40Bits() throws Exception {
		this.check("rc4_40.pdf", PDFParams.Version.V_1_4, new V1EncryptionParams());
	}

	@Test
	public void rc4With128Bits() throws Exception {
		final var encryption = new V2EncryptionParams();
		encryption.setLength(128);
		this.check("rc4_128.pdf", PDFParams.Version.V_1_4, encryption);
	}

	@Test
	public void rc4InACryptFilter() throws Exception {
		final var encryption = new V4EncryptionParams();
		encryption.setLength(128);
		encryption.setCFM(CFM.V2);
		this.check("rc4_v4.pdf", PDFParams.Version.V_1_6, encryption);
	}

	@Test
	public void aesWith128Bits() throws Exception {
		final var encryption = new V4EncryptionParams();
		encryption.setLength(128);
		encryption.setCFM(CFM.AESV2);
		this.check("aes_128.pdf", PDFParams.Version.V_1_6, encryption);
	}

	@Test
	public void aesWith256Bits() throws Exception {
		this.check("aes_256.pdf", PDFParams.Version.V_2_0, new V5EncryptionParams());
	}
}
