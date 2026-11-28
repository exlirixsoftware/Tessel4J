package net.tessel.laf.components.code;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;

/**
 * Problem markers (errors, warnings, hints) attached to document lines and shown in the
 * {@link ErrorStrip}. A line can hold several markers.
 *
 * <p>Markers follow edits like gutter icons do (see {@link LineIconModel}): they move with
 * their line, and markers of deleted lines are dropped. Typical use is a checker that calls
 * {@link #clear()} and re-adds its findings after each analysis run.</p>
 *
 * <p>Line numbers in this class are zero-based. Must be used on the Event Dispatch Thread.</p>
 */
public final class ErrorStripModel {

    /**
     * A marker. Besides the error strip it is drawn as a squiggly underline in the text: under
     * {@code length} characters starting at zero-based {@code column}, or under the whole line
     * (from its first non-blank character) when {@code column} is negative. A zero length
     * underlines one character cell, e.g. for "';' expected" at the end of a line.
     *
     * @param severity the severity
     * @param message  the message shown as tooltip
     * @param color    custom colour, or {@code null} for the severity's default
     * @param column   zero-based start column (character index in the line), or -1 for the whole line
     * @param length   number of characters to underline (ignored for the whole line)
     */
    public record Marker(MarkerSeverity severity, String message, Color color, int column, int length) {

        /**
         * Validates the components.
         */
        public Marker {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(message, "message");
            if (column < 0) {
                column = -1;
                length = 0;
            }
            length = Math.max(0, length);
        }

        /**
         * Creates a marker that underlines the whole line.
         *
         * @param severity the severity
         * @param message  the message shown as tooltip
         * @param color    custom colour, or {@code null} for the severity's default
         */
        public Marker(MarkerSeverity severity, String message, Color color) {
            this(severity, message, color, -1, 0);
        }

        /**
         * Returns whether the marker covers the whole line rather than a column range.
         *
         * @return {@code true} for whole-line markers
         */
        public boolean wholeLine() {
            return column < 0;
        }

        /**
         * Returns the colour to paint this marker with.
         *
         * @return the custom colour or the severity's default
         */
        public Color effectiveColor() {
            return color != null ? color : severity.color();
        }
    }

    private TreeMap<Integer, List<Marker>> markers = new TreeMap<>();
    private final List<ChangeListener> listeners = new ArrayList<>();
    private Document document;
    private final DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            onEdit(e);
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            onEdit(e);
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // attributes do not move lines
        }
    };

    /** Creates an empty model. */
    public ErrorStripModel() {
    }

    /**
     * Attaches to a document, clearing all markers.
     *
     * @param doc the document, or {@code null} to only detach
     */
    public void install(Document doc) {
        if (document != null) {
            document.removeDocumentListener(documentListener);
        }
        document = doc;
        if (doc != null) {
            doc.addDocumentListener(documentListener);
        }
        clear();
    }

    /** Detaches from the document and removes all listeners. */
    public void dispose() {
        install(null);
        listeners.clear();
    }

    /**
     * Adds a marker to a line.
     *
     * @param line   zero-based line
     * @param marker the marker
     */
    public void add(int line, Marker marker) {
        if (line < 0) {
            throw new IllegalArgumentException("line < 0: " + line);
        }
        Objects.requireNonNull(marker);
        List<Marker> list = new ArrayList<>(markers.getOrDefault(line, List.of()));
        list.add(marker);
        markers.put(line, List.copyOf(list));
        fire();
    }

    /**
     * Removes all markers of a line.
     *
     * @param line zero-based line
     * @return {@code true} if the line had markers
     */
    public boolean removeLine(int line) {
        boolean removed = markers.remove(line) != null;
        if (removed) {
            fire();
        }
        return removed;
    }

    /** Removes all markers. */
    public void clear() {
        if (!markers.isEmpty()) {
            markers = new TreeMap<>();
            fire();
        }
    }

    /**
     * Replaces all markers at once (one change notification).
     *
     * @param byLine markers by zero-based line
     */
    public void setAll(Map<Integer, List<Marker>> byLine) {
        TreeMap<Integer, List<Marker>> out = new TreeMap<>();
        for (Map.Entry<Integer, List<Marker>> e : byLine.entrySet()) {
            if (e.getKey() >= 0 && !e.getValue().isEmpty()) {
                out.put(e.getKey(), List.copyOf(e.getValue()));
            }
        }
        if (!out.equals(markers)) {
            markers = out;
            fire();
        }
    }

    /**
     * Returns the markers of a line.
     *
     * @param line zero-based line
     * @return the markers (possibly empty, unmodifiable)
     */
    public List<Marker> getMarkers(int line) {
        return markers.getOrDefault(line, List.of());
    }

    /**
     * Returns an unmodifiable view of all markers by zero-based line, in line order.
     *
     * @return the markers
     */
    public Map<Integer, List<Marker>> asMap() {
        return Collections.unmodifiableMap(markers);
    }

    /**
     * Returns whether there are no markers.
     *
     * @return {@code true} if empty
     */
    public boolean isEmpty() {
        return markers.isEmpty();
    }

    /**
     * Counts markers per severity.
     *
     * @return the count for every severity (zero included)
     */
    public Map<MarkerSeverity, Integer> counts() {
        EnumMap<MarkerSeverity, Integer> out = new EnumMap<>(MarkerSeverity.class);
        for (MarkerSeverity s : MarkerSeverity.values()) {
            out.put(s, 0);
        }
        for (List<Marker> list : markers.values()) {
            for (Marker m : list) {
                out.merge(m.severity(), 1, Integer::sum);
            }
        }
        return out;
    }

    /**
     * Returns the highest severity present.
     *
     * @return the maximum severity, or {@code null} if there are no markers
     */
    public MarkerSeverity maxSeverity() {
        MarkerSeverity max = null;
        for (List<Marker> list : markers.values()) {
            for (Marker m : list) {
                if (max == null || m.severity().compareTo(max) > 0) {
                    max = m.severity();
                }
            }
        }
        return max;
    }

    /**
     * Finds the next line (wrapping around) after or before {@code fromLine} that has a marker
     * of at least the given severity.
     *
     * @param fromLine    zero-based start line (excluded)
     * @param forward     search direction
     * @param minSeverity minimum severity to consider
     * @return the zero-based line, or -1 if there is none
     */
    public int nextLine(int fromLine, boolean forward, MarkerSeverity minSeverity) {
        List<Integer> lines = new ArrayList<>();
        for (Map.Entry<Integer, List<Marker>> e : markers.entrySet()) {
            for (Marker m : e.getValue()) {
                if (m.severity().compareTo(minSeverity) >= 0) {
                    lines.add(e.getKey());
                    break;
                }
            }
        }
        if (lines.isEmpty()) {
            return -1;
        }
        if (forward) {
            for (int l : lines) {
                if (l > fromLine) {
                    return l;
                }
            }
            return lines.get(0);
        }
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i) < fromLine) {
                return lines.get(i);
            }
        }
        return lines.get(lines.size() - 1);
    }

    /**
     * Adds a listener notified whenever markers are added, removed or moved.
     *
     * @param l the listener
     */
    public void addChangeListener(ChangeListener l) {
        listeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a change listener.
     *
     * @param l the listener
     */
    public void removeChangeListener(ChangeListener l) {
        listeners.remove(l);
    }

    private void onEdit(DocumentEvent e) {
        TreeMap<Integer, List<Marker>> out = LineShift.apply(markers, e);
        if (out == markers && !markers.isEmpty()) {
            out = shiftColumns(e);
        }
        if (out != markers && !out.equals(markers)) {
            markers = out;
            fire();
        }
    }

    /**
     * Keeps column ranges on the edited text when typing or deleting inside one line: ranges
     * after the edit move, ranges containing it grow or shrink.
     */
    private TreeMap<Integer, List<Marker>> shiftColumns(DocumentEvent e) {
        javax.swing.text.Element root = e.getDocument().getDefaultRootElement();
        int line = root.getElementIndex(e.getOffset());
        List<Marker> list = markers.get(line);
        if (list == null) {
            return markers;
        }
        int col = e.getOffset() - root.getElement(line).getStartOffset();
        int len = e.getLength();
        boolean insert = e.getType() == DocumentEvent.EventType.INSERT;
        List<Marker> moved = new ArrayList<>(list.size());
        boolean changed = false;
        for (Marker m : list) {
            if (m.wholeLine()) {
                moved.add(m);
                continue;
            }
            int s = m.column();
            int end = m.column() + m.length();
            int ns;
            int ne;
            if (insert) {
                ns = s >= col ? s + len : s;
                ne = end > col ? end + len : end;
            } else {
                ns = mapRemoved(s, col, len);
                ne = mapRemoved(end, col, len);
            }
            if (ns != s || ne != end) {
                changed = true;
                moved.add(new Marker(m.severity(), m.message(), m.color(), ns, Math.max(0, ne - ns)));
            } else {
                moved.add(m);
            }
        }
        if (!changed) {
            return markers;
        }
        TreeMap<Integer, List<Marker>> out = new TreeMap<>(markers);
        out.put(line, List.copyOf(moved));
        return out;
    }

    private static int mapRemoved(int p, int from, int len) {
        if (p <= from) {
            return p;
        }
        return p >= from + len ? p - len : from;
    }

    private void fire() {
        ChangeEvent ev = new ChangeEvent(this);
        for (ChangeListener l : List.copyOf(listeners)) {
            l.stateChanged(ev);
        }
    }
}
