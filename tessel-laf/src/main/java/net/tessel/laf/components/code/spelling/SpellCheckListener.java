package net.tessel.laf.components.code.spelling;

/** Listener for the {@link SpellCheckManager}; called on the EDT. */
@FunctionalInterface
public interface SpellCheckListener {

    /**
     * A scan of the document finished: {@link SpellCheckManager#getMisspellings()} has the new result. Also
     * called with an empty result when the checker is switched off.
     *
     * @param manager the manager
     */
    void misspellingsChanged(SpellCheckManager manager);
}
