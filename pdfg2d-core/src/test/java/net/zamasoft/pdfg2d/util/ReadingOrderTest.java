package net.zamasoft.pdfg2d.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/** Numbers visited in one order and read in another. */
public class ReadingOrderTest {
	private final ReadingOrder order = new ReadingOrder();
	private final List<String> names = new ArrayList<>();
	private final List<Integer> numbers = new ArrayList<>();

	private void visit(final String name) {
		this.names.add(name);
		this.numbers.add(this.order.next());
	}

	private String read() {
		final List<Integer> items = new ArrayList<>();
		for (int i = 0; i < this.names.size(); ++i) {
			items.add(i);
		}
		items.sort(java.util.Comparator.comparingInt(i -> this.order.rank(this.numbers.get(i))));
		return items.stream().map(this.names::get).collect(Collectors.joining(" "));
	}

	@Test
	public void withoutMovesTheNumbersAreTheRanks() {
		this.visit("a");
		this.visit("b");
		assertEquals("a b", this.read());
		assertEquals(2, this.order.rank(2));
	}

	@Test
	public void aRunIsReadLater() {
		final int from = this.order.next();
		this.visit("note1");
		this.visit("note2");
		final int to = this.order.last();
		this.visit("a");
		assertEquals("note1 note2 a", this.read());
		this.order.move(from, to, this.order.next());
		this.visit("b");
		assertEquals("a note1 note2 b", this.read());
	}

	@Test
	public void aRunIsReadAtANumberKeptForIt() {
		this.visit("a");
		final int at = this.order.next();
		this.visit("b");
		final int from = this.order.next();
		this.visit("positioned");
		this.order.move(from, this.order.last(), at);
		this.visit("c");
		assertEquals("a positioned b c", this.read());
	}

	@Test
	public void runsMoveWithinARun() {
		final int outer = this.order.next();
		final int inner = this.order.next();
		this.visit("in");
		final int innerEnd = this.order.last();
		this.visit("out1");
		this.order.move(inner, innerEnd, this.order.next());
		this.visit("out2");
		final int outerEnd = this.order.last();
		this.visit("text");
		this.order.move(outer, outerEnd, this.order.next());
		this.visit("end");
		assertEquals("text out1 in out2 end", this.read());
	}

	@Test
	public void deepRunsDoNotUseTheStack() {
		final int depth = 100000;
		final int[] from = new int[depth];
		for (int i = 0; i < depth; ++i) {
			from[i] = this.order.next();
		}
		this.visit("deep");
		for (int i = depth - 1; i >= 0; --i) {
			final int to = this.order.last();
			this.visit("t");
			this.order.move(from[i], to, this.order.next());
		}
		assertEquals(depth + 1, this.order.rank(this.numbers.get(0)));
	}
}
