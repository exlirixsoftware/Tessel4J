package net.tessel.laf.components.code;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A language known to a {@link LanguageRegistry}.
 *
 * @param name       display name, unique within a registry (e.g. {@code "Java"})
 * @param lexer      the stateless lexer used for highlighting
 * @param extensions lower-case file extensions without the dot (e.g. {@code "java"})
 */
public record Language(String name, Lexer lexer, Set<String> extensions) {

    /**
     * Validates and normalises the components.
     */
    public Language {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(lexer, "lexer");
        extensions = extensions.stream()
                .map(e -> e.startsWith(".") ? e.substring(1) : e)
                .map(e -> e.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
