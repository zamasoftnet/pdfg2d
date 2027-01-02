package net.zamasoft.pdfg2d.pdf.gc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.zamasoft.pdfg2d.gc.text.TextRole;
import net.zamasoft.pdfg2d.pdf.PDFPageOutput;
import net.zamasoft.pdfg2d.pdf.StructureRef;
import net.zamasoft.pdfg2d.pdf.form.Appearance;
import net.zamasoft.pdfg2d.pdf.form.ChoiceField;
import net.zamasoft.pdfg2d.pdf.params.PDFParams;
import net.zamasoft.pdfg2d.pdf.params.TaggedParams;

class LogicalPageTest {

	private static final PDFParams TAGGED = PDFParams.createDefault().withTagged(TaggedParams.TAGGED);

	private static PDFPageOutput page(PDFGC gc) {
		return (PDFPageOutput) gc.getPDFGraphicsOutput();
	}

	/** An appearance in PDF 1.3 required a transparency group (2026-12-28). */
	@Test
	void widget() throws Exception {
		String pdf = PageStrokeTest.pdf(PDFParams.createDefault().withVersion(PDFParams.Version.V_1_3), gc -> {
			var field = new ChoiceField("x", PageStrokeTest.box(), List.of("A"), "A", false, null, 8, false, false);
			page(gc).addFormField(field, new Appearance(g -> g.fill(PageStrokeTest.box())));
		});
		assertTrue(pdf.contains("/AP ") && pdf.contains("/Subtype /Form"), "Missing widget appearance");
		assertFalse(pdf.contains("/Transparency"), "Widget uses unsupported transparency");
	}

	/** Duplicate export values made the selected rows ambiguous (2026-12-28). */
	@Test
	void selection() throws Exception {
		String pdf = PageStrokeTest.pdf(gc -> page(gc).addFormField(new ChoiceField("x", PageStrokeTest.box(),
				List.of("A", "B", "C"), null, false, null, 8, false, false,
				List.of("v", "v", "v"), List.of(0, 2))));
		assertTrue(pdf.matches("(?s).*?/I \\[ *0 2 *\\].*"), "Missing disambiguating row indices");
		assertTrue(pdf.contains("/Ff 2097152"), "Missing MultiSelect flag");
	}

	private static void mark(PDFPageOutput page, StructureRef ref) throws Exception {
		page.beginStructContent(ref);
		page.beginMark("P", null);
		page.endMark();
		page.endStructContent();
	}

	/** Marks at reserved places followed paint order instead of reading order (2026-12-28). */
	@Test
	void reservedOrder() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			var first = p.structPlace(p.declareStructElement(null, "P", null));
			mark(p, first.nextPlace());
			mark(p, first);
		});
		assertTrue(pdf.matches("(?s).*?/K \\[ *1 0 *\\].*"), "Earlier slot must contain the second painted MCID");
	}

	/** A place lost the table enclosing its cell (2026-12-28). */
	@Test
	void ancestor() throws Exception {
		PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			var table = p.declareStructElement(null, "Table", null);
			var row = p.declareStructElement(table, "TR", null);
			var place = p.structPlace(p.declareStructElement(row, "TD", null));
			assertSame(table, place.enclosing("Table"), "Cell cannot find its own table");
			assertNull(place.enclosing("TH"), "A sibling is not an ancestor");
		});
	}

	/** Notes had no identifier by which the reader could find them (2026-12-28). */
	@Test
	void notes() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			mark(p, p.declareStructElement(null, "Note", null));
		});
		var id = java.util.regex.Pattern.compile("/ID (\\([^)]+\\))").matcher(pdf);
		assertTrue(id.find(), "Note has no ID");
		assertTrue(pdf.contains("/IDTree") && pdf.contains("/Names [ " + id.group(1) + " "),
				"Note ID is absent from the name tree");
	}

	/** A labelled list in PDF/UA-2 lacked its numbering kind (2026-12-28). */
	@Test
	void description() throws Exception {
		var params = PDFParams.createDefault().withVersion(PDFParams.Version.V_2_0).withTagged(TaggedParams.pdfua2("en"));
		String pdf = PageStrokeTest.pdf(params, gc -> {
			var p = page(gc);
			var item = p.declareStructElement(p.declareStructElement(null, "L", null), "LI", null);
			mark(p, p.declareStructElement(item, "Lbl", null));
			mark(p, p.declareStructElement(item, "LBody", null));
		});
		assertTrue(pdf.contains("/ListNumbering /Description"), "Missing description-list numbering");
	}

	/** A joined header lost its span or extended past the final row (2026-12-28). */
	@Test
	void joinedHeader() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			var group = p.declareStructElement(p.declareStructElement(null, "Table", null), "TBody", null);
			var cell = p.declareStructElement(p.declareStructElement(group, "TR", null), "TH", "Column");
			cell.setSpans(3, 8);
			mark(p, cell);
			p.declareStructElement(group, "TR", null);
		});
		assertTrue(pdf.contains("/Scope /Column") && pdf.contains("/ColSpan 3"), "Lost column header coverage");
		assertTrue(pdf.contains("/RowSpan 2"), "Span must end at the last row in the group");
	}

	/** A standalone header group was left without a table body (2026-12-28). */
	@Test
	void headOnly() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			var table = p.declareStructElement(null, "Table", null);
			var row = p.declareStructElement(p.declareStructElement(table, "THead", null), "TR", null);
			mark(p, p.declareStructElement(row, "TH", "Column"));
		});
		assertTrue(pdf.contains("/S /TBody"), "Table needs a body even when it contains only headers");
	}

	/** A repeated heading was read again on every page (2026-12-28). */
	@Test
	void runningText() throws Exception {
		for (var role : List.of(TextRole.REPEATED, TextRole.MARGIN)) {
			String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
				try (var scope = gc.beginTextRole(role)) {
					var layer = gc.createGroupImage(10, 10);
					layer.fill(PageStrokeTest.box());
					gc.drawImage(layer.finish());
				}
			});
			assertTrue(pdf.contains("/Artifact BMC") && !pdf.contains("/MCID "), "Exposed " + role);
		}
	}

	/** A painted annotation preceded its base in the structure (2026-12-28). */
	@Test
	void ruby() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			try (var ruby = gc.beginTextRole(TextRole.RUBY)) {
				for (var role : List.of(TextRole.RUBY_TEXT, TextRole.RUBY_BASE)) {
					try (var part = gc.beginTextRole(role)) {
						page(gc).beginMark("Span", null);
						page(gc).endMark();
					}
				}
			}
		});
		String base = reference(pdf, "RB");
		String reading = reference(pdf, "RT");
		assertTrue(pdf.matches("(?s).*?/S /Ruby [^>]*?/K \\[ *" + base + " " + reading + " *\\].*"),
				"Expected ruby base before annotation in the Ruby children");
	}

	private static String reference(String pdf, String role) {
		var object = java.util.regex.Pattern.compile("(\\d+) 0 obj << */Type /StructElem /S /" + role + " ").matcher(pdf);
		assertTrue(object.find(), "Missing structure element " + role);
		return object.group(1) + " 0 R";
	}

	/** Updating a bookmark on another page renamed the current entry (2026-12-28). */
	@Test
	void lateTitle() throws Exception {
		var params = PDFParams.createDefault().withBookmarks(true);
		String pdf = PageStrokeTest.pdf(params, gc -> {
			var p = page(gc);
			var point = new Point2D.Double(2, 4);
			p.startBookmark("pending", point);
			var rename = p.bookmarkTitleUpdater();
			p.endBookmark();
			try (var second = gc.getPdfWriter().nextPage(100, 100)) {
				second.startBookmark("second", point);
				rename.accept("first");
				second.endBookmark();
			}
		});
		assertTrue(pdf.contains("/Title (first)") && pdf.contains("/Title (second)"), "Updated the wrong outline");
	}

	/** A composited figure lost its label or named the containing paragraph (2026-12-28). */
	@Test
	void groupedFigure() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			var paragraph = p.declareStructElement(null, "P", null);
			paragraph.setFigureAlt("wrong");
			var figure = p.declareStructElement(paragraph, "Figure", null);
			var place = p.structPlace(figure);
			place.setFigureAlt("diagram");
			mark(p, place);
		});
		assertTrue(pdf.contains("/Alt (diagram)"), "Missing composite figure description");
		assertFalse(pdf.contains("/Alt (wrong)"), "A paragraph took its figure's name");
	}

	/** A layer moved in reading order stayed in its original slot (2026-12-28). */
	@Test
	void movedRun() throws Exception {
		String pdf = PageStrokeTest.pdf(TAGGED, gc -> {
			var p = page(gc);
			var paragraph = p.declareStructElement(null, "P", null);
			var order = p.structPositions();
			int from = order.next();
			var layer = p.structPlace(paragraph);
			int end = order.last();
			var text = p.structPlace(paragraph);
			order.move(from, end, order.next());
			mark(p, layer);
			mark(p, text);
		});
		assertTrue(pdf.matches("(?s).*?/K \\[ *1 0 *\\].*"), "Layer was read before the text it follows");
	}

	/** A recorded layer forgot its logical position when replayed (2026-12-28). */
	@Test
	void replayOrder() throws Exception {
		var recorder = new net.zamasoft.pdfg2d.gc.RecorderGC(null);
		recorder.setReadingOrder(9);
		try (var state = recorder.begin()) {
			recorder.setReadingOrder(3);
		}
		recorder.fill(PageStrokeTest.box());
		var positions = new java.util.ArrayList<Long>();
		recorder.getPage().drawTo(new net.zamasoft.pdfg2d.gc.NoOpGC(null) {
			long position;

			@Override
			public void setReadingOrder(long order) {
				position = order;
			}

			@Override
			public void fill(java.awt.Shape shape) {
				positions.add(position);
			}
		});
		assertEquals(List.of(3L), positions, "Reading position must survive graphics restore");
	}
}
