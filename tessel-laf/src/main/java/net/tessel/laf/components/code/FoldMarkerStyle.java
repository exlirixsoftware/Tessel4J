package net.tessel.laf.components.code;

/**
 * How the gutter draws fold markers.
 *
 * <ul>
 *   <li>{@link #BOX}: a small square with a minus (expanded) or plus (collapsed).</li>
 *   <li>{@link #CHEVRON}: a thin chevron pointing down (expanded) or right (collapsed).</li>
 *   <li>{@link #TRIANGLE}: a filled triangle pointing down (expanded) or right (collapsed).</li>
 * </ul>
 */
public enum FoldMarkerStyle {
    /** Square with minus / plus. */
    BOX,
    /** Line chevron: down when expanded, right when collapsed. */
    CHEVRON,
    /** Filled triangle: down when expanded, right when collapsed. */
    TRIANGLE
}
