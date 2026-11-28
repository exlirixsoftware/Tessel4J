package net.tessel.laf.components.code.autocompletion;

/**
 * Completion settings; applied live with {@link CompletionManager#setSettings}.
 *
 * @param enabled             master switch; when off the editor behaves exactly as without
 *                            completion
 * @param autoTrigger         open the popup automatically while typing identifiers
 * @param autoTriggerDelayMs  debounce delay for automatic opening
 * @param minPrefixLength     minimum identifier length before automatic opening
 * @param caseSensitive       only match the typed prefix with exact case
 * @param showDocumentation   show the documentation side panel
 * @param snippetsEnabled     offer snippets
 * @param maxResults          maximum number of items in the popup
 */
public record CompletionSettings(
        boolean enabled,
        boolean autoTrigger,
        int autoTriggerDelayMs,
        int minPrefixLength,
        boolean caseSensitive,
        boolean showDocumentation,
        boolean snippetsEnabled,
        int maxResults) {

    /**
     * Normalises the numeric values.
     */
    public CompletionSettings {
        autoTriggerDelayMs = Math.max(0, autoTriggerDelayMs);
        minPrefixLength = Math.max(0, minPrefixLength);
        maxResults = Math.max(1, maxResults);
    }

    /**
     * Returns the defaults: enabled, auto-trigger after 150 ms from 1 character, case
     * insensitive, documentation and snippets on, 200 results.
     *
     * @return the default settings
     */
    public static CompletionSettings defaults() {
        return new CompletionSettings(true, true, 150, 1, false, true, true, 200);
    }

    /**
     * Sets the enabled flag.
     *
     * @param v enabled flag
     * @return a copy with the value changed
     */
    public CompletionSettings withEnabled(boolean v) {
        return new CompletionSettings(v, autoTrigger, autoTriggerDelayMs, minPrefixLength, caseSensitive,
                showDocumentation, snippetsEnabled, maxResults);
    }

    /**
     * Sets the delay in milliseconds.
     *
     * @param ms delay in milliseconds
     * @return a copy with the value changed
     */
    public CompletionSettings withAutoTriggerDelay(int ms) {
        return new CompletionSettings(enabled, autoTrigger, ms, minPrefixLength, caseSensitive,
                showDocumentation, snippetsEnabled, maxResults);
    }

    /**
     * Sets the minimum prefix length.
     *
     * @param n minimum prefix length
     * @return a copy with the value changed
     */
    public CompletionSettings withMinPrefixLength(int n) {
        return new CompletionSettings(enabled, autoTrigger, autoTriggerDelayMs, n, caseSensitive,
                showDocumentation, snippetsEnabled, maxResults);
    }

    /**
     * Sets the maximum results.
     *
     * @param n maximum results
     * @return a copy with the value changed
     */
    public CompletionSettings withMaxResults(int n) {
        return new CompletionSettings(enabled, autoTrigger, autoTriggerDelayMs, minPrefixLength, caseSensitive,
                showDocumentation, snippetsEnabled, n);
    }
}
