package net.tessel.laf.components.code;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link EditingLogic}. */
class EditingLogicTest {

    private static final String UNIT = "    ";

    @Test
    void newlineKeepsIndentation() {
        assertEquals("    ", EditingLogic.newlineIndent("    int x = 1;", UNIT));
        assertEquals("\t", EditingLogic.newlineIndent("\tfoo();", UNIT));
        assertEquals("", EditingLogic.newlineIndent("plain", UNIT));
    }

    @Test
    void newlineAddsLevelAfterOpeningBrace() {
        assertEquals("        ", EditingLogic.newlineIndent("    if (x) {", UNIT));
        assertEquals("    ", EditingLogic.newlineIndent("class A {   ", UNIT));
        assertEquals("\t\t", EditingLogic.newlineIndent("\tvoid f() {", "\t"));
    }

    @Test
    void dedentRemovesOneLevel() {
        assertEquals("    ", EditingLogic.dedent("        ", 4));
        assertEquals("", EditingLogic.dedent("  ", 4));
        assertEquals("\t", EditingLogic.dedent("\t\t", 4));
        assertEquals("", EditingLogic.dedent("", 4));
    }

    @Test
    void indentAndUnindentLines() {
        assertEquals(List.of("    a", "", "    \tb"), EditingLogic.indentLines(List.of("a", "", "\tb"), UNIT));
        assertEquals(List.of("a", "  b", "c", "x"),
                EditingLogic.unindentLines(List.of("    a", "      b", "\tc", "x"), 4));
    }

    @Test
    void visualWidthExpandsTabs() {
        assertEquals(4, EditingLogic.visualWidth("\t", 4));
        assertEquals(4, EditingLogic.visualWidth("  \t", 4));
        assertEquals(6, EditingLogic.visualWidth("\t  ", 4));
    }

    @Test
    void commentAddsAlignedPrefix() {
        List<String> in = List.of("    int a;", "", "        int b;");
        assertEquals(List.of("    // int a;", "", "    //     int b;"), EditingLogic.toggleLineComment(in, "//"));
    }

    @Test
    void commentRemovesPrefixWhenAllCommented() {
        List<String> in = List.of("    // int a;", "    //int b;", "  ");
        assertEquals(List.of("    int a;", "    int b;", "  "), EditingLogic.toggleLineComment(in, "//"));
    }

    @Test
    void mixedBlockGetsCommented() {
        List<String> in = List.of("// done", "todo");
        assertEquals(List.of("// // done", "// todo"), EditingLogic.toggleLineComment(in, "//"));
    }

    @Test
    void toggleTwiceRestoresOriginal() {
        List<String> in = List.of("\tif (x) {", "\t\ty();", "\t}");
        List<String> once = EditingLogic.toggleLineComment(in, "//");
        assertEquals(in, EditingLogic.toggleLineComment(once, "//"));
    }

    @Test
    void blankOnlyBlockIsUnchanged() {
        List<String> in = List.of("", "   ");
        assertEquals(in, EditingLogic.toggleLineComment(in, "//"));
    }

    @Test
    void indentUnit() {
        assertEquals("\t", EditingLogic.indentUnit(true, 4));
        assertEquals("  ", EditingLogic.indentUnit(false, 2));
    }
}
