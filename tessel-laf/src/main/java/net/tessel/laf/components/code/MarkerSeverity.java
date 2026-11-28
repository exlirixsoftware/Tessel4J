package net.tessel.laf.components.code;

import java.awt.Color;

/**
 * Severity of an {@link ErrorStripModel} marker, ordered from least to most severe. Each
 * severity has a default colour used by the {@link ErrorStrip}.
 */
public enum MarkerSeverity {
    /** Informational hint (e.g. a TODO comment). */
    INFO(new Color(0x4A90D9)),
    /** Something suspicious that does not prevent compilation. */
    WARNING(new Color(0xE0A526)),
    /** A real problem. */
    ERROR(new Color(0xE5484D));

    private final Color color;

    MarkerSeverity(Color color) {
        this.color = color;
    }

    /**
     * Returns the default marker colour.
     *
     * @return the colour
     */
    public Color color() {
        return color;
    }
}
