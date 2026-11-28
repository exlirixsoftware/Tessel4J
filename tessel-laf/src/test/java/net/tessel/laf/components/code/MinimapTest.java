package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Point;
import javax.swing.JScrollPane;
import org.junit.jupiter.api.Test;

/** Tests for the {@link Minimap} slider geometry and scrolling. */
class MinimapTest {

    private static final int HEIGHT = 300;

    private CodeTextArea area;
    private JScrollPane scroll;
    private Minimap map;

    private void setUp(int lines) {
        area = new CodeTextArea(new JavaLexer());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            sb.append("int v").append(i).append(" = ").append(i).append(";\n");
        }
        area.setTextWithoutUndo(sb.toString());
        scroll = new JScrollPane(area);
        scroll.setSize(500, HEIGHT);
        scroll.doLayout();
        scroll.getViewport().doLayout();
        map = new Minimap(area, scroll.getViewport());
        map.setSize(110, HEIGHT);
    }

    private int viewY() {
        return scroll.getViewport().getViewPosition().y;
    }

    private int maxScroll() {
        return area.getHeight() - scroll.getViewport().getExtentSize().height;
    }

    @Test
    void shortFileMapsRowsOneToOne() {
        setUp(40);
        assertEquals(0, map.contentOffset());
        assertEquals(0, map.sliderTop());
        map.scrollToSliderTop(10 * Minimap.ROW_HEIGHT);
        assertEquals(Math.min(maxScroll(), area.getInsets().top + 10 * area.getLineHeight()), viewY());
    }

    @Test
    void longFileSliderStaysInsideTheMinimap() {
        setUp(3000);
        assertTrue(3000 * Minimap.ROW_HEIGHT > HEIGHT);
        assertEquals(0, map.sliderTop());
        scroll.getViewport().setViewPosition(new Point(0, maxScroll()));
        int bottom = map.sliderTop() + map.sliderHeight();
        assertTrue(Math.abs(bottom - HEIGHT) <= 2 * Minimap.ROW_HEIGHT, "slider at the bottom: " + bottom);
        assertTrue(map.contentOffset() > 0);
    }

    @Test
    void draggingTheSliderScrollsProportionally() {
        setUp(3000);
        int track = HEIGHT - map.sliderHeight();
        map.scrollToSliderTop(track / 2);
        assertEquals(maxScroll() / 2.0, viewY(), maxScroll() * 0.01);
        map.scrollToSliderTop(track * 10);
        assertEquals(maxScroll(), viewY());
        map.scrollToSliderTop(-50);
        assertEquals(0, viewY());
    }

    @Test
    void foldedLinesAreSkipped() {
        setUp(40);
        area.getFoldModel().setRegions(java.util.List.of(new FoldModel.FoldRegion(0, 20)));
        int before = map.sliderHeight();
        assertTrue(area.getFoldModel().collapse(0));
        assertEquals(before, map.sliderHeight(), "slider size follows the viewport, not the document");
        assertEquals(0, map.sliderTop());
    }

    @Test
    void editorCanShowAndHideTheMinimap() {
        CodeEditor ed = new CodeEditor();
        assertTrue(ed.isMinimapVisible());
        ed.setMinimapVisible(false);
        assertFalse(ed.isMinimapVisible());
        ed.setMinimapVisible(true);
        assertTrue(ed.isMinimapVisible());
        ed.dispose();
    }
}
