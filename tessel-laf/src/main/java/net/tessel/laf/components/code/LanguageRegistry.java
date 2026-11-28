package net.tessel.laf.components.code;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Maps file extensions and names to {@link Language}s.
 *
 * <p>Each registry is an independent instance (no global state). Use
 * {@link #createDefault()} for a registry containing Java and the plain-text fallback, then
 * {@link #register(Language)} additional languages.</p>
 *
 * <p>Not thread-safe; configure it on one thread before use.</p>
 */
public final class LanguageRegistry {

    /** Name of the always-present fallback language. */
    public static final String PLAIN_TEXT = "Plain Text";

    private final Map<String, Language> byName = new LinkedHashMap<>();
    private final Map<String, Language> byExtension = new LinkedHashMap<>();
    private final Language plainText;

    /** Creates a registry containing only the plain-text fallback. */
    public LanguageRegistry() {
        plainText = new Language(PLAIN_TEXT, new PlainTextLexer(), Set.of("txt", "text", "log"));
        register(plainText);
    }

    /**
     * Creates a registry with the built-in languages (Java and plain text).
     *
     * @return a new registry
     */
    public static LanguageRegistry createDefault() {
        LanguageRegistry r = new LanguageRegistry();
        r.register(new Language("Java", new JavaLexer(), Set.of("java", "jsh")));
        return r;
    }

    /**
     * Registers (or replaces) a language and its extensions.
     *
     * @param language the language
     */
    public void register(Language language) {
        byName.put(language.name().toLowerCase(Locale.ROOT), language);
        for (String ext : language.extensions()) {
            byExtension.put(ext, language);
        }
    }

    /**
     * Looks up a language by name (case-insensitive).
     *
     * @param name the language name
     * @return the language, if registered
     */
    public Optional<Language> byName(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(byName.get(name.toLowerCase(Locale.ROOT)));
    }

    /**
     * Chooses the language for a file based on its extension, falling back to plain text.
     *
     * @param file the file path (may be {@code null})
     * @return the matching language, never {@code null}
     */
    public Language forFile(Path file) {
        if (file == null || file.getFileName() == null) {
            return plainText;
        }
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return plainText;
        }
        Language l = byExtension.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return l != null ? l : plainText;
    }

    /**
     * Returns the plain-text fallback language.
     *
     * @return the fallback
     */
    public Language plainText() {
        return plainText;
    }

    /**
     * Returns all registered languages in registration order.
     *
     * @return an unmodifiable list
     */
    public List<Language> languages() {
        return List.copyOf(new ArrayList<>(byName.values()));
    }
}
