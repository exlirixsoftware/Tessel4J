package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Element;

/**
 * Words (identifiers of two or more characters) from the current document and, optionally,
 * from other open editors. Works in every language and inside strings and comments.
 *
 * <p>The index is maintained incrementally: on each edit only the changed lines are re-scanned
 * and their words added to or removed from a concurrent count map, which background threads
 * read. The word being typed is excluded unless it also occurs elsewhere.</p>
 */
public final class DocumentWordProvider implements CompletionProvider {

    private static final int MAX_WITHOUT_PREFIX = 400;

    private final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private final List<String[]> lineWords = new ArrayList<>();
    private Document document;
    private volatile Supplier<Collection<DocumentWordProvider>> others = List::of;
    private final DocumentListener listener = new DocumentListener() {
        @Override
        public void insertUpdate(DocumentEvent e) {
            update(e);
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            update(e);
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // attributes do not change words
        }
    };

    /** Creates a provider; call {@link #attach(Document)} to index a document. */
    public DocumentWordProvider() {
    }

    @Override
    public String id() {
        return "document-words";
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return true;
    }

    @Override
    public boolean activeInStringsAndComments() {
        return true;
    }

    /**
     * Sets where to find the word indexes of other open editors (they are included in the
     * proposals). Default: none.
     *
     * @param supplier supplies the other providers; called on a background thread
     */
    public void setOtherSources(Supplier<Collection<DocumentWordProvider>> supplier) {
        others = supplier == null ? List::of : supplier;
    }

    /**
     * Indexes a document and follows its edits (detaching from the previous one). Call on the
     * EDT.
     *
     * @param doc the document, or {@code null} to detach
     */
    public void attach(Document doc) {
        if (document != null) {
            document.removeDocumentListener(listener);
        }
        document = doc;
        counts.clear();
        lineWords.clear();
        if (doc != null) {
            doc.addDocumentListener(listener);
            Element root = doc.getDefaultRootElement();
            for (int i = 0; i < root.getElementCount(); i++) {
                String[] w = wordsOf(lineText(root.getElement(i)));
                lineWords.add(w);
                add(w, 1);
            }
        }
    }

    /**
     * Returns the number of distinct indexed words of this document.
     *
     * @return the count
     */
    public int size() {
        return counts.size();
    }

    /**
     * Returns the occurrence count of a word in this document.
     *
     * @param word the word
     * @return how often it occurs
     */
    public int count(String word) {
        return counts.getOrDefault(word, 0);
    }

    Set<String> words() {
        return counts.keySet();
    }

    private String lineText(Element el) {
        int s = el.getStartOffset();
        int e = Math.min(el.getEndOffset(), document.getLength());
        try {
            return document.getText(s, Math.max(0, e - s));
        } catch (BadLocationException ex) {
            return "";
        }
    }

    private void update(DocumentEvent e) {
        Element root = document.getDefaultRootElement();
        DocumentEvent.ElementChange ec = e.getChange(root);
        int first;
        int count;
        if (ec == null) {
            first = root.getElementIndex(e.getOffset());
            count = 1;
            if (first < lineWords.size()) {
                add(lineWords.get(first), -1);
                lineWords.set(first, new String[0]);
            }
        } else {
            first = ec.getIndex();
            int removed = ec.getChildrenRemoved().length;
            for (int i = 0; i < removed && first < lineWords.size(); i++) {
                add(lineWords.remove(first), -1);
            }
            count = ec.getChildrenAdded().length;
            for (int i = 0; i < count; i++) {
                lineWords.add(Math.min(first + i, lineWords.size()), new String[0]);
            }
        }
        for (int i = first; i < first + count && i < root.getElementCount() && i < lineWords.size(); i++) {
            String[] w = wordsOf(lineText(root.getElement(i)));
            lineWords.set(i, w);
            add(w, 1);
        }
        if (lineWords.size() != root.getElementCount()) {
            attach(document); // resynchronise after an unexpected event shape
        }
    }

    private void add(String[] words, int delta) {
        for (String w : words) {
            counts.merge(w, delta, (a, b) -> a + b <= 0 ? null : a + b);
        }
    }

    static String[] wordsOf(String line) {
        List<String> out = new ArrayList<>();
        int n = line.length();
        int i = 0;
        while (i < n) {
            if (Character.isJavaIdentifierStart(line.charAt(i))) {
                int s = i;
                while (i < n && Character.isJavaIdentifierPart(line.charAt(i))) {
                    i++;
                }
                if (i - s >= 2) {
                    out.add(line.substring(s, i));
                }
            } else {
                i++;
            }
        }
        return out.toArray(new String[0]);
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        String text = ctx.text();
        int end = ctx.caret();
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) {
            end++;
        }
        String current = text.substring(ctx.prefixStart(), end);
        String prefix = ctx.prefix();
        char first = prefix.isEmpty() ? 0 : Character.toLowerCase(prefix.charAt(0));
        List<CompletionItem> out = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        collect(counts, current, true, first, seen, out, token);
        for (DocumentWordProvider other : others.get()) {
            if (other != this && !token.isCancelled()) {
                collect(other.counts, current, false, first, seen, out, token);
            }
        }
        return CompletableFuture.completedFuture(out);
    }

    private static void collect(Map<String, Integer> counts, String current, boolean own, char first,
                                Set<String> seen, List<CompletionItem> out, CancellationToken token) {
        int added = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (token.isCancelled()) {
                return;
            }
            String w = e.getKey();
            if (own && w.equals(current) && e.getValue() <= 1) {
                continue; // only the word being typed
            }
            if (first != 0 && Character.toLowerCase(w.charAt(0)) != first) {
                continue;
            }
            if (first == 0 && ++added > MAX_WITHOUT_PREFIX) {
                return;
            }
            if (seen.add(w)) {
                out.add(CompletionItem.builder(w, CompletionItem.Kind.TEXT)
                        .detail(own ? "word" : "word (other editor)")
                        .build());
            }
        }
    }

    /**
     * Returns a lower-case key for diagnostics.
     *
     * @return the provider id in lower case
     */
    @Override
    public String toString() {
        return id().toLowerCase(Locale.ROOT) + "[" + counts.size() + " words]";
    }
}
