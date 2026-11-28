package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Lexer for the Java language (up to Java 21 syntax: text blocks, records, sealed types).
 *
 * <p>States: {@link #INITIAL_STATE} (normal code), {@link #STATE_BLOCK_COMMENT} (inside
 * {@code /* ... *&#47;}), {@link #STATE_TEXT_BLOCK} (inside a {@code """} text block),
 * {@link #STATE_JAVADOC} (inside {@code /** ... *&#47;}) and {@link #STATE_JAVADOC_INLINE}
 * (inside an inline tag of a Javadoc comment that continues on the next line). Ordinary string
 * and char literals cannot span lines; an unterminated literal ends at the end of the line.</p>
 *
 * <p>Javadoc comments, and Markdown documentation comments ({@code ///}), are split into
 * {@link TokenType#COMMENT} text, {@link TokenType#DOC_TAG} block tags ({@code @param},
 * {@code @author}, ...) and inline tags (<code>&#123;@link</code>, <code>&#123;@code</code>,
 * ... including the closing brace), {@link TokenType#DOC_REFERENCE} tag targets (parameter
 * names, exception types, link targets such as {@code List#add(Object)}) and
 * {@link TokenType#DOC_HTML} tags ({@code <p>}, {@code </code>}).</p>
 *
 * <p>Classification heuristics: primitive types and identifiers starting with an upper-case
 * letter that also contain a lower-case letter (e.g. {@code String}, {@code HashMap}), as well
 * as single upper-case letters (type parameters such as {@code T}), are
 * {@link TokenType#TYPE}; ALL_CAPS identifiers are treated as constants
 * ({@link TokenType#IDENTIFIER}).</p>
 *
 * <p>This class is immutable and thread-safe.</p>
 */
public final class JavaLexer implements Lexer {

    /** State: inside a block or Javadoc comment. */
    public static final int STATE_BLOCK_COMMENT = 1;
    /** State: inside a text block. */
    public static final int STATE_TEXT_BLOCK = 2;
    /** State: inside a Javadoc comment. */
    public static final int STATE_JAVADOC = 3;
    /** State: inside a Javadoc comment, within an inline tag that started on an earlier line. */
    public static final int STATE_JAVADOC_INLINE = 4;

    /** Block and inline tags whose first argument is highlighted as a reference. */
    private static final Set<String> REFERENCE_TAGS = Set.of(
            "param", "throws", "exception", "see", "link", "linkplain", "value", "uses", "provides",
            "serialField");

    private static final Set<String> KEYWORDS = Set.of(
            "abstract", "assert", "break", "case", "catch", "class", "const", "continue",
            "default", "do", "else", "enum", "extends", "final", "finally", "for", "goto",
            "if", "implements", "import", "instanceof", "interface", "native", "new",
            "package", "permits", "private", "protected", "public", "record", "return",
            "sealed", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "var", "volatile", "while", "yield",
            "true", "false", "null");

    private static final Set<String> PRIMITIVES = Set.of(
            "boolean", "byte", "char", "short", "int", "long", "float", "double", "void");

    private static final String OPERATOR_CHARS = "+-*/%=<>!&|^~?:;,.";

    /** Creates a Java lexer. */
    public JavaLexer() {
        // stateless
    }

    @Override
    public String lineCommentPrefix() {
        return "//";
    }

    @Override
    public LexResult tokenizeLine(CharSequence line, int startState) {
        List<Token> out = new ArrayList<>();
        int n = line.length();
        int i = 0;

        if (startState == STATE_BLOCK_COMMENT) {
            int end = indexOf(line, "*/", 0);
            if (end < 0) {
                add(out, TokenType.COMMENT, 0, n);
                return new LexResult(out, STATE_BLOCK_COMMENT);
            }
            i = end + 2;
            add(out, TokenType.COMMENT, 0, i);
        } else if (startState == STATE_JAVADOC || startState == STATE_JAVADOC_INLINE) {
            int[] state = new int[1];
            i = lexDoc(line, 0, false, startState == STATE_JAVADOC_INLINE, out, state);
            if (i < 0) {
                return new LexResult(out, state[0]);
            }
        } else if (startState == STATE_TEXT_BLOCK) {
            int end = findTextBlockEnd(line, 0);
            if (end < 0) {
                add(out, TokenType.STRING, 0, n);
                return new LexResult(out, STATE_TEXT_BLOCK);
            }
            i = end;
            add(out, TokenType.STRING, 0, i);
        }

        while (i < n) {
            char c = line.charAt(i);
            char next = i + 1 < n ? line.charAt(i + 1) : '\0';
            int start = i;

            if (Character.isWhitespace(c)) {
                while (i < n && Character.isWhitespace(line.charAt(i))) {
                    i++;
                }
                add(out, TokenType.WHITESPACE, start, i);
            } else if (c == '/' && next == '/') {
                if (startsWith(line, "///", i)) {
                    // Markdown documentation comment (Java 23+): tags are highlighted
                    add(out, TokenType.COMMENT, start, i + 3);
                    lexDoc(line, i + 3, true, false, out, new int[1]);
                } else {
                    add(out, TokenType.COMMENT, start, n);
                }
                i = n;
            } else if (c == '/' && next == '*' && startsWith(line, "/**", i) && !startsWith(line, "/**/", i)) {
                add(out, TokenType.COMMENT, start, i + 3);
                int[] state = new int[1];
                i = lexDoc(line, i + 3, false, false, out, state);
                if (i < 0) {
                    return new LexResult(out, state[0]);
                }
            } else if (c == '/' && next == '*') {
                int end = indexOf(line, "*/", i + 2);
                if (end < 0) {
                    add(out, TokenType.COMMENT, start, n);
                    return new LexResult(out, STATE_BLOCK_COMMENT);
                }
                i = end + 2;
                add(out, TokenType.COMMENT, start, i);
            } else if (c == '"') {
                if (startsWith(line, "\"\"\"", i)) {
                    int end = findTextBlockEnd(line, i + 3);
                    if (end < 0) {
                        add(out, TokenType.STRING, start, n);
                        return new LexResult(out, STATE_TEXT_BLOCK);
                    }
                    i = end;
                } else {
                    i = scanQuoted(line, i + 1, '"');
                }
                add(out, TokenType.STRING, start, i);
            } else if (c == '\'') {
                i = scanQuoted(line, i + 1, '\'');
                add(out, TokenType.CHAR, start, i);
            } else if (isDigit(c) || (c == '.' && isDigit(next))) {
                i = scanNumber(line, i);
                add(out, TokenType.NUMBER, start, i);
            } else if (c == '@' && Character.isJavaIdentifierStart(next)) {
                i++;
                while (i < n) {
                    char ch = line.charAt(i);
                    if (Character.isJavaIdentifierPart(ch)) {
                        i++;
                    } else if (ch == '.' && i + 1 < n && Character.isJavaIdentifierStart(line.charAt(i + 1))) {
                        i++;
                    } else {
                        break;
                    }
                }
                add(out, TokenType.ANNOTATION, start, i);
            } else if (Character.isJavaIdentifierStart(c)) {
                while (i < n && Character.isJavaIdentifierPart(line.charAt(i))) {
                    i++;
                }
                String word = line.subSequence(start, i).toString();
                if ("non".equals(word) && startsWith(line, "-sealed", i)
                        && (i + 7 >= n || !Character.isJavaIdentifierPart(line.charAt(i + 7)))) {
                    i += 7;
                    add(out, TokenType.KEYWORD, start, i);
                } else {
                    add(out, classifyWord(word), start, i);
                }
            } else if (isBracket(c)) {
                i++;
                add(out, TokenType.BRACKET, start, i);
            } else if (OPERATOR_CHARS.indexOf(c) >= 0) {
                i++;
                while (i < n && OPERATOR_CHARS.indexOf(line.charAt(i)) >= 0
                        && !isCommentStart(line, i)
                        && !(line.charAt(i) == '.' && i + 1 < n && isDigit(line.charAt(i + 1)))) {
                    i++;
                }
                add(out, TokenType.OPERATOR, start, i);
            } else {
                i++;
                add(out, TokenType.IDENTIFIER, start, i);
            }
        }
        return new LexResult(out, INITIAL_STATE);
    }

    /**
     * Lexes the body of a documentation comment starting at {@code i}.
     *
     * @param markdown  {@code true} for a {@code ///} comment (ends at the end of the line)
     * @param inInline  whether lexing starts inside an inline tag continued from the last line
     * @param state     receives the state for the next line when the comment continues
     * @return the offset just past the closing {@code *&#47;}, or -1 if the comment continues
     *         past the end of the line (always -1 for Markdown comments)
     */
    private static int lexDoc(CharSequence s, int i, boolean markdown, boolean inInline,
                              List<Token> out, int[] state) {
        int n = s.length();
        int depth = 0;
        while (i < n) {
            char c = s.charAt(i);
            char next = i + 1 < n ? s.charAt(i + 1) : '\0';
            int start = i;
            if (!markdown && c == '*' && next == '/') {
                add(out, TokenType.COMMENT, i, i + 2);
                state[0] = INITIAL_STATE;
                return i + 2;
            }
            if (inInline) {
                if (c == '}' && depth == 0) {
                    add(out, TokenType.DOC_TAG, i, i + 1);
                    inInline = false;
                    i++;
                    continue;
                }
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                }
                i++;
                while (i < n && "{}*".indexOf(s.charAt(i)) < 0) {
                    i++;
                }
                add(out, TokenType.COMMENT, start, i);
                continue;
            }
            if (c == '{' && next == '@' && i + 2 < n && Character.isLetter(s.charAt(i + 2))) {
                int nameEnd = scanTagName(s, i + 2);
                add(out, TokenType.DOC_TAG, i, nameEnd);
                String tag = s.subSequence(i + 2, nameEnd).toString();
                i = nameEnd;
                if (REFERENCE_TAGS.contains(tag)) {
                    i = lexReference(s, i, true, out);
                }
                inInline = true;
                depth = 0;
                continue;
            }
            if (c == '@' && Character.isLetter(next) && (i == 0 || isTagBoundary(s.charAt(i - 1)))) {
                int nameEnd = scanTagName(s, i + 1);
                add(out, TokenType.DOC_TAG, i, nameEnd);
                String tag = s.subSequence(i + 1, nameEnd).toString();
                i = nameEnd;
                if (REFERENCE_TAGS.contains(tag)) {
                    i = lexReference(s, i, false, out);
                }
                continue;
            }
            if (!markdown && c == '<' && (Character.isLetter(next) || next == '/' || next == '!')) {
                int gt = indexOf(s, ">", i + 1);
                int stop = indexOf(s, "*/", i + 1);
                if (gt > 0 && (stop < 0 || gt < stop)) {
                    add(out, TokenType.DOC_HTML, i, gt + 1);
                    i = gt + 1;
                    continue;
                }
            }
            i++;
            while (i < n && "{@<*".indexOf(s.charAt(i)) < 0) {
                i++;
            }
            add(out, TokenType.COMMENT, start, i);
        }
        state[0] = markdown ? INITIAL_STATE : inInline ? STATE_JAVADOC_INLINE : STATE_JAVADOC;
        return -1;
    }

    private static boolean isTagBoundary(char c) {
        return Character.isWhitespace(c) || c == '*' || c == '/';
    }

    private static int scanTagName(CharSequence s, int i) {
        int n = s.length();
        while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '-' || s.charAt(i) == '.')) {
            i++;
        }
        return i;
    }

    /**
     * Emits the whitespace and reference that follow a tag ({@code @param name},
     * <code>&#123;@link List#add(Object)&#125;</code>). A reference ends at whitespace, at the
     * closing brace of an inline tag or at the end of the comment; parentheses of a method
     * signature are kept together.
     */
    private static int lexReference(CharSequence s, int i, boolean inline, List<Token> out) {
        int n = s.length();
        int ws = i;
        while (i < n && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        add(out, TokenType.COMMENT, ws, i);
        int start = i;
        int parens = 0;
        while (i < n) {
            char ch = s.charAt(i);
            if (ch == '*' && i + 1 < n && s.charAt(i + 1) == '/') {
                break;
            }
            if (ch == '(') {
                parens++;
            } else if (ch == ')') {
                if (parens == 0) {
                    break;
                }
                parens--;
            } else if (parens == 0 && (Character.isWhitespace(ch) || (inline && ch == '}'))) {
                break;
            }
            i++;
        }
        add(out, TokenType.DOC_REFERENCE, start, i);
        return i;
    }

    private static TokenType classifyWord(String word) {
        if (KEYWORDS.contains(word)) {
            return TokenType.KEYWORD;
        }
        if (PRIMITIVES.contains(word)) {
            return TokenType.TYPE;
        }
        if (Character.isUpperCase(word.charAt(0))) {
            if (word.length() == 1) {
                return TokenType.TYPE; // type parameter such as T or E
            }
            for (int k = 1; k < word.length(); k++) {
                if (Character.isLowerCase(word.charAt(k))) {
                    return TokenType.TYPE;
                }
            }
        }
        return TokenType.IDENTIFIER;
    }

    private static boolean isBracket(char c) {
        return c == '(' || c == ')' || c == '[' || c == ']' || c == '{' || c == '}';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isHexDigit(char c) {
        return isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private static boolean isCommentStart(CharSequence s, int i) {
        return s.charAt(i) == '/' && i + 1 < s.length()
                && (s.charAt(i + 1) == '/' || s.charAt(i + 1) == '*');
    }

    private static void add(List<Token> out, TokenType type, int start, int end) {
        if (end > start) {
            out.add(new Token(type, start, end - start));
        }
    }

    private static boolean startsWith(CharSequence s, String prefix, int at) {
        if (at < 0 || at + prefix.length() > s.length()) {
            return false;
        }
        for (int k = 0; k < prefix.length(); k++) {
            if (s.charAt(at + k) != prefix.charAt(k)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(CharSequence s, String what, int from) {
        int last = s.length() - what.length();
        for (int i = Math.max(0, from); i <= last; i++) {
            if (startsWith(s, what, i)) {
                return i;
            }
        }
        return -1;
    }

    /** Scans a quoted literal body starting after the opening quote; returns the end offset. */
    private static int scanQuoted(CharSequence s, int i, char quote) {
        int n = s.length();
        while (i < n) {
            char ch = s.charAt(i);
            if (ch == '\\') {
                i += 2;
            } else if (ch == quote) {
                return i + 1;
            } else {
                i++;
            }
        }
        return n;
    }

    /** Returns the offset just past the closing {@code """}, or -1 if the block continues. */
    private static int findTextBlockEnd(CharSequence s, int i) {
        int n = s.length();
        while (i < n) {
            char ch = s.charAt(i);
            if (ch == '\\') {
                i += 2;
            } else if (ch == '"' && startsWith(s, "\"\"\"", i)) {
                return i + 3;
            } else {
                i++;
            }
        }
        return -1;
    }

    private static int scanNumber(CharSequence s, int i) {
        int n = s.length();
        char c = s.charAt(i);
        char next = i + 1 < n ? s.charAt(i + 1) : '\0';
        if (c == '0' && (next == 'x' || next == 'X')) {
            i += 2;
            while (i < n && (isHexDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                i++;
            }
            if (i < n && s.charAt(i) == '.') {
                i++;
                while (i < n && (isHexDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                    i++;
                }
            }
            if (i < n && (s.charAt(i) == 'p' || s.charAt(i) == 'P')) {
                i = scanExponentDigits(s, i + 1);
            }
        } else if (c == '0' && (next == 'b' || next == 'B')) {
            i += 2;
            while (i < n && (s.charAt(i) == '0' || s.charAt(i) == '1' || s.charAt(i) == '_')) {
                i++;
            }
        } else {
            while (i < n && (isDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                i++;
            }
            if (i < n && s.charAt(i) == '.'
                    && !(i + 1 < n && Character.isJavaIdentifierStart(s.charAt(i + 1))
                         && s.charAt(i + 1) != 'e' && s.charAt(i + 1) != 'E'
                         && "fFdD".indexOf(s.charAt(i + 1)) < 0)) {
                i++;
                while (i < n && (isDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                    i++;
                }
            }
            if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i = scanExponentDigits(s, i + 1);
            }
        }
        if (i < n && "lLfFdD".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        return i;
    }

    private static int scanExponentDigits(CharSequence s, int i) {
        int n = s.length();
        if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
            i++;
        }
        while (i < n && (isDigit(s.charAt(i)) || s.charAt(i) == '_')) {
            i++;
        }
        return i;
    }
}
