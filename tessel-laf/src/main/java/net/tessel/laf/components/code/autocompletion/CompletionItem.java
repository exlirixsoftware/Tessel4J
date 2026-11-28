package net.tessel.laf.components.code.autocompletion;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * An immutable completion proposal. Create instances with {@link #builder(String, Kind)}.
 *
 * <p>Only {@link #label()} and {@link #kind()} are required. Defaults: the insert text is the
 * label, the filter text is the label, the replace range is "the identifier at the caret"
 * (start {@code -1}), no documentation, no additional edits, no commit characters.</p>
 */
public final class CompletionItem {

    /** What kind of symbol an item proposes; drives the icon and context ranking. */
    public enum Kind {
        /** A language keyword. */
        KEYWORD,
        /** A class. */
        CLASS,
        /** An interface. */
        INTERFACE,
        /** An enum type. */
        ENUM,
        /** A method. */
        METHOD,
        /** A field or constant. */
        FIELD,
        /** A local variable or parameter. */
        VARIABLE,
        /** A constructor. */
        CONSTRUCTOR,
        /** A package. */
        PACKAGE,
        /** A code template. */
        SNIPPET,
        /** Plain text, e.g. a word from the document. */
        TEXT
    }

    /** How {@link #insertText()} is interpreted. */
    public enum InsertFormat {
        /** Inserted literally. */
        PLAIN,
        /** Parsed by the {@link SnippetParser}: {@code $1}, {@code ${1:default}}, ... */
        SNIPPET
    }

    private final String label;
    private final Kind kind;
    private final String detail;
    private final String insertText;
    private final InsertFormat insertFormat;
    private final int replaceStart;
    private final int replaceEnd;
    private final String filterText;
    private final String sortText;
    private final String documentation;
    private final List<TextEdit> additionalEdits;
    private final String importClass;
    private final Set<Character> commitCharacters;
    private final boolean deprecated;
    private final Object data;

    private CompletionItem(Builder b) {
        this.label = b.label;
        this.kind = b.kind;
        this.detail = b.detail;
        this.insertText = b.insertText != null ? b.insertText : b.label;
        this.insertFormat = b.insertFormat;
        this.replaceStart = b.replaceStart;
        this.replaceEnd = b.replaceEnd;
        this.filterText = b.filterText != null ? b.filterText : b.label;
        this.sortText = b.sortText;
        this.documentation = b.documentation;
        this.additionalEdits = List.copyOf(b.additionalEdits);
        this.importClass = b.importClass;
        this.commitCharacters = Set.copyOf(b.commitCharacters);
        this.deprecated = b.deprecated;
        this.data = b.data;
    }

    /**
     * Starts building an item.
     *
     * @param label the text shown in the list (also the default insert and filter text)
     * @param kind  the kind
     * @return a builder
     */
    public static Builder builder(String label, Kind kind) {
        return new Builder(label, kind);
    }

    /**
     * Returns a builder initialised with this item's values.
     *
     * @return a builder
     */
    public Builder toBuilder() {
        Builder b = new Builder(label, kind);
        b.detail = detail;
        b.insertText = insertText;
        b.insertFormat = insertFormat;
        b.replaceStart = replaceStart;
        b.replaceEnd = replaceEnd;
        b.filterText = filterText;
        b.sortText = sortText;
        b.documentation = documentation;
        b.additionalEdits = additionalEdits;
        b.importClass = importClass;
        b.commitCharacters = commitCharacters;
        b.deprecated = deprecated;
        b.data = data;
        return b;
    }

    /**
     * Returns the label shown in the list.
     *
     * @return the label shown in the list
     */
    public String label() {
        return label;
    }

    /**
     * Returns the kind.
     *
     * @return the kind
     */
    public Kind kind() {
        return kind;
    }

    /**
     * Returns detail text shown dimmed on the right (signature, type, package), or {@code null}.
     *
     * @return detail text shown dimmed on the right (signature, type, package), or {@code null}
     */
    public String detail() {
        return detail;
    }

    /**
     * Returns the text to insert.
     *
     * @return the text to insert
     */
    public String insertText() {
        return insertText;
    }

    /**
     * Returns how the insert text is interpreted.
     *
     * @return how the insert text is interpreted
     */
    public InsertFormat insertFormat() {
        return insertFormat;
    }

    /**
     * Returns start of the range to replace in snapshot offsets, or -1 for the default range.
     *
     * @return start of the range to replace in snapshot offsets, or -1 for the default range
     *         (the identifier prefix at the caret)
     */
    public int replaceStart() {
        return replaceStart;
    }

    /**
     * Returns end of the range to replace, or -1 for "end of the identifier at the caret".
     *
     * @return end of the range to replace, or -1 for "end of the identifier at the caret"
     */
    public int replaceEnd() {
        return replaceEnd;
    }

    /**
     * Returns the text the prefix is matched against.
     *
     * @return the text the prefix is matched against
     */
    public String filterText() {
        return filterText;
    }

    /**
     * Returns the tie-break sort key, or {@code null} to use the label.
     *
     * @return the tie-break sort key, or {@code null} to use the label
     */
    public String sortText() {
        return sortText;
    }

    /**
     * Returns eagerly known documentation (simple HTML), or {@code null}.
     *
     * @return eagerly known documentation (simple HTML), or {@code null}
     */
    public String documentation() {
        return documentation;
    }

    /**
     * Returns further edits applied together with the item, in snapshot offsets.
     *
     * @return further edits applied together with the item, in snapshot offsets
     */
    public List<TextEdit> additionalEdits() {
        return additionalEdits;
    }

    /**
     * Returns a fully qualified class name to import when the item is accepted (inserted in.
     *
     * @return a fully qualified class name to import when the item is accepted (inserted in
     *         sorted position, skipped if already imported), or {@code null}
     */
    public String importClass() {
        return importClass;
    }

    /**
     * Returns characters that accept the item when typed and are then inserted as well.
     *
     * @return characters that accept the item when typed and are then inserted as well
     */
    public Set<Character> commitCharacters() {
        return commitCharacters;
    }

    /**
     * Returns whether the proposal is deprecated (drawn struck through).
     *
     * @return whether the proposal is deprecated (drawn struck through)
     */
    public boolean deprecated() {
        return deprecated;
    }

    /**
     * Returns provider-specific data, e.g. for resolving documentation later, or {@code null}.
     *
     * @return provider-specific data, e.g. for resolving documentation later, or {@code null}
     */
    public Object data() {
        return data;
    }

    @Override
    public String toString() {
        return kind + ":" + label + (detail != null ? " (" + detail + ")" : "");
    }

    /** Builder for {@link CompletionItem}. */
    public static final class Builder {
        private final String label;
        private final Kind kind;
        private String detail;
        private String insertText;
        private InsertFormat insertFormat = InsertFormat.PLAIN;
        private int replaceStart = -1;
        private int replaceEnd = -1;
        private String filterText;
        private String sortText;
        private String documentation;
        private List<TextEdit> additionalEdits = List.of();
        private String importClass;
        private Set<Character> commitCharacters = Set.of();
        private boolean deprecated;
        private Object data;

        private Builder(String label, Kind kind) {
            this.label = Objects.requireNonNull(label, "label");
            this.kind = Objects.requireNonNull(kind, "kind");
        }

        /**
         * Sets the detail text.
         *
         * @param v detail text
         * @return this builder
         */
        public Builder detail(String v) {
            detail = v;
            return this;
        }

        /**
         * Sets the text to insert (default: the label).
         *
         * @param v text to insert (default: the label)
         * @return this builder
         */
        public Builder insertText(String v) {
            insertText = Objects.requireNonNull(v);
            return this;
        }

        /**
         * Sets a snippet as insert text.
         *
         * @param snippet snippet syntax, see {@link SnippetParser}
         * @return this builder
         */
        public Builder snippet(String snippet) {
            insertText = Objects.requireNonNull(snippet);
            insertFormat = InsertFormat.SNIPPET;
            return this;
        }

        /**
         * Sets the insert format.
         *
         * @param v insert format
         * @return this builder
         */
        public Builder insertFormat(InsertFormat v) {
            insertFormat = Objects.requireNonNull(v);
            return this;
        }

        /**
         * Sets an explicit replace range in snapshot offsets.
         *
         * @param start start offset
         * @param end   end offset
         * @return this builder
         */
        public Builder replaceRange(int start, int end) {
            replaceStart = start;
            replaceEnd = end;
            return this;
        }

        /**
         * Sets the text matched against the typed prefix (default: the label).
         *
         * @param v text matched against the typed prefix (default: the label)
         * @return this builder
         */
        public Builder filterText(String v) {
            filterText = v;
            return this;
        }

        /**
         * Sets the tie-break sort key.
         *
         * @param v tie-break sort key
         * @return this builder
         */
        public Builder sortText(String v) {
            sortText = v;
            return this;
        }

        /**
         * Sets the documentation as simple HTML.
         *
         * @param v documentation as simple HTML
         * @return this builder
         */
        public Builder documentation(String v) {
            documentation = v;
            return this;
        }

        /**
         * Sets the additional edits in snapshot offsets.
         *
         * @param v additional edits in snapshot offsets
         * @return this builder
         */
        public Builder additionalEdits(List<TextEdit> v) {
            additionalEdits = List.copyOf(v);
            return this;
        }

        /**
         * Sets the class to import on acceptance.
         *
         * @param fqcn class to import on acceptance
         * @return this builder
         */
        public Builder importClass(String fqcn) {
            importClass = fqcn;
            return this;
        }

        /**
         * Sets the commit characters.
         *
         * @param v commit characters
         * @return this builder
         */
        public Builder commitCharacters(Set<Character> v) {
            commitCharacters = Set.copyOf(v);
            return this;
        }

        /**
         * Sets the deprecated flag.
         *
         * @param v deprecated flag
         * @return this builder
         */
        public Builder deprecated(boolean v) {
            deprecated = v;
            return this;
        }

        /**
         * Sets the provider data.
         *
         * @param v provider data
         * @return this builder
         */
        public Builder data(Object v) {
            data = v;
            return this;
        }

        /**
         * Builds the item.
         *
         * @return the immutable item
         */
        public CompletionItem build() {
            return new CompletionItem(this);
        }
    }
}
