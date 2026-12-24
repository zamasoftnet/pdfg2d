package net.zamasoft.pdfg2d.pdf.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.pdf.params.V2EncryptionParams;
import net.zamasoft.zstream.io.impl.StreamFragmentedOutput;

/**
 * A byte string written to an object of an encrypted document: the file holds it encrypted, and the array of the
 * caller is left as it is (RC4 encrypts in place, so the writer encrypts a copy).
 */
public class EncryptedByteStringArgumentTest {
	@Test
	public void theArrayOfTheCallerIsNotEncrypted() throws Exception {
		final var encryption = new V2EncryptionParams();
		encryption.setLength(128);
		encryption.setUserPassword("u-test");
		final var bytes = new byte[] { 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88, (byte) 0x99 };
		final var file = new ByteArrayOutputStream();
		final var builder = new StreamFragmentedOutput(file);
		final var pdf = new PDFWriterImpl(builder, PDFParams.createDefault().withEncryption(encryption));
		try (final var page = pdf.nextPage(595, 842)) {
			// an empty page
		}
		final var sink = pdf.objectSink();
		final var out = sink.startObject(pdf.xref.nextObjectRef());
		out.startArray();
		out.writeBytes8(bytes, 2, 6);
		out.endArray();
		sink.endObject();
		pdf.close();
		builder.close();

		assertArrayEquals(new byte[] { 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88, (byte) 0x99 }, bytes);
		assertFalse(file.toString(StandardCharsets.ISO_8859_1).contains("<334455667788>"),
				"the string is written unencrypted");
	}
}
