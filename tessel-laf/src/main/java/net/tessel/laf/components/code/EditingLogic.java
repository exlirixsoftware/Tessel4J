package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure text-manipulation rules used by the editor's commands (auto-indent, indent/unindent,
 * comment toggling). Has no Swing dependency and no state, so it is directly unit-testable.
 */
public final class EditingLogic {

    private EditingLogic() {
    }

    /**
     * Returns one indentation level.
     *
     * @param useTabs  {@code true} for a tab character, {@code false} for spaces
     * @param tabSize  number of spaces per level when {@code useTabs} is false
     * @return the indentation unit
     */
    public static String indentUnit(boolean useTabs, int tabSize) {
        return useTabs ? "\t" : " ".repeat(Math.max(1, tabSize));
    }

    /**
     * Returns the leading whitespace (spaces and tabs) of a line.
     *
     * @param line the line text
     * @return the indentation prefix, possibly empty
     */
    public static String leadingWhitespace(CharSequence line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return line.subSequence(0, i).toString();
    }

    /**
     * Computes the visual width of an indentation string.
     *
     * @param indent  spaces and tabs
     * @param tabSize tab width in columns
     * @return the number of columns
     */
    public static int visualWidth(CharSequence indent, int tabSize) {
        int col = 0;
        for (int i = 0; i < indent.length(); i++) {
            col = indent.charAt(i) == '\t' ? (col / tabSize + 1) * tabSize : col + 1;
        }
        return col;
    }

    /**
     * Computes the indentation for a new line created by pressing Enter.
     *
     * <p>The previous indentation is kept; one level is added when the text before the caret
     * (ignoring trailing whitespace) ends with an opening brace.</p>
     *
     * @param textBeforeCaret the current line's text from its start up to the caret
     * @param unit            one indentation level
     * @return the indentation to insert after the line break
     */
    public static String newlineIndent(String textBeforeCaret, String unit) {
        String indent = leadingWhitespace(textBeforeCaret);
        String trimmed = textBeforeCaret.stripTrailing();
        if (trimmed.endsWith("{") || trimmed.endsWith("(") || trimmed.endsWith("[")) {
            return indent + unit;
        }
        return indent;
    }

    /**
     * What pressing Enter inside a block comment inserts.
     *
     * @param insert the text to insert at the caret (starts with a line break)
     * @param caret  where the caret ends up, as an offset into {@code insert}
     */
    public record CommentBreak(String insert, int caret) {
    }

    /**
     * Computes the line break for Enter inside a {@code /* *&#47;} or Javadoc comment, so the
     * new line continues the comment with an aligned {@code " * "}.
     *
     * <ul>
     *   <li>On the opening line ({@code /**} or {@code /*}) the star goes one column right of
     *       the slash; on a {@code " * "} line it stays under the existing star.</li>
     *   <li>Right after a bare opener at the end of a line, when the next line does not already
     *       continue the comment, the comment is also closed: {@code /**}, a {@code " * "} line
     *       with the caret, and {@code " *&#47;"}.</li>
     *   <li>When only the closing {@code *&#47;} follows the caret, the new line gets just the
     *       indentation so the closing star lines up.</li>
     * </ul>
     *
     * @param before         the line's text before the caret (known to be inside the comment)
     * @param after          the line's text after the caret
     * @param nextLineIsStar whether the next line already starts with {@code *}
     * @return the break, or {@code null} if the line is not a comment line ({@code /*} or
     *         {@code *}), in which case a normal line break applies
     */
    public static CommentBreak blockCommentBreak(String before, String after, boolean nextLineIsStar) {
        String ws = leadingWhitespace(before);
        String text = before.substring(ws.length());
        String starIndent;
        if (text.startsWith("/*")) {
            starIndent = ws + " ";
        } else if (text.startsWith("*") && !text.startsWith("*/")) {
            starIndent = ws;
        } else {
            return null;
        }
        String rest = after.strip();
        if (rest.startsWith("*/")) {
            String ins = "\n" + starIndent;
            return new CommentBreak(ins, ins.length());
        }
        String prefix = starIndent + "* ";
        String opener = text.stripTrailing();
        if ((opener.equals("/**") || opener.equals("/*")) && rest.isEmpty() && !nextLineIsStar) {
            String ins = "\n" + prefix + "\n" + starIndent + "*/";
            return new CommentBreak(ins, 1 + prefix.length());
        }
        String ins = "\n" + prefix;
        return new CommentBreak(ins, ins.length());
    }

    /**
     * Removes one indentation level from an indentation string.
     *
     * @param indent  spaces and tabs
     * @param tabSize tab width / spaces per level
     * @return the reduced indentation (empty if less than one level)
     */
    public static String dedent(String indent, int tabSize) {
        if (indent.isEmpty()) {
            return indent;
        }
        if (indent.endsWith("\t")) {
            return indent.substring(0, indent.length() - 1);
        }
        int spaces = 0;
        int i = indent.length() - 1;
        while (i >= 0 && indent.charAt(i) == ' ' && spaces < tabSize) {
            spaces++;
            i--;
        }
        return indent.substring(0, indent.length() - spaces);
    }

    /**
     * Indents each line by one unit. Empty lines are left untouched.
     *
     * @param lines the lines
     * @param unit  one indentation level
     * @return new lines
     */
    public static List<String> indentLines(List<String> lines, String unit) {
        List<String> out = new ArrayList<>(lines.size());
        for (String l : lines) {
            out.add(l.isEmpty() ? l : unit + l);
        }
        return out;
    }

    /**
     * Removes up to one indentation level from each line.
     *
     * @param lines   the lines
     * @param tabSize spaces per level
     * @return new lines
     */
    public static List<String> unindentLines(List<String> lines, int tabSize) {
        List<String> out = new ArrayList<>(lines.size());
        for (String l : lines) {
            if (l.startsWith("\t")) {
                out.add(l.substring(1));
            } else {
                int k = 0;
                while (k < l.length() && k < tabSize && l.charAt(k) == ' ') {
                    k++;
                }
                out.add(l.substring(k));
            }
        }
        return out;
    }

    /**
     * Toggles line comments on a block of lines.
     *
     * <p>If every non-blank line is already commented (prefix after its indentation), the
     * prefix and one following space are removed. Otherwise {@code prefix + " "} is inserted
     * into each non-blank line at the smallest indentation column of the block, which keeps
     * the comment markers aligned. Blank lines are never modified.</p>
     *
     * @param lines  the lines
     * @param prefix the comment prefix, e.g. {@code "//"}
     * @return new lines
     */
    public static List<String> toggleLineComment(List<String> lines, String prefix) {
        boolean allCommented = true;
        boolean anyNonBlank = false;
        int minIndent = Integer.MAX_VALUE;
        for (String l : lines) {
            if (l.isBlank()) {
                continue;
            }
            anyNonBlank = true;
            String ws = leadingWhitespace(l);
            minIndent = Math.min(minIndent, ws.length());
            if (!l.startsWith(prefix, ws.length())) {
                allCommented = false;
            }
        }
        if (!anyNonBlank) {
            return new ArrayList<>(lines);
        }
        List<String> out = new ArrayList<>(lines.size());
        for (String l : lines) {
            if (l.isBlank()) {
                out.add(l);
            } else if (allCommented) {
                int at = leadingWhitespace(l).length();
                int end = at + prefix.length();
                if (end < l.length() && l.charAt(end) == ' ') {
                    end++;
                }
                out.add(l.substring(0, at) + l.substring(end));
            } else {
                out.add(l.substring(0, minIndent) + prefix + " " + l.substring(minIndent));
            }
        }
        return out;
    }
}
