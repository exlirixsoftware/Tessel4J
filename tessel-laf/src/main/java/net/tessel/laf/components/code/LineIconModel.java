package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import javax.swing.Icon;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;

/**
 * Icons attached to document lines (breakpoints, error markers, bookmarks, ...), shown in the
 * {@link LineNumberGutter}'s icon column. There is at most one icon per line.
 *
 * <p>Icons follow edits: inserting or removing lines above an icon moves it with its line;
 * pressing Enter at the very start of a line moves the icon down with the line's content;
 * an icon whose whole line is deleted is removed. Undoing a deletion does not bring the icon
 * back.</p>
 *
 * <p>Line numbers in this class are zero-based. Must be used on the Event Dispatch Thread.</p>
 */
public final class LineIconModel {

    /**
     * An icon with an optional tooltip.
     *
     * @param icon    the icon (scaled to the line height when painted)
     * @param tooltip tooltip text, or {@code null}
     */
    public record LineIcon(Icon icon, String tooltip) {

        /**
         * Validates the icon.
         */
        public LineIcon {
            Objects.requireNonNull(icon, "icon");
        }
    }

    private TreeMap<Integer, LineIcon> icons = new TreeMap<>();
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
    public LineIconModel() {
    }

    /**
     * Attaches to a document, clearing all icons.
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
        if (!icons.isEmpty()) {
            icons.clear();
            fire();
        }
    }

    /** Detaches from the document and removes all listeners. */
    public void dispose() {
        install(null);
        listeners.clear();
    }

    /**
     * Sets (or replaces) the icon of a line.
     *
     * @param line    zero-based line
     * @param icon    the icon
     * @param tooltip tooltip text, or {@code null}
     */
    public void setIcon(int line, Icon icon, String tooltip) {
        if (line < 0) {
            throw new IllegalArgumentException("line < 0: " + line);
        }
        icons.put(line, new LineIcon(icon, tooltip));
        fire();
    }

    /**
     * Removes the icon of a line.
     *
     * @param line zero-based line
     * @return {@code true} if the line had an icon
     */
    public boolean removeIcon(int line) {
        boolean removed = icons.remove(line) != null;
        if (removed) {
            fire();
        }
        return removed;
    }

    /** Removes all icons. */
    public void clear() {
        if (!icons.isEmpty()) {
            icons.clear();
            fire();
        }
    }

    /**
     * Returns the icon of a line.
     *
     * @param line zero-based line
     * @return the icon, or {@code null}
     */
    public LineIcon getIcon(int line) {
        return icons.get(line);
    }

    /**
     * Returns the lines that have icons.
     *
     * @return zero-based line numbers in ascending order (a snapshot)
     */
    public List<Integer> getLines() {
        return List.copyOf(icons.keySet());
    }

    /**
     * Returns whether there are no icons.
     *
     * @return {@code true} if empty
     */
    public boolean isEmpty() {
        return icons.isEmpty();
    }

    /**
     * Adds a listener notified whenever icons are added, removed or moved.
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

    // ------------------------------------------------------------------ edit tracking

    /**
     * Adjusts icons after {@code count} line breaks were inserted into line {@code line}.
     *
     * @param line        the line the text was inserted into
     * @param count       number of line breaks inserted (&gt; 0)
     * @param atLineStart whether the insertion happened at the very start of {@code line}
     *                    (then that line's own icon moves down with its content)
     */
    void linesInserted(int line, int count, boolean atLineStart) {
        replace(LineShift.afterInsert(icons, line, count, atLineStart));
    }

    /**
     * Adjusts icons after {@code count} line breaks were removed starting in line {@code line}.
     *
     * @param line          the line in which the removed range starts
     * @param count         number of line breaks removed (&gt; 0)
     * @param fromLineStart whether the removed range started at the very start of {@code line}
     *                      (then {@code line} itself was deleted entirely)
     */
    void linesRemoved(int line, int count, boolean fromLineStart) {
        replace(LineShift.afterRemove(icons, line, count, fromLineStart));
    }

    private void replace(TreeMap<Integer, LineIcon> out) {
        if (out != icons && !out.equals(icons)) {
            icons = out;
            fire();
        }
    }

    private void onEdit(DocumentEvent e) {
        replace(LineShift.apply(icons, e));
    }

    private void fire() {
        ChangeEvent ev = new ChangeEvent(this);
        for (ChangeListener l : List.copyOf(listeners)) {
            l.stateChanged(ev);
        }
    }

    /**
     * Returns an unmodifiable view of the icons by zero-based line (for painting).
     *
     * @return the icons
     */
    public Map<Integer, LineIcon> asMap() {
        return Collections.unmodifiableMap(icons);
    }
}
