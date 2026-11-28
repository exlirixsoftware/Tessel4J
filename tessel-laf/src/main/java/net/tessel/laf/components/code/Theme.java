package net.tessel.laf.components.code;

import java.awt.Color;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import net.tessel.laf.Palette;
import net.tessel.laf.Tessel;

/**
 * An immutable colour scheme for the editor.
 *
 * @param name                 display name
 * @param darkMode             whether this is a dark theme
 * @param background           text area background
 * @param foreground           default text colour
 * @param caret                caret colour
 * @param selection            selection background
 * @param currentLine          background of the caret line
 * @param gutterBackground     line-number gutter background
 * @param gutterForeground     line-number colour
 * @param gutterCurrentLine    line-number colour of the caret line
 * @param gutterBorder         separator line between gutter and text
 * @param bracketMatch         background of matching brackets
 * @param bracketMatchBorder   outline of matching brackets
 * @param searchMatch          background of find matches
 * @param guide                colour of the vertical column guide
 * @param whitespace           colour of visible-whitespace markers
 * @param foldMarker           colour of fold markers and fold placeholders
 * @param statusBarBackground  status bar background
 * @param statusBarForeground  status bar text colour
 * @param tokenColors          foreground colour per token type (missing types use {@code foreground})
 * @param completionBackground          completion / signature popup background
 * @param completionForeground          completion item text
 * @param completionSelectionBackground selected completion item background
 * @param completionSelectionForeground selected completion item text
 * @param completionDetail              dimmed detail text (types, packages, counts)
 * @param completionMatch               characters matching the typed prefix
 * @param completionBorder              popup border
 * @param snippetPlaceholder            outline of snippet placeholders
 * @param snippetPlaceholderActive      background of the current snippet placeholder
 * @param signatureActiveParameter      the active parameter in signature help
 */
public record Theme(
        String name,
        boolean darkMode,
        Color background,
        Color foreground,
        Color caret,
        Color selection,
        Color currentLine,
        Color gutterBackground,
        Color gutterForeground,
        Color gutterCurrentLine,
        Color gutterBorder,
        Color bracketMatch,
        Color bracketMatchBorder,
        Color searchMatch,
        Color guide,
        Color whitespace,
        Color foldMarker,
        Color statusBarBackground,
        Color statusBarForeground,
        Map<TokenType, Color> tokenColors,
        Color completionBackground,
        Color completionForeground,
        Color completionSelectionBackground,
        Color completionSelectionForeground,
        Color completionDetail,
        Color completionMatch,
        Color completionBorder,
        Color snippetPlaceholder,
        Color snippetPlaceholderActive,
        Color signatureActiveParameter) {

    /**
     * Validates and defensively copies the components.
     */
    public Theme {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(background, "background");
        Objects.requireNonNull(foreground, "foreground");
        EnumMap<TokenType, Color> copy = new EnumMap<>(TokenType.class);
        copy.putAll(tokenColors);
        tokenColors = java.util.Collections.unmodifiableMap(copy);
        Color kw = copy.getOrDefault(TokenType.KEYWORD, foreground);
        completionBackground = orElse(completionBackground, gutterBackground != null ? gutterBackground : background);
        completionForeground = orElse(completionForeground, foreground);
        completionSelectionBackground = orElse(completionSelectionBackground, selection != null ? selection : background);
        completionSelectionForeground = orElse(completionSelectionForeground, foreground);
        completionDetail = orElse(completionDetail, gutterForeground != null ? gutterForeground : foreground);
        completionMatch = orElse(completionMatch, kw);
        completionBorder = orElse(completionBorder, gutterBorder != null ? gutterBorder : foreground);
        snippetPlaceholder = orElse(snippetPlaceholder, foldMarker != null ? foldMarker : foreground);
        snippetPlaceholderActive = orElse(snippetPlaceholderActive, searchMatch != null ? searchMatch : selection);
        signatureActiveParameter = orElse(signatureActiveParameter, kw);
    }

    private static Color orElse(Color c, Color fallback) {
        return c != null ? c : fallback;
    }

    /**
     * Creates a theme without explicit completion colours; they are derived from the editor
     * colours (popup background from the gutter, selection from the text selection, matches
     * from the keyword colour, ...). Kept for source compatibility with themes written before
     * completion support.
     *
     * @param name                name
     * @param darkMode            dark theme flag
     * @param background          text background
     * @param foreground          text colour
     * @param caret               caret colour
     * @param selection           selection background
     * @param currentLine         caret line background
     * @param gutterBackground    gutter background
     * @param gutterForeground    line-number colour
     * @param gutterCurrentLine   caret line number colour
     * @param gutterBorder        gutter separator
     * @param bracketMatch        bracket match background
     * @param bracketMatchBorder  bracket match outline
     * @param searchMatch         find match background
     * @param guide               column guide colour
     * @param whitespace          whitespace marker colour
     * @param foldMarker          fold marker colour
     * @param statusBarBackground status bar background
     * @param statusBarForeground status bar text
     * @param tokenColors         token colours
     */
    public Theme(String name, boolean darkMode, Color background, Color foreground, Color caret, Color selection,
                 Color currentLine, Color gutterBackground, Color gutterForeground, Color gutterCurrentLine,
                 Color gutterBorder, Color bracketMatch, Color bracketMatchBorder, Color searchMatch, Color guide,
                 Color whitespace, Color foldMarker, Color statusBarBackground, Color statusBarForeground,
                 Map<TokenType, Color> tokenColors) {
        this(name, darkMode, background, foreground, caret, selection, currentLine, gutterBackground,
                gutterForeground, gutterCurrentLine, gutterBorder, bracketMatch, bracketMatchBorder, searchMatch,
                guide, whitespace, foldMarker, statusBarBackground, statusBarForeground, tokenColors,
                null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * Returns the colour for a token type.
     *
     * @param type the token type
     * @return the configured colour; documentation-comment types without their own colour use
     *         the {@link TokenType#COMMENT} colour, everything else falls back to
     *         {@link #foreground()}
     */
    public Color colorFor(TokenType type) {
        Color c = tokenColors.get(type);
        if (c == null && type != TokenType.COMMENT && type.isComment()) {
            c = tokenColors.get(TokenType.COMMENT);
        }
        return c != null ? c : foreground;
    }

    /**
     * Creates a theme that matches the active Tessel theme: editor, gutter and status bar colours come from
     * the {@link Tessel#palette() palette} (so they follow the accent colour), and the syntax colours are a
     * Tessel-friendly set tuned for the light and for the dark background.
     *
     * @return a theme for the current palette
     */
    public static Theme tessel() {
        return fromPalette(Tessel.palette());
    }

    /**
     * Creates a theme from a Tessel palette.
     *
     * @param p the palette
     * @return a theme named "Tessel Light" or "Tessel Dark"
     */
    public static Theme fromPalette(Palette p) {
        boolean dark = p.dark;
        Color bg = p.inputBackground;
        Map<TokenType, Color> t = new EnumMap<>(TokenType.class);
        Color keyword = dark ? new Color(0xB794F6) : new Color(0x7C3AED);
        Color type = dark ? new Color(0x56C8D8) : new Color(0x0E7490);
        Color string = dark ? new Color(0x7BD88F) : new Color(0x15803D);
        Color number = dark ? new Color(0xF0B35E) : new Color(0xB45309);
        Color annotation = dark ? new Color(0xE58FB5) : new Color(0xBE185D);
        t.put(TokenType.KEYWORD, keyword);
        t.put(TokenType.TYPE, type);
        t.put(TokenType.STRING, string);
        t.put(TokenType.CHAR, string);
        t.put(TokenType.NUMBER, number);
        t.put(TokenType.COMMENT, p.textTertiary);
        t.put(TokenType.ANNOTATION, annotation);
        t.put(TokenType.OPERATOR, p.textSecondary);
        t.put(TokenType.BRACKET, p.textSecondary);
        t.put(TokenType.IDENTIFIER, p.text);
        t.put(TokenType.WHITESPACE, p.text);
        t.put(TokenType.DOC_TAG, dark ? new Color(0x8B9CF4) : new Color(0x4F46E5));
        t.put(TokenType.DOC_REFERENCE, dark ? new Color(0x67C7D6) : new Color(0x0E7490));
        t.put(TokenType.DOC_HTML, dark ? new Color(0xD9A56E) : new Color(0x9A3412));

        Color gutter = dark ? p.surface : p.surfaceAlt;
        Color bar = dark ? p.surface : p.surfaceAlt;
        return new Theme(dark ? "Tessel Dark" : "Tessel Light", dark,
                bg, p.text, p.text,
                Palette.mix(bg, p.accent, dark ? 0.38 : 0.26),
                dark ? p.surfaceAlt : Palette.mix(bg, p.subtle, 0.55),
                gutter, p.textTertiary, p.text, p.border,
                p.accentSubtle, p.accent,
                Palette.mix(bg, p.warning, dark ? 0.40 : 0.35),
                p.border, p.borderStrong, p.textTertiary,
                bar, p.textSecondary, t,
                p.surface, p.text, p.subtle, p.text,
                p.textTertiary, dark ? Palette.mix(p.accent, Color.WHITE, 0.3) : p.accent, dark ? p.borderStrong : p.border,
                p.borderStrong, p.accentSubtle, p.accent);
    }

    /**
     * Creates the built-in light theme.
     *
     * @return a light theme
     */
    public static Theme light() {
        Map<TokenType, Color> t = new EnumMap<>(TokenType.class);
        t.put(TokenType.KEYWORD, new Color(0x0033B3));
        t.put(TokenType.TYPE, new Color(0x007F7F));
        t.put(TokenType.STRING, new Color(0x067D17));
        t.put(TokenType.CHAR, new Color(0x067D17));
        t.put(TokenType.NUMBER, new Color(0x1750EB));
        t.put(TokenType.COMMENT, new Color(0x8C8C8C));
        t.put(TokenType.ANNOTATION, new Color(0x9E880D));
        t.put(TokenType.OPERATOR, new Color(0x383A42));
        t.put(TokenType.BRACKET, new Color(0x383A42));
        t.put(TokenType.IDENTIFIER, new Color(0x080808));
        t.put(TokenType.WHITESPACE, new Color(0x080808));
        t.put(TokenType.DOC_TAG, new Color(0x4F6BAE));
        t.put(TokenType.DOC_REFERENCE, new Color(0x2C8A8A));
        t.put(TokenType.DOC_HTML, new Color(0xA0784A));
        return new Theme("Light", false,
                new Color(0xFFFFFF), new Color(0x080808), new Color(0x000000),
                new Color(0xA6D2FF), new Color(0xF5F8FE),
                new Color(0xF7F7F7), new Color(0xA0A0A0), new Color(0x303030), new Color(0xE0E0E0),
                new Color(0xC8E6C9), new Color(0x4CAF50), new Color(0xFFE38A),
                new Color(0xE6E6E6), new Color(0xC8C8C8), new Color(0x8A8A8A),
                new Color(0xEDEDED), new Color(0x404040), t,
                new Color(0xFFFFFF), new Color(0x1A1A1A), new Color(0xD5E6FB), new Color(0x000000),
                new Color(0x8A8A8A), new Color(0x2457C5), new Color(0xC9C9C9),
                new Color(0x9DB4D9), new Color(0xE3EDFB), new Color(0x0033B3));
    }

    /**
     * Creates the built-in dark theme.
     *
     * @return a dark theme
     */
    public static Theme dark() {
        Map<TokenType, Color> t = new EnumMap<>(TokenType.class);
        t.put(TokenType.KEYWORD, new Color(0xCF8E6D));
        t.put(TokenType.TYPE, new Color(0x4EC9B0));
        t.put(TokenType.STRING, new Color(0x6AAB73));
        t.put(TokenType.CHAR, new Color(0x6AAB73));
        t.put(TokenType.NUMBER, new Color(0x2AACB8));
        t.put(TokenType.COMMENT, new Color(0x7A7E85));
        t.put(TokenType.ANNOTATION, new Color(0xB3AE60));
        t.put(TokenType.OPERATOR, new Color(0xBCBEC4));
        t.put(TokenType.BRACKET, new Color(0xBCBEC4));
        t.put(TokenType.IDENTIFIER, new Color(0xBCBEC4));
        t.put(TokenType.WHITESPACE, new Color(0xBCBEC4));
        t.put(TokenType.DOC_TAG, new Color(0x67A37C));
        t.put(TokenType.DOC_REFERENCE, new Color(0x8DB7C9));
        t.put(TokenType.DOC_HTML, new Color(0xB59A72));
        return new Theme("Dark", true,
                new Color(0x1E1F22), new Color(0xBCBEC4), new Color(0xCED0D6),
                new Color(0x214283), new Color(0x26282E),
                new Color(0x1E1F22), new Color(0x5C6066), new Color(0xA1A3AB), new Color(0x393B40),
                new Color(0x3B514D), new Color(0x5FA889), new Color(0x5C4E1F),
                new Color(0x2B2D30), new Color(0x4A4D52), new Color(0x8C8F94),
                new Color(0x2B2D30), new Color(0xA1A3AB), t,
                new Color(0x2B2D30), new Color(0xDFE1E5), new Color(0x2E436E), new Color(0xFFFFFF),
                new Color(0x7E828A), new Color(0x57A6FF), new Color(0x43454A),
                new Color(0x6A7A99), new Color(0x2F3D57), new Color(0xE8A85E));
    }
}
