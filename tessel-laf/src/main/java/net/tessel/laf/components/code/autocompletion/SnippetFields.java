package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * The navigation and range-tracking logic of an active snippet, independent of Swing.
 *
 * <p>Placeholders with the same number form a group; the first occurrence is the
 * <em>primary</em> field the user edits, the others are mirrors. Groups are visited in
 * ascending order with $0 last. Document edits are reported with {@link #inserted} and
 * {@link #removed}, which keep all ranges up to date and tell whether the edit stayed inside
 * the current field (otherwise the session should end).</p>
 */
public final class SnippetFields {

    /** A mutable placeholder range in document offsets. */
    public static final class Range {
        private final int index;
        private int start;
        private int end;
        private final List<String> choices;

        Range(int index, int start, int end, List<String> choices) {
            this.index = index;
            this.start = start;
            this.end = end;
            this.choices = choices;
        }

        /**
         * Returns the tab-stop number.
         *
         * @return the index
         */
        public int index() {
            return index;
        }

        /**
         * Returns the start offset.
         *
         * @return the start
         */
        public int start() {
            return start;
        }

        /**
         * Returns the end offset.
         *
         * @return the end
         */
        public int end() {
            return end;
        }

        /**
         * Returns the choices of a choice placeholder.
         *
         * @return the choices, possibly empty
         */
        public List<String> choices() {
            return choices;
        }

        @Override
        public String toString() {
            return "$" + index + "[" + start + "," + end + "]";
        }
    }

    private final List<Range> ranges = new ArrayList<>();
    private final List<Integer> order = new ArrayList<>();
    private int current;

    /**
     * Creates the fields of a snippet inserted at {@code base}.
     *
     * @param snippet the parsed snippet
     * @param base    document offset of the snippet's first character
     */
    public SnippetFields(SnippetParser.ParsedSnippet snippet, int base) {
        TreeSet<Integer> indexes = new TreeSet<>();
        for (SnippetParser.Placeholder p : snippet.placeholders()) {
            ranges.add(new Range(p.index(), base + p.start(), base + p.end(), p.choices()));
            if (p.index() != 0) {
                indexes.add(p.index());
            }
        }
        order.addAll(indexes);
        order.add(0);
        current = 0;
    }

    /**
     * Returns the number of the current tab stop.
     *
     * @return the current index (0 = final caret)
     */
    public int currentIndex() {
        return order.get(current);
    }

    /**
     * Returns whether the final caret position is current (the session can end).
     *
     * @return {@code true} at $0
     */
    public boolean atEnd() {
        return currentIndex() == 0;
    }

    /**
     * Moves to the next tab stop.
     *
     * @return {@code false} if already at $0
     */
    public boolean next() {
        if (current >= order.size() - 1) {
            return false;
        }
        current++;
        return true;
    }

    /**
     * Moves to the previous tab stop.
     *
     * @return {@code false} if already at the first
     */
    public boolean previous() {
        if (current == 0) {
            return false;
        }
        current--;
        return true;
    }

    /**
     * Returns the primary field of the current group.
     *
     * @return the range
     */
    public Range primary() {
        return primaryOf(currentIndex());
    }

    private Range primaryOf(int index) {
        for (Range r : ranges) {
            if (r.index == index) {
                return r;
            }
        }
        throw new IllegalStateException("no placeholder $" + index);
    }

    /**
     * Returns the other occurrences of the current group (to mirror the primary's text into).
     *
     * @return the mirror ranges
     */
    public List<Range> mirrors() {
        Range p = primary();
        List<Range> out = new ArrayList<>();
        for (Range r : ranges) {
            if (r.index == p.index && r != p) {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * Returns all ranges (for highlighting).
     *
     * @return the ranges
     */
    public List<Range> all() {
        return List.copyOf(ranges);
    }

    /**
     * Updates the ranges after text was inserted.
     *
     * @param offset where the text was inserted
     * @param length its length
     * @return {@code true} if the insertion is inside (or at the edge of) the current primary
     *         field
     */
    public boolean inserted(int offset, int length) {
        Range p = primary();
        boolean inside = offset >= p.start && offset <= p.end;
        for (Range r : ranges) {
            if (r == p && inside) {
                r.end += length;
            } else if (offset < r.start || (offset == r.start && r.start != r.end)) {
                r.start += length;
                r.end += length;
            } else if (offset < r.end) {
                r.end += length;
            }
        }
        return inside;
    }

    /**
     * Updates the ranges after text was removed.
     *
     * @param offset start of the removed text
     * @param length its length
     * @return {@code true} if the removal was entirely inside the current primary field
     */
    public boolean removed(int offset, int length) {
        Range p = primary();
        boolean inside = offset >= p.start && offset + length <= p.end;
        for (Range r : ranges) {
            r.start = map(r.start, offset, length);
            r.end = map(r.end, offset, length);
        }
        return inside;
    }

    private static int map(int pos, int offset, int length) {
        if (pos <= offset) {
            return pos;
        }
        return pos >= offset + length ? pos - length : offset;
    }

    /**
     * Sets a range explicitly (after its text was replaced by mirroring).
     *
     * @param r     the range
     * @param start new start
     * @param end   new end
     */
    public void setRange(Range r, int start, int end) {
        r.start = start;
        r.end = end;
    }
}
