package net.tessel.laf.components.code.spelling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests for {@link DictionarySpellChecker} and {@link EnglishMorphology}. */
class DictionarySpellCheckerTest {

    private DictionarySpellChecker english;

    @BeforeEach
    void setUp() {
        english = DictionarySpellChecker.english();
    }

    @Test
    void listedWordsAreCorrectInAnyCapitalization() {
        assertTrue(english.isCorrect("program"));
        assertTrue(english.isCorrect("Program"));
        assertTrue(english.isCorrect("PROGRAM"));
        assertFalse(english.isCorrect("progam"));
    }

    @Test
    void capitalizedEntriesAreOnlyValidCapitalized() {
        assertTrue(english.isCorrect("Kotlin"));
        assertTrue(english.isCorrect("KOTLIN"));
        assertFalse(english.isCorrect("kotlin"));
        assertFalse(english.isCorrect("kOtlin"));
    }

    @Test
    void inflectedFormsAreAccepted() {
        for (String w : new String[] {"builds", "tested", "testing", "programming", "quickly", "watches", "tries",
                "tried", "bigger", "happier", "unlock", "rebuild", "darkness", "movement", "helpful", "careless",
                "dog's", "stopped", "moved", "carrying", "lives", "stories"}) {
            assertTrue(english.isCorrect(w), w);
        }
    }

    @Test
    void nonsenseIsNotAcceptedByMorphology() {
        for (String w : new String[] {"xqzed", "blorfing", "unqzx", "teh", "recieve", "wich"}) {
            assertFalse(english.isCorrect(w), w);
        }
    }

    @Test
    void contractionsAndTechnicalWords() {
        assertTrue(english.isCorrect("don't"));
        assertTrue(english.isCorrect("it's"));
        assertTrue(english.isCorrect("database"));
        assertTrue(english.isCorrect("config"));
        assertTrue(english.isCorrect("deserialize"));
    }

    @Test
    void suggestionsFixTyposBestFirst() {
        assertEquals("the", english.suggest("teh", 5).get(0));
        assertTrue(english.suggest("recieve", 5).contains("receive"));
        assertTrue(english.suggest("wich", 5).contains("which"));
        assertTrue(english.suggest("databse", 5).contains("database"));
        assertTrue(english.suggest("alot", 5).contains("a lot") || english.suggest("alot", 5).contains("allot")
                || english.suggest("alot", 5).contains("slot"));
    }

    @Test
    void suggestionsKeepTheCaseStyle() {
        assertEquals("The", english.suggest("Teh", 3).get(0));
        assertEquals("THE", english.suggest("TEH", 3).get(0));
        assertTrue(english.suggest("kotln", 5).contains("Kotlin"));
    }

    @Test
    void suggestionCountIsLimitedAndHopelessWordsGetNone() {
        assertTrue(english.suggest("tst", 3).size() <= 3);
        assertTrue(english.suggest("qzxwvbnm", 5).isEmpty());
        assertTrue(english.suggest("", 5).isEmpty());
    }

    @Test
    void userWordsAreAcceptedAndPersisted(@TempDir Path dir) throws IOException {
        assertTrue(english.canLearn());
        assertFalse(english.isCorrect("tessel"));
        english.addWord("tessel");
        assertTrue(english.isCorrect("tessel"));
        assertTrue(english.isCorrect("Tessel"));
        english.addWord("Kubernetes");
        assertTrue(english.isCorrect("Kubernetes"));

        Path file = dir.resolve("sub/words.txt");
        english.saveUserWords(file);
        DictionarySpellChecker other = DictionarySpellChecker.english();
        other.loadUserWords(file);
        assertTrue(other.isCorrect("tessel"));
        assertEquals(List.of("Kubernetes", "tessel"), other.getUserWords());
        assertTrue(other.removeWord("tessel"));
        assertFalse(other.isCorrect("tessel"));
        other.loadUserWords(dir.resolve("missing.txt")); // a missing file is fine
    }

    @Test
    void plainWordListsAndHunspellFilesAreRead() throws IOException {
        String dic = "4\nfoo/AB\nBar po:noun\n# comment\nbaz-qux\nqüx\n";
        DictionarySpellChecker c = DictionarySpellChecker.fromStream(
                new ByteArrayInputStream(dic.getBytes(StandardCharsets.UTF_8)), null);
        assertTrue(c.isCorrect("foo"));
        assertTrue(c.isCorrect("Bar"));
        assertFalse(c.isCorrect("bar"));
        assertTrue(c.isCorrect("qüx"));
        assertEquals(3, c.size());
        assertTrue(c.suggest("fo", 3).contains("foo"));
    }

    @Test
    void fromFileUsesEnglishMorphologyForEnglishNames(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("en_US.dic");
        Files.writeString(file, "2\nbuild\nrun\n");
        DictionarySpellChecker c = DictionarySpellChecker.fromFile(file);
        assertTrue(c.isCorrect("builds"));
        Path other = dir.resolve("xx.dic");
        Files.writeString(other, "build\n");
        assertFalse(DictionarySpellChecker.fromFile(other).isCorrect("builds"));
    }

    @Test
    void wordsFromACollection() {
        DictionarySpellChecker c = DictionarySpellChecker.fromWords(List.of("alpha", "Beta"), null);
        assertTrue(c.isCorrect("alpha"));
        assertTrue(c.isCorrect("Beta"));
        assertFalse(c.isCorrect("gamma"));
    }
}
