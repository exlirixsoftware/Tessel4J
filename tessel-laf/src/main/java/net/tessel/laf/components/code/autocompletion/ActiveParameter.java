package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.Set;

/**
 * Finds the call whose argument list contains the caret and the index of the argument the
 * caret is in. No Swing dependency.
 *
 * <p>Commas count only at the call's own nesting level: commas inside nested calls, array
 * or lambda bodies, string and char literals, text blocks and comments are ignored. Opening
 * parentheses of {@code if}, {@code for}, {@code while}, {@code switch}, {@code catch},
 * {@code synchronized} and {@code try} are not calls.</p>
 */
public final class ActiveParameter {

    /**
     * The enclosing call.
     *
     * @param openParen       offset of the call's '('
     * @param activeParameter zero-based argument index at the caret
     * @param name            the identifier before the '(' (method or class name)
     * @param constructor     whether the call is {@code new Name(...)}
     * @param nameStart       offset of the name
     */
    public record Call(int openParen, int activeParameter, String name, boolean constructor, int nameStart) {
    }

    private static final Set<String> NOT_CALLS = Set.of(
            "if", "for", "while", "switch", "catch", "synchronized", "try", "return", "throw", "assert");
    private static final int LOOK_BACK = 20_000;

    private ActiveParameter() {
    }

    private record Open(char ch, int offset, int[] commas) {
    }

    /**
     * Locates the call around the caret.
     *
     * @param text  the document text
     * @param caret the caret offset
     * @return the call, or empty if the caret is not inside a call's argument list
     */
    public static Optional<Call> find(String text, int caret) {
        int from = Math.max(0, caret - LOOK_BACK);
        if (from > 0) {
            int nl = text.indexOf('\n', from);
            from = nl < 0 || nl >= caret ? caret : nl + 1;
        }
        Deque<Open> stack = new ArrayDeque<>();
        int i = from;
        int end = Math.min(caret, text.length());
        while (i < end) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                int nl = text.indexOf('\n', i);
                if (nl < 0 || nl >= end) {
                    return Optional.empty(); // caret inside a line comment
                }
                i = nl + 1;
            } else if (c == '/' && next == '*') {
                int close = text.indexOf("*/", i + 2);
                if (close < 0 || close + 2 > end) {
                    return Optional.empty();
                }
                i = close + 2;
            } else if (c == '"' && text.startsWith("\"\"\"", i)) {
                int close = text.indexOf("\"\"\"", i + 3);
                if (close < 0 || close + 3 > end) {
                    return Optional.empty();
                }
                i = close + 3;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < end && text.charAt(j) != c && text.charAt(j) != '\n') {
                    j += text.charAt(j) == '\\' ? 2 : 1;
                }
                if (j >= end) {
                    return Optional.empty(); // caret inside the literal
                }
                i = j + 1;
            } else {
                switch (c) {
                    case '(', '[', '{' -> stack.push(new Open(c, i, new int[1]));
                    case ')', ']', '}' -> {
                        char open = c == ')' ? '(' : c == ']' ? '[' : '{';
                        while (!stack.isEmpty() && stack.peek().ch() != open) {
                            stack.pop();
                        }
                        if (!stack.isEmpty()) {
                            stack.pop();
                        }
                    }
                    case ',' -> {
                        if (!stack.isEmpty() && stack.peek().ch() == '(') {
                            stack.peek().commas()[0]++;
                        }
                    }
                    default -> {
                        // other characters do not affect nesting
                    }
                }
                i++;
            }
        }
        if (stack.isEmpty() || stack.peek().ch() != '(') {
            return Optional.empty();
        }
        Open top = stack.peek();
        int nameEnd = top.offset();
        while (nameEnd > 0 && Character.isWhitespace(text.charAt(nameEnd - 1))) {
            nameEnd--;
        }
        int nameStart = nameEnd;
        while (nameStart > 0 && Character.isJavaIdentifierPart(text.charAt(nameStart - 1))) {
            nameStart--;
        }
        if (nameStart == nameEnd) {
            return Optional.empty(); // a parenthesised expression or a cast
        }
        String name = text.substring(nameStart, nameEnd);
        if (NOT_CALLS.contains(name) || !Character.isJavaIdentifierStart(name.charAt(0))) {
            return Optional.empty();
        }
        int k = nameStart;
        while (k > 0 && Character.isWhitespace(text.charAt(k - 1))) {
            k--;
        }
        boolean ctor = k >= 3 && text.startsWith("new", k - 3)
                && (k - 3 == 0 || !Character.isJavaIdentifierPart(text.charAt(k - 4)));
        return Optional.of(new Call(top.offset(), top.commas()[0], name, ctor, nameStart));
    }
}
