package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Element;
import javax.swing.text.Position;

/**
 * Code-folding state for a document: the foldable regions (computed from curly braces) and
 * which of them are collapsed.
 *
 * <p>A collapsed region hides the lines after its first line up to and including its last
 * line. Collapsed regions are anchored with {@link Position}s, so they follow edits. The model
 * also maps between document line indexes and <em>visible</em> row indexes.</p>
 *
 * <p>All methods must be called on the Event Dispatch Thread.</p>
 */
public final class FoldModel {

    /**
     * A foldable region.
     *
     * @param startLine line containing the opening brace
     * @param endLine   line containing the closing brace ({@code > startLine})
     */
    public record FoldRegion(int startLine, int endLine) {
    }

    private static final class Collapsed {
        final Position start;
        Position end;

        Collapsed(Position start, Position end) {
            this.start = start;
            this.end = end;
        }
    }

    private Document document;
    private List<FoldRegion> regions = Collections.emptyList();
    private int[] regionStarts = new int[0];
    private final List<Collapsed> collapsed = new ArrayList<>();
    private int[] hiddenFrom = new int[0];
    private int[] hiddenTo = new int[0];
    private int[] hiddenBefore = new int[0];
    private int totalHidden;
    private long hiddenModCount;
    private final List<ChangeListener> listeners = new ArrayList<>();
    private final DocumentListener documentListener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            if (!collapsed.isEmpty()) {
                recomputeHidden(false);
            }
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            if (!collapsed.isEmpty()) {
                recomputeHidden(false);
            }
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // no structural change
        }
    };

    /** Creates an empty fold model. */
    public FoldModel() {
    }

    /**
     * Attaches the model to a document, clearing all folds.
     *
     * @param doc the document
     */
    public void install(Document doc) {
        uninstall();
        document = Objects.requireNonNull(doc);
        document.addDocumentListener(documentListener);
        regions = Collections.emptyList();
        regionStarts = new int[0];
        collapsed.clear();
        recomputeHidden(true);
    }

    /** Detaches from the document. */
    public void uninstall() {
        if (document != null) {
            document.removeDocumentListener(documentListener);
            document = null;
        }
    }

    /** Detaches and removes all listeners. */
    public void dispose() {
        uninstall();
        listeners.clear();
    }

    /**
     * Adds a listener notified when folds are collapsed, expanded or recomputed.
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

    /**
     * Computes brace-based fold regions from per-line brace sequences.
     *
     * @param lineCount number of lines
     * @param braces    returns the braces of a line, or {@code null} if unknown
     * @return regions sorted by start line, at most one per start line (the outermost)
     */
    public static List<FoldRegion> computeRegions(int lineCount, IntFunction<char[]> braces) {
        List<FoldRegion> out = new ArrayList<>();
        int[] stack = new int[64];
        int sp = 0;
        for (int line = 0; line < lineCount; line++) {
            char[] b = braces.apply(line);
            if (b == null) {
                break;
            }
            for (char c : b) {
                if (c == '{') {
                    if (sp == stack.length) {
                        stack = Arrays.copyOf(stack, sp * 2);
                    }
                    stack[sp++] = line;
                } else if (sp > 0) {
                    int start = stack[--sp];
                    if (line > start) {
                        out.add(new FoldRegion(start, line));
                    }
                }
            }
        }
        out.sort((a, b) -> a.startLine() != b.startLine()
                ? Integer.compare(a.startLine(), b.startLine())
                : Integer.compare(b.endLine(), a.endLine()));
        List<FoldRegion> unique = new ArrayList<>(out.size());
        int lastStart = -1;
        for (FoldRegion r : out) {
            if (r.startLine() != lastStart) {
                unique.add(r);
                lastStart = r.startLine();
            }
        }
        return unique;
    }

    /**
     * Replaces the foldable regions. Collapsed folds whose start line still begins a region
     * stay collapsed (their extent is updated); others are expanded.
     *
     * @param newRegions regions sorted by start line, one per start line
     */
    public void setRegions(List<FoldRegion> newRegions) {
        regions = List.copyOf(newRegions);
        regionStarts = new int[regions.size()];
        for (int i = 0; i < regionStarts.length; i++) {
            regionStarts[i] = regions.get(i).startLine();
        }
        if (document != null) {
            Element root = document.getDefaultRootElement();
            collapsed.removeIf(c -> {
                FoldRegion r = regionAt(root.getElementIndex(c.start.getOffset()));
                if (r == null) {
                    return true;
                }
                Position end = positionOfLine(r.endLine());
                if (end == null) {
                    return true;
                }
                c.end = end;
                return false;
            });
        }
        recomputeHidden(true);
    }

    /**
     * Returns all foldable regions.
     *
     * @return the regions sorted by start line
     */
    public List<FoldRegion> getRegions() {
        return regions;
    }

    /**
     * Returns the region starting at a line.
     *
     * @param line the line
     * @return the region, or {@code null}
     */
    public FoldRegion regionAt(int line) {
        int idx = Arrays.binarySearch(regionStarts, line);
        return idx >= 0 ? regions.get(idx) : null;
    }

    /**
     * Returns whether the fold starting at a line is collapsed.
     *
     * @param line the start line
     * @return {@code true} if collapsed
     */
    public boolean isCollapsed(int line) {
        if (document == null) {
            return false;
        }
        Element root = document.getDefaultRootElement();
        for (Collapsed c : collapsed) {
            if (root.getElementIndex(c.start.getOffset()) == line) {
                return true;
            }
        }
        return false;
    }

    /**
     * Toggles the fold that starts at a line.
     *
     * @param line the start line
     * @return {@code true} if a region exists at that line
     */
    public boolean toggle(int line) {
        if (isCollapsed(line)) {
            expand(line);
            return true;
        }
        return collapse(line);
    }

    /**
     * Collapses the fold starting at a line.
     *
     * @param line the start line
     * @return {@code true} if a region exists at that line
     */
    public boolean collapse(int line) {
        FoldRegion r = regionAt(line);
        if (r == null || document == null) {
            return false;
        }
        if (lastHiddenLine(r.endLine()) <= r.startLine()) {
            return false; // nothing between the braces to hide
        }
        if (!isCollapsed(line)) {
            Position s = positionOfLine(r.startLine());
            Position e = positionOfLine(r.endLine());
            if (s == null || e == null) {
                return false;
            }
            collapsed.add(new Collapsed(s, e));
            recomputeHidden(true);
        }
        return true;
    }

    /**
     * Expands the fold starting at a line.
     *
     * @param line the start line
     */
    public void expand(int line) {
        if (document == null) {
            return;
        }
        Element root = document.getDefaultRootElement();
        if (collapsed.removeIf(c -> root.getElementIndex(c.start.getOffset()) == line)) {
            recomputeHidden(true);
        }
    }

    /**
     * Expands every collapsed fold that hides the given line.
     *
     * @param line a document line
     * @return {@code true} if anything was expanded
     */
    public boolean expandToReveal(int line) {
        if (document == null || !isHidden(line)) {
            return false;
        }
        Element root = document.getDefaultRootElement();
        boolean changed = collapsed.removeIf(c -> {
            int s = root.getElementIndex(c.start.getOffset());
            int e = root.getElementIndex(c.end.getOffset());
            return line > s && line <= e;
        });
        if (changed) {
            recomputeHidden(true);
        }
        return changed;
    }

    /** Expands all folds. */
    public void expandAll() {
        if (!collapsed.isEmpty()) {
            collapsed.clear();
            recomputeHidden(true);
        }
    }

    /** Collapses all foldable regions. */
    public void collapseAll() {
        if (document == null) {
            return;
        }
        collapsed.clear();
        for (FoldRegion r : regions) {
            Position s = positionOfLine(r.startLine());
            Position e = positionOfLine(r.endLine());
            if (s != null && e != null && lastHiddenLine(r.endLine()) > r.startLine()) {
                collapsed.add(new Collapsed(s, e));
            }
        }
        recomputeHidden(true);
    }

    /**
     * Returns whether a line is hidden inside a collapsed fold.
     *
     * @param line the document line
     * @return {@code true} if hidden
     */
    public boolean isHidden(int line) {
        if (totalHidden == 0) {
            return false;
        }
        int i = intervalIndex(line);
        return i >= 0 && line <= hiddenTo[i];
    }

    /**
     * Converts a document line to a visible row index. Hidden lines map to the row of the
     * fold line that hides them.
     *
     * @param line the document line
     * @return the visible row
     */
    public int lineToRow(int line) {
        if (totalHidden == 0) {
            return line;
        }
        int i = intervalIndex(line);
        if (i < 0) {
            return line;
        }
        if (line <= hiddenTo[i]) {
            return hiddenFrom[i] - 1 - hiddenBefore[i];
        }
        return line - hiddenBefore[i] - (hiddenTo[i] - hiddenFrom[i] + 1);
    }

    /**
     * Converts a visible row index to a document line.
     *
     * @param row the visible row
     * @return the document line
     */
    public int rowToLine(int row) {
        if (totalHidden == 0) {
            return row;
        }
        int lo = 0;
        int hi = hiddenFrom.length - 1;
        int line = row;
        // find the number of hidden lines located before the resulting line
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int rowOfIntervalStart = hiddenFrom[mid] - hiddenBefore[mid];
            if (rowOfIntervalStart <= row) {
                line = row + hiddenBefore[mid] + (hiddenTo[mid] - hiddenFrom[mid] + 1);
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return line;
    }

    /**
     * Returns the number of visible rows for a document with the given line count.
     *
     * @param lineCount document line count
     * @return visible rows
     */
    public int visibleRowCount(int lineCount) {
        return Math.max(1, lineCount - totalHidden);
    }

    /**
     * Returns the last line hidden by the fold starting at {@code line}, if collapsed.
     *
     * @param line the fold start line
     * @return the last hidden line, or -1
     */
    public int collapsedEndLine(int line) {
        if (totalHidden == 0) {
            return -1;
        }
        int i = Arrays.binarySearch(hiddenFrom, line + 1);
        return i >= 0 ? hiddenTo[i] : -1;
    }

    /**
     * Returns a counter that changes whenever the set of hidden lines changes, so views
     * can tell layout-affecting changes from marker-only changes.
     *
     * @return the modification counter
     */
    public long getHiddenModCount() {
        return hiddenModCount;
    }

    /**
     * Returns whether collapsing the fold that starts at {@code line} also hides its closing
     * line. That is the case when the closing line holds nothing but the closing brace (plus
     * {@code ; ) , ]} or a line comment); a closing line with more code, such as
     * <code>&#125; else &#123;</code>, <code>&#125; catch (E e) &#123;</code> or
     * <code>return x; &#125;</code>, stays visible so that code and any fold starting there
     * remain reachable.
     *
     * @param line a fold start line
     * @return {@code true} if the closing line is hidden when collapsed (also when there is no
     *         fold at that line)
     */
    public boolean hidesClosingLine(int line) {
        FoldRegion r = regionAt(line);
        return r == null || isBareClosingLine(r.endLine());
    }

    /** Matches a line that is only a closing brace, optionally followed by ; ) , ] and a comment. */
    private static final java.util.regex.Pattern BARE_CLOSING =
            java.util.regex.Pattern.compile("\\}[\\s;),\\]]*(//.*)?");

    private boolean isBareClosingLine(int line) {
        if (document == null) {
            return true;
        }
        Element root = document.getDefaultRootElement();
        if (line < 0 || line >= root.getElementCount()) {
            return true;
        }
        Element el = root.getElement(line);
        int start = el.getStartOffset();
        int end = Math.min(el.getEndOffset() - 1, document.getLength());
        try {
            return BARE_CLOSING.matcher(document.getText(start, end - start).strip()).matches();
        } catch (BadLocationException e) {
            return true;
        }
    }

    /** The last line a collapsed fold ending at {@code endLine} hides. */
    private int lastHiddenLine(int endLine) {
        return isBareClosingLine(endLine) ? endLine : endLine - 1;
    }

    // ------------------------------------------------------------------ internals

    private int intervalIndex(int line) {
        int lo = 0;
        int hi = hiddenFrom.length - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (hiddenFrom[mid] <= line) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }

    private Position positionOfLine(int line) {
        Element root = document.getDefaultRootElement();
        if (line < 0 || line >= root.getElementCount()) {
            return null;
        }
        try {
            return document.createPosition(root.getElement(line).getStartOffset());
        } catch (BadLocationException e) {
            return null;
        }
    }

    private void recomputeHidden(boolean notify) {
        List<int[]> ranges = new ArrayList<>();
        if (document != null) {
            Element root = document.getDefaultRootElement();
            // a fold that no longer hides anything (e.g. its body was deleted) is expanded
            collapsed.removeIf(c -> lastHiddenLine(root.getElementIndex(c.end.getOffset()))
                    <= root.getElementIndex(c.start.getOffset()));
            for (Collapsed c : collapsed) {
                int s = root.getElementIndex(c.start.getOffset());
                int e = lastHiddenLine(root.getElementIndex(c.end.getOffset()));
                ranges.add(new int[] {s + 1, e});
            }
        }
        ranges.sort((a, b) -> Integer.compare(a[0], b[0]));
        List<int[]> merged = new ArrayList<>();
        for (int[] r : ranges) {
            if (!merged.isEmpty() && r[0] <= merged.get(merged.size() - 1)[1] + 1) {
                int[] last = merged.get(merged.size() - 1);
                last[1] = Math.max(last[1], r[1]);
            } else {
                merged.add(new int[] {r[0], r[1]});
            }
        }
        int n = merged.size();
        int[] from = new int[n];
        int[] to = new int[n];
        int[] before = new int[n];
        int acc = 0;
        for (int i = 0; i < n; i++) {
            from[i] = merged.get(i)[0];
            to[i] = merged.get(i)[1];
            before[i] = acc;
            acc += to[i] - from[i] + 1;
        }
        if (!Arrays.equals(from, hiddenFrom) || !Arrays.equals(to, hiddenTo)) {
            hiddenModCount++;
        }
        hiddenFrom = from;
        hiddenTo = to;
        hiddenBefore = before;
        totalHidden = acc;
        if (notify) {
            ChangeEvent ev = new ChangeEvent(this);
            for (ChangeListener l : List.copyOf(listeners)) {
                l.stateChanged(ev);
            }
        }
    }
}
