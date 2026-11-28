package net.tessel.laf.components.code.macro;

/** Listener for the {@link MacroManager}. All methods have empty defaults and are called on the EDT. */
public interface MacroListener {

    /**
     * Recording began.
     *
     * @param manager the manager
     */
    default void recordingStarted(MacroManager manager) {
    }

    /**
     * Recording ended.
     *
     * @param manager the manager
     * @param macro   what was recorded (empty if nothing was done), or {@code null} if recording was cancelled
     */
    default void recordingStopped(MacroManager manager, Macro macro) {
    }

    /**
     * A macro is about to play.
     *
     * @param manager the manager
     * @param macro   the macro
     */
    default void playbackStarted(MacroManager manager, Macro macro) {
    }

    /**
     * Playback ended.
     *
     * @param manager the manager
     * @param macro   the macro
     * @param runs    how many times it ran to the end
     */
    default void playbackFinished(MacroManager manager, Macro macro, int runs) {
    }

    /**
     * The stored macros changed (saved, removed or imported).
     *
     * @param manager the manager
     */
    default void macrosChanged(MacroManager manager) {
    }
}
