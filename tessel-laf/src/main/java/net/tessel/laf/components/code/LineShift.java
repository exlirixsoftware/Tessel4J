package net.tessel.laf.components.code;

import java.util.Map;
import java.util.TreeMap;
import javax.swing.event.DocumentEvent;
import javax.swing.text.Element;

/**
 * Shared rules for keeping line-anchored data (gutter icons, error-strip markers) on the right
 * lines while a document is edited. Keys are zero-based line numbers.
 *
 * <ul>
 *   <li>Inserting line breaks moves every entry below the edit down; an entry on the edited
 *       line moves too when the insertion was at the very start of that line (Enter at
 *       column 0 pushes the line's content down).</li>
 *   <li>Removing line breaks drops entries of lines that disappeared completely and moves the
 *       entries below up.</li>
 * </ul>
 */
final class LineShift {

    private LineShift() {
    }

    /**
     * Returns a copy of {@code map} adjusted for {@code count} line breaks inserted into
     * {@code line}.
     *
     * @param map         entries by line
     * @param line        the line the text was inserted into
     * @param count       number of line breaks inserted
     * @param atLineStart whether the insertion started at column 0 of {@code line}
     * @param <V>         value type
     * @return the adjusted map
     */
    static <V> TreeMap<Integer, V> afterInsert(TreeMap<Integer, V> map, int line, int count, boolean atLineStart) {
        if (count <= 0 || map.isEmpty()) {
            return map;
        }
        int firstMoved = atLineStart ? line : line + 1;
        TreeMap<Integer, V> out = new TreeMap<>(map.headMap(firstMoved, false));
        for (Map.Entry<Integer, V> e : map.tailMap(firstMoved, true).entrySet()) {
            out.put(e.getKey() + count, e.getValue());
        }
        return out;
    }

    /**
     * Returns a copy of {@code map} adjusted for {@code count} line breaks removed by a deletion
     * starting in {@code line}.
     *
     * @param map           entries by line
     * @param line          the line in which the removed range starts
     * @param count         number of line breaks removed
     * @param fromLineStart whether the removed range started at column 0 of {@code line}
     *                      (then {@code line} itself was deleted entirely)
     * @param <V>           value type
     * @return the adjusted map
     */
    static <V> TreeMap<Integer, V> afterRemove(TreeMap<Integer, V> map, int line, int count, boolean fromLineStart) {
        if (count <= 0 || map.isEmpty()) {
            return map;
        }
        // Old lines that vanished completely. When the removal started at a line start, old
        // line (line + count) survives as "line"; otherwise it is merged into "line".
        int deletedFrom = fromLineStart ? line : line + 1;
        int deletedTo = fromLineStart ? line + count - 1 : line + count;
        TreeMap<Integer, V> out = new TreeMap<>(map.headMap(deletedFrom, false));
        for (Map.Entry<Integer, V> e : map.tailMap(deletedTo, false).entrySet()) {
            out.put(e.getKey() - count, e.getValue());
        }
        return out;
    }

    /**
     * Applies a document event to a map.
     *
     * @param map entries by line
     * @param e   an insert or remove event
     * @param <V> value type
     * @return the adjusted map (the same instance if no lines were added or removed)
     */
    static <V> TreeMap<Integer, V> apply(TreeMap<Integer, V> map, DocumentEvent e) {
        Element root = e.getDocument().getDefaultRootElement();
        DocumentEvent.ElementChange ec = e.getChange(root);
        if (ec == null || map.isEmpty()) {
            return map;
        }
        // PlainDocument may report the change from the previous line, so locate the line
        // where the edit begins directly.
        int line = root.getElementIndex(e.getOffset());
        boolean atStart = e.getOffset() == root.getElement(line).getStartOffset();
        int delta = ec.getChildrenAdded().length - ec.getChildrenRemoved().length;
        if (e.getType() == DocumentEvent.EventType.INSERT) {
            return afterInsert(map, line, delta, atStart);
        }
        return afterRemove(map, line, -delta, atStart);
    }
}
