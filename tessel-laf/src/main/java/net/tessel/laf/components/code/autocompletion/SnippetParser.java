package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses snippet syntax into plain text plus placeholder ranges. No Swing dependency.
 *
 * <ul>
 *   <li>{@code $1}, {@code $2}, ...: tab stops, visited in ascending order;</li>
 *   <li>{@code ${1:default}}: a tab stop with default text (may contain nested placeholders);</li>
 *   <li>{@code ${1|one,two,three|}}: a choice; the first choice is the default;</li>
 *   <li>{@code $0}: the final caret position (end of the snippet if absent);</li>
 *   <li>the same number used several times: linked placeholders, edited together; a bare
 *       {@code $1} shows the default text of {@code ${1:...}};</li>
 *   <li>{@code \$}, {@code \}}, {@code \\}, {@code \,} and {@code \|}: literal characters.</li>
 * </ul>
 *
 * <p>While rendering, each line break is followed by the indentation of the line the snippet
 * is inserted on, and each tab character becomes one indentation unit, so snippets adopt the
 * surrounding indentation and the editor's tab settings.</p>
 */
public final class SnippetParser {

    /**
     * A placeholder occurrence in the rendered text.
     *
     * @param index   tab-stop number (0 = final caret)
     * @param start   start offset in the rendered text
     * @param end     end offset in the rendered text
     * @param choices choices for a choice placeholder, otherwise empty
     */
    public record Placeholder(int index, int start, int end, List<String> choices) {

        /**
         * Copies the choices.
         */
        public Placeholder {
            choices = List.copyOf(choices);
        }
    }

    /**
     * A parsed snippet.
     *
     * @param text         the text to insert
     * @param placeholders all placeholder occurrences; always contains exactly one index 0
     */
    public record ParsedSnippet(String text, List<Placeholder> placeholders) {

        /**
         * Copies the placeholder list.
         */
        public ParsedSnippet {
            placeholders = List.copyOf(placeholders);
        }

        /**
         * Returns whether the snippet has tab stops besides the final caret.
         *
         * @return {@code true} if there is something to navigate
         */
        public boolean hasTabStops() {
            return placeholders.stream().anyMatch(p -> p.index() != 0);
        }
    }

    private sealed interface Node permits Text, Field {
    }

    private record Text(String value) implements Node {
    }

    private record Field(int index, List<Node> children, List<String> choices, boolean hasDefault) implements Node {
    }

    private final String src;
    private int pos;

    private SnippetParser(String src) {
        this.src = src;
    }

    /**
     * Parses a snippet without re-indenting (tabs and line breaks kept as they are).
     *
     * @param snippet snippet source
     * @return the parsed snippet
     */
    public static ParsedSnippet parse(String snippet) {
        return parse(snippet, "", "\t");
    }

    /**
     * Parses a snippet and adapts it to the insertion point.
     *
     * @param snippet    snippet source
     * @param lineIndent indentation of the line the snippet is inserted on (added after each
     *                   line break)
     * @param indentUnit replacement for each tab character
     * @return the parsed snippet
     */
    public static ParsedSnippet parse(String snippet, String lineIndent, String indentUnit) {
        SnippetParser p = new SnippetParser(snippet);
        List<Node> nodes = p.parseNodes(false);
        Map<Integer, List<Node>> defaults = new HashMap<>();
        collectDefaults(nodes, defaults);
        StringBuilder out = new StringBuilder();
        List<Placeholder> placeholders = new ArrayList<>();
        render(nodes, defaults, lineIndent, indentUnit, out, placeholders, 0);
        if (placeholders.stream().noneMatch(ph -> ph.index() == 0)) {
            placeholders.add(new Placeholder(0, out.length(), out.length(), List.of()));
        } else {
            // keep only the first $0
            boolean seen = false;
            List<Placeholder> unique = new ArrayList<>();
            for (Placeholder ph : placeholders) {
                if (ph.index() == 0) {
                    if (seen) {
                        continue;
                    }
                    seen = true;
                }
                unique.add(ph);
            }
            placeholders = unique;
        }
        return new ParsedSnippet(out.toString(), placeholders);
    }

    private static void collectDefaults(List<Node> nodes, Map<Integer, List<Node>> defaults) {
        for (Node n : nodes) {
            if (n instanceof Field f) {
                if (f.hasDefault() && !defaults.containsKey(f.index())) {
                    defaults.put(f.index(), f.children());
                } else if (!f.choices().isEmpty() && !defaults.containsKey(f.index())) {
                    defaults.put(f.index(), List.of(new Text(f.choices().get(0))));
                }
                collectDefaults(f.children(), defaults);
            }
        }
    }

    private static void render(List<Node> nodes, Map<Integer, List<Node>> defaults, String lineIndent, String unit,
                               StringBuilder out, List<Placeholder> placeholders, int depth) {
        for (Node n : nodes) {
            if (n instanceof Text t) {
                for (int i = 0; i < t.value().length(); i++) {
                    char c = t.value().charAt(i);
                    if (c == '\n') {
                        out.append('\n').append(lineIndent);
                    } else if (c == '\t') {
                        out.append(unit);
                    } else {
                        out.append(c);
                    }
                }
            } else if (n instanceof Field f) {
                int start = out.length();
                List<Node> body = f.hasDefault() ? f.children()
                        : !f.choices().isEmpty() ? List.of(new Text(f.choices().get(0)))
                        : defaults.getOrDefault(f.index(), List.of());
                if (depth < 8) {
                    render(body, defaults, lineIndent, unit, out, placeholders, depth + 1);
                }
                placeholders.add(new Placeholder(f.index(), start, out.length(), f.choices()));
            }
        }
    }

    /** Parses until the end of the source, or until an unescaped '}' when {@code inField}. */
    private List<Node> parseNodes(boolean inField) {
        List<Node> nodes = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == '\\' && pos + 1 < src.length() && "$}\\,|".indexOf(src.charAt(pos + 1)) >= 0) {
                text.append(src.charAt(pos + 1));
                pos += 2;
            } else if (inField && c == '}') {
                break;
            } else if (c == '$' && pos + 1 < src.length() && Character.isDigit(src.charAt(pos + 1))) {
                flush(text, nodes);
                pos++;
                nodes.add(new Field(readInt(), List.of(), List.of(), false));
            } else if (c == '$' && pos + 2 < src.length() && src.charAt(pos + 1) == '{'
                    && Character.isDigit(src.charAt(pos + 2))) {
                flush(text, nodes);
                pos += 2;
                nodes.add(parseBraced());
            } else {
                text.append(c);
                pos++;
            }
        }
        flush(text, nodes);
        return nodes;
    }

    private Field parseBraced() {
        int index = readInt();
        if (pos < src.length() && src.charAt(pos) == ':') {
            pos++;
            List<Node> children = parseNodes(true);
            expect('}');
            return new Field(index, children, List.of(), true);
        }
        if (pos < src.length() && src.charAt(pos) == '|') {
            pos++;
            List<String> choices = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == '\\' && pos + 1 < src.length()) {
                    cur.append(src.charAt(pos + 1));
                    pos += 2;
                } else if (c == ',') {
                    choices.add(cur.toString());
                    cur.setLength(0);
                    pos++;
                } else if (c == '|' && pos + 1 < src.length() && src.charAt(pos + 1) == '}') {
                    choices.add(cur.toString());
                    pos += 2;
                    return new Field(index, List.of(), choices, false);
                } else {
                    cur.append(c);
                    pos++;
                }
            }
            choices.add(cur.toString());
            return new Field(index, List.of(), choices, false);
        }
        expect('}');
        return new Field(index, List.of(), List.of(), false);
    }

    private void expect(char c) {
        if (pos < src.length() && src.charAt(pos) == c) {
            pos++;
        }
    }

    private int readInt() {
        int v = 0;
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
            v = v * 10 + (src.charAt(pos) - '0');
            pos++;
        }
        return v;
    }

    private static void flush(StringBuilder text, List<Node> nodes) {
        if (text.length() > 0) {
            nodes.add(new Text(text.toString()));
            text.setLength(0);
        }
    }
}
