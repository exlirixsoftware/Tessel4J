package net.tessel.laf.components.code.macro;

import java.util.Objects;

/**
 * One step of a {@link Macro}: text the user typed, or an editor action that was run.
 *
 * @param kind  what the step does
 * @param value the typed text ({@link Kind#TYPE}) or the name of the action in the editor's action map
 *              ({@link Kind#ACTION}), e.g. {@code "code-duplicate"} or {@code "caret-forward"}
 */
public record MacroStep(Kind kind, String value) {

    /** The kinds of steps. */
    public enum Kind {
        /** Types text, the way the keyboard would: auto-close, auto-indent and multiple carets apply. */
        TYPE,
        /** Runs the action with this name from the editor's action map. */
        ACTION
    }

    /**
     * Validates the components.
     */
    public MacroStep {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(value, "value");
    }

    /**
     * Creates a step that types text.
     *
     * @param text the text
     * @return the step
     */
    public static MacroStep type(String text) {
        return new MacroStep(Kind.TYPE, text);
    }

    /**
     * Creates a step that runs an editor action.
     *
     * @param actionName the action's name, as in {@code EditorActions} or the text component's action map
     * @return the step
     */
    public static MacroStep action(String actionName) {
        return new MacroStep(Kind.ACTION, actionName);
    }
}
