package net.tessel.laf.components.code;

import java.awt.Graphics;
import javax.swing.plaf.basic.BasicTextAreaUI;
import javax.swing.text.Caret;
import javax.swing.text.Element;
import javax.swing.text.Highlighter;
import javax.swing.text.View;

/**
 * UI delegate for {@link CodeTextArea}: installs the {@link CodeView}, a caret supporting
 * overwrite mode, a non-layered highlighter and custom background painting (current line,
 * search matches, bracket matches, column guide).
 */
final class CodeTextAreaUI extends BasicTextAreaUI {

    private final CodeTextArea area;

    CodeTextAreaUI(CodeTextArea area) {
        this.area = area;
    }

    @Override
    public View create(Element elem) {
        return new CodeView(elem, area);
    }

    @Override
    protected Caret createCaret() {
        return new CodeCaret(area);
    }

    @Override
    protected Highlighter createHighlighter() {
        BasicHighlighter h = new BasicHighlighter();
        h.setDrawsLayeredHighlights(false);
        return h;
    }

    @Override
    protected void paintBackground(Graphics g) {
        area.paintEditorBackground(g);
    }

    /** Rebuilds the view hierarchy (after font, tab size or fold changes). */
    void refresh() {
        modelChanged();
    }
}
