package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Holds the available themes and the currently selected one, and notifies listeners when the
 * selection changes. One instance is typically shared by all editors of an application.
 *
 * <p>Must be used on the Event Dispatch Thread.</p>
 */
public final class ThemeManager {

    private final Map<String, Theme> themes = new LinkedHashMap<>();
    private final List<Consumer<Theme>> listeners = new ArrayList<>();
    private Theme current;

    /** Creates a manager with the built-in light and dark themes; light is selected. */
    public ThemeManager() {
        register(Theme.light());
        register(Theme.dark());
        current = themes.values().iterator().next();
    }

    /**
     * Registers (or replaces) a theme.
     *
     * @param theme the theme
     */
    public void register(Theme theme) {
        themes.put(theme.name(), Objects.requireNonNull(theme));
    }

    /**
     * Returns all registered themes.
     *
     * @return an unmodifiable list in registration order
     */
    public List<Theme> getThemes() {
        return List.copyOf(themes.values());
    }

    /**
     * Looks up a theme by name.
     *
     * @param name the theme name
     * @return the theme if registered
     */
    public Optional<Theme> getTheme(String name) {
        return Optional.ofNullable(themes.get(name));
    }

    /**
     * Returns the selected theme.
     *
     * @return the current theme
     */
    public Theme getCurrentTheme() {
        return current;
    }

    /**
     * Selects a theme and notifies listeners.
     *
     * @param theme the theme to select
     */
    public void setCurrentTheme(Theme theme) {
        Objects.requireNonNull(theme);
        if (!theme.equals(current)) {
            current = theme;
            for (Consumer<Theme> l : List.copyOf(listeners)) {
                l.accept(theme);
            }
        }
    }

    /**
     * Adds a listener invoked with the new theme on every change.
     *
     * @param l the listener
     */
    public void addThemeListener(Consumer<Theme> l) {
        listeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a theme listener.
     *
     * @param l the listener
     */
    public void removeThemeListener(Consumer<Theme> l) {
        listeners.remove(l);
    }
}
