package net.tessel.laf.components.code.macro;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A recorded sequence of editing steps. A macro is immutable; adjacent typed characters are merged into one
 * {@link MacroStep.Kind#TYPE} step. No Swing dependency, so macros can be built, stored and tested on their own.
 *
 * <p>The text form is line based and easy to edit by hand:</p>
 * <pre>
 * macro Wrap in quotes
 * action caret-begin-line
 * type "
 * action caret-end-line
 * type "
 * </pre>
 * <p>In {@code type} lines {@code \n}, {@code \r}, {@code \t} and {@code \\} are escapes. Blank lines and lines
 * starting with {@code #} are ignored.</p>
 */
public final class Macro {

    private final String name;
    private final List<MacroStep> steps;

    /**
     * Creates a macro.
     *
     * @param name  the name; line breaks are replaced by spaces
     * @param steps the steps; adjacent typed text is merged
     */
    public Macro(String name, List<MacroStep> steps) {
        this.name = Objects.requireNonNull(name, "name").replaceAll("[\\r\\n]+", " ").strip();
        List<MacroStep> merged = new ArrayList<>();
        for (MacroStep s : steps) {
            MacroStep last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (s.kind() == MacroStep.Kind.TYPE && last != null && last.kind() == MacroStep.Kind.TYPE) {
                merged.set(merged.size() - 1, MacroStep.type(last.value() + s.value()));
            } else if (!(s.kind() == MacroStep.Kind.TYPE && s.value().isEmpty())) {
                merged.add(s);
            }
        }
        this.steps = List.copyOf(merged);
    }

    /**
     * Returns the name.
     *
     * @return the name, possibly empty
     */
    public String getName() {
        return name;
    }

    /**
     * Returns the steps.
     *
     * @return an unmodifiable list
     */
    public List<MacroStep> getSteps() {
        return steps;
    }

    /**
     * Returns whether the macro has no steps.
     *
     * @return {@code true} if empty
     */
    public boolean isEmpty() {
        return steps.isEmpty();
    }

    /**
     * Returns the number of steps.
     *
     * @return the step count
     */
    public int size() {
        return steps.size();
    }

    /**
     * Returns a copy with another name.
     *
     * @param newName the name
     * @return the renamed macro
     */
    public Macro withName(String newName) {
        return new Macro(newName, steps);
    }

    /**
     * Returns the text form.
     *
     * @return the text, ending with a line break
     */
    public String toText() {
        StringBuilder sb = new StringBuilder("macro ").append(name).append('\n');
        for (MacroStep s : steps) {
            if (s.kind() == MacroStep.Kind.TYPE) {
                sb.append("type ").append(escape(s.value())).append('\n');
            } else {
                sb.append("action ").append(s.value()).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * Parses the text of one or more macros (see the class description). Steps before the first {@code macro}
     * line make an unnamed macro.
     *
     * @param text the text
     * @return the macros in order of appearance
     * @throws IllegalArgumentException if a line is not understood
     */
    public static List<Macro> parseAll(String text) {
        List<Macro> out = new ArrayList<>();
        String name = null;
        List<MacroStep> steps = new ArrayList<>();
        int lineNo = 0;
        for (String raw : text.split("\\R", -1)) {
            lineNo++;
            String line = raw.stripTrailing();
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            if (line.equals("macro") || line.startsWith("macro ")) {
                if (name != null || !steps.isEmpty()) {
                    out.add(new Macro(name == null ? "" : name, steps));
                }
                name = line.length() > 6 ? line.substring(6) : "";
                steps = new ArrayList<>();
            } else if (line.startsWith("type ")) {
                steps.add(MacroStep.type(unescape(line.substring(5))));
            } else if (line.equals("type")) {
                continue;
            } else if (line.startsWith("action ")) {
                steps.add(MacroStep.action(line.substring(7).strip()));
            } else {
                throw new IllegalArgumentException("line " + lineNo + ": expected 'macro', 'type' or 'action': " + raw);
            }
        }
        if (name != null || !steps.isEmpty()) {
            out.add(new Macro(name == null ? "" : name, steps));
        }
        return out;
    }

    /**
     * Parses the text of a single macro.
     *
     * @param text the text
     * @return the first macro
     * @throws IllegalArgumentException if the text holds no macro or a line is not understood
     */
    public static Macro parse(String text) {
        List<Macro> all = parseAll(text);
        if (all.isEmpty()) {
            throw new IllegalArgumentException("no macro in text");
        }
        return all.get(0);
    }

    static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    static String unescape(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case '\\' -> sb.append('\\');
                    default -> sb.append('\\').append(n);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Macro m && name.equals(m.name) && steps.equals(m.steps);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, steps);
    }

    @Override
    public String toString() {
        return "Macro[" + name + ", " + steps.size() + " steps]";
    }
}
