package net.tessel.laf.components.code.macro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests for {@link Macro} and {@link MacroStep}. */
class MacroTest {

    @Test
    void adjacentTypedTextIsMergedAndEmptyTextDropped() {
        Macro m = new Macro("m", List.of(MacroStep.type("a"), MacroStep.type("b"), MacroStep.type(""),
                MacroStep.action("code-duplicate"), MacroStep.type("c")));
        assertEquals(3, m.size());
        assertEquals(MacroStep.type("ab"), m.getSteps().get(0));
        assertEquals(MacroStep.action("code-duplicate"), m.getSteps().get(1));
        assertEquals(MacroStep.type("c"), m.getSteps().get(2));
    }

    @Test
    void nameCannotContainLineBreaks() {
        assertEquals("a b", new Macro("a\nb", List.of()).getName());
        assertTrue(new Macro("x", List.of()).isEmpty());
    }

    @Test
    void textFormRoundTrips() {
        Macro m = new Macro("Wrap in quotes", List.of(
                MacroStep.action("caret-begin-line"), MacroStep.type("\"tab\there\\n\""),
                MacroStep.action("caret-end-line"), MacroStep.type("line\nbreak")));
        Macro parsed = Macro.parse(m.toText());
        assertEquals(m, parsed);
        assertEquals("line\nbreak", parsed.getSteps().get(3).value());
    }

    @Test
    void parseAllReadsSeveralMacrosAndIgnoresComments() {
        String text = "# comment\n\nmacro One\ntype a\naction x\n\nmacro Two\naction y\n";
        List<Macro> all = Macro.parseAll(text);
        assertEquals(2, all.size());
        assertEquals("One", all.get(0).getName());
        assertEquals(2, all.get(0).size());
        assertEquals("Two", all.get(1).getName());
    }

    @Test
    void stepsWithoutHeaderMakeAnUnnamedMacro() {
        Macro m = Macro.parse("action caret-down\ntype ;");
        assertEquals("", m.getName());
        assertEquals(2, m.size());
    }

    @Test
    void malformedLinesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> Macro.parse("jump 5"));
        assertThrows(IllegalArgumentException.class, () -> Macro.parse("# nothing here"));
    }

    @Test
    void unknownEscapeIsKept() {
        assertEquals("a\\qb", Macro.parse("type a\\qb").getSteps().get(0).value());
    }
}
