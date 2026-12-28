package net.zamasoft.pdfg2d.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Numbers for what is visited in one order and read in another (2026-12-27). Each thing takes the {@link #next} number when
 * it is visited. Afterwards {@link #move} sends the things of a run to another number, such as a note after the text of the
 * page it was drawn before, and {@link #rank} tells the order of all.
 *
 * <p>
 * A run can hold other runs and the numbers they go to.
 * </p>
 *
 * @author MIYABE Tatsuhiko
 */
public final class ReadingOrder {
	private int last;

	/** The numbers before, at the end of and in place of each run that moved. */
	private List<int[]> moves;

	/** The ranks by number, for {@link #ranked} numbers. */
	private int[] ranks;
	private int ranked = -1;

	/** Takes the next number, from 1. */
	public int next() {
		return ++this.last;
	}

	/** The number taken last. */
	public int last() {
		return this.last;
	}

	/**
	 * Sends a run elsewhere.
	 *
	 * @param from a number taken for this just before the run
	 * @param to   the last number of the run
	 * @param at   a number taken for this outside the run, where the run goes
	 */
	public void move(final int from, final int to, final int at) {
		assert at < from || to < at : from + "-" + to + " > " + at;
		if (from == to) {
			return;
		}
		if (this.moves == null) {
			this.moves = new ArrayList<>();
		}
		this.moves.add(new int[] { from, to, at });
		this.ranked = -1;
	}

	/** Where what has {@code number} is read among all: greater for later. */
	public int rank(final int number) {
		if (this.moves == null) {
			return number;
		}
		if (this.ranked != this.last) {
			this.ranks = this.ranks();
			this.ranked = this.last;
		}
		return this.ranks[number];
	}

	private int[] ranks() {
		final int count = this.moves.size();
		// Until a number has its rank: below zero for one that stands before a run (-1...) or in place of it (-count-1...)
		final int[] ranks = new int[this.last + 1];
		for (int i = 0; i < count; ++i) {
			ranks[this.moves.get(i)[0]] = -1 - i;
			ranks[this.moves.get(i)[2]] = -1 - count - i;
		}
		// Runs nest as deep as the boxes of a document, so not on the stack of the thread.
		final var runs = new ArrayDeque<int[]>();
		runs.push(new int[] { 1, this.last });
		int rank = 0;
		while (!runs.isEmpty()) {
			final int[] run = runs.peek();
			if (run[0] > run[1]) {
				runs.pop();
				continue;
			}
			final int number = run[0]++, mark = ranks[number];
			if (mark == 0) {
				ranks[number] = ++rank;
			} else if (mark >= -count) {
				run[0] = this.moves.get(-1 - mark)[1] + 1;
			} else {
				final int[] move = this.moves.get(-1 - count - mark);
				runs.push(new int[] { move[0] + 1, move[1] });
			}
		}
		return ranks;
	}
}
