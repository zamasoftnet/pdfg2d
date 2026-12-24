package net.zamasoft.pdfg2d.font.cff;

/**
 * Fixed-capacity operand stack used when interpreting Type 2 CharString
 * programs (CFF glyph outlines).  Values are stored as integers; fixed-point
 * fractions are represented as integers scaled by 65536.  The maximum stack
 * depth is 48 entries as required by the Type 2 CharString specification.
 *
 * @author MIYABE Tatsuhiko
 * @since 1.0
 */
class Type2Stack {
	private int size = 0;
	private final int[] values;

	/**
	 * Creates a new empty Type 2 stack with a capacity of 48 elements.
	 */
	public Type2Stack() {
		final int size = 48;
		this.values = new int[size];
	}

	/**
	 * Pushes an integer value onto the top of the stack.
	 *
	 * @param value the value to push
	 */
	public void push(final int value) {
		this.values[this.size] = value;
		++this.size;
	}

	/**
	 * Returns the element at the given position without modifying the stack.
	 *
	 * @param ix zero-based index from the bottom of the stack
	 * @return the element at the given index
	 */
	public int get(final int ix) {
		assert ix < this.size;
		return this.values[ix];
	}

	/**
	 * Pops and returns the top element.
	 *
	 * @return the top element
	 */
	public int pop() {
		return this.values[--this.size];
	}

	/**
	 * Clears all elements from the stack.
	 */
	public void clear() {
		this.size = 0;
	}

	/**
	 * Removes the bottom {@code count} elements, shifting the remaining elements
	 * towards the bottom.
	 *
	 * @param count the number of elements to remove from the bottom
	 */
	public void clear(final int count) {
		this.size -= count;
		System.arraycopy(this.values, count, this.values, 0, this.size);
	}

	/**
	 * Returns the current number of elements on the stack.
	 *
	 * @return the stack depth
	 */
	public int size() {
		return this.size;
	}
}
