package net.tessel.laf.components.code.autocompletion;

import java.util.List;

/**
 * Receives completion popup events on the EDT. All methods have empty defaults.
 */
public interface CompletionListener {

    /**
     * The popup was shown or its list changed.
     *
     * @param items the visible items in ranked order
     */
    default void shown(List<CompletionItem> items) {
    }

    /**
     * An item was accepted and inserted.
     *
     * @param item the item
     */
    default void accepted(CompletionItem item) {
    }

    /** The popup was closed without accepting an item. */
    default void cancelled() {
    }
}
