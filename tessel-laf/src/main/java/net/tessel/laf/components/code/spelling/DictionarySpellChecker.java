package net.tessel.laf.components.code.spelling;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * A {@link SpellChecker} backed by a word list, with edit-distance suggestions and a user dictionary.
 * No Swing dependency.
 *
 * <pre>{@code
 * DictionarySpellChecker checker = DictionarySpellChecker.english();      // built-in starter list
 * checker = DictionarySpellChecker.fromFile(Path.of("en_US.dic"));         // a plain list or a Hunspell .dic
 * checker.addWord("Tessel");                                               // user dictionary
 * checker.loadUserWords(Path.of("words.txt"));
 * }</pre>
 *
 * <p><b>Matching:</b> a word listed in lowercase matches in any capitalization ({@code color}, {@code Color},
 * {@code COLOR}); a word listed with capitals ({@code Java}) matches as listed or in capitals only. An optional
 * {@link Morphology} accepts inflected forms of listed words.</p>
 *
 * <p><b>Hunspell files:</b> a {@code .dic} file is read as a word list: the count line, {@code /FLAGS} and
 * morphological fields are dropped. Affix rules ({@code .aff}) are not applied, so with a Hunspell dictionary the
 * inflected forms come from the {@link Morphology} (English only).</p>
 *
 * <p>Instances are not thread safe; use them on the EDT.</p>
 */
public final class DictionarySpellChecker implements SpellChecker {

    private static final int MAX_EDIT2_LENGTH = 12;

    private final Map<String, Integer> words = new HashMap<>();
    private final Set<String> capitalized = new HashSet<>();
    private final Set<String> user = new TreeSet<>();
    private final Set<Character> alphabet = new TreeSet<>();
    private Morphology morphology;

    /** Creates an empty checker without morphology. */
    public DictionarySpellChecker() {
        this(null);
    }

    /**
     * Creates an empty checker.
     *
     * @param morphology accepts inflected forms, or {@code null}
     */
    public DictionarySpellChecker(Morphology morphology) {
        this.morphology = morphology;
        for (char c = 'a'; c <= 'z'; c++) {
            alphabet.add(c);
        }
        alphabet.add('\'');
    }

    // ------------------------------------------------------------------ factories

    /**
     * Creates a checker with the built-in English starter list and {@link EnglishMorphology}.
     *
     * @return a new checker
     */
    public static DictionarySpellChecker english() {
        DictionarySpellChecker c = new DictionarySpellChecker(new EnglishMorphology());
        c.addWords(EnglishWords.COMMON);
        c.addWords(EnglishWords.EVERYDAY);
        c.addWords(EnglishWords.CONTRACTIONS);
        c.addWords(EnglishWords.TECHNICAL);
        c.addWords(EnglishWords.PROPER);
        return c;
    }

    /**
     * Creates a checker from a collection of words.
     *
     * @param words      the words
     * @param morphology accepts inflected forms, or {@code null}
     * @return a new checker
     */
    public static DictionarySpellChecker fromWords(Collection<String> words, Morphology morphology) {
        DictionarySpellChecker c = new DictionarySpellChecker(morphology);
        for (String w : words) {
            c.addDictionaryWord(w);
        }
        return c;
    }

    /**
     * Reads a word list: one word per line, or a Hunspell {@code .dic} file. UTF-8.
     *
     * @param in         the stream (closed by this method)
     * @param morphology accepts inflected forms, or {@code null}
     * @return a new checker
     * @throws IOException if reading fails
     */
    public static DictionarySpellChecker fromStream(InputStream in, Morphology morphology) throws IOException {
        return fromStream(in, StandardCharsets.UTF_8, morphology);
    }

    /**
     * Reads a word list with a given charset.
     *
     * @param in         the stream (closed by this method)
     * @param charset    the charset
     * @param morphology accepts inflected forms, or {@code null}
     * @return a new checker
     * @throws IOException if reading fails
     */
    public static DictionarySpellChecker fromStream(InputStream in, Charset charset, Morphology morphology) throws IOException {
        DictionarySpellChecker c = new DictionarySpellChecker(morphology);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, charset))) {
            String line;
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first) {
                    first = false;
                    if (line.startsWith("﻿")) {
                        line = line.substring(1);
                    }
                    if (line.strip().matches("\\d+")) {
                        continue; // Hunspell: the first line is the number of entries
                    }
                }
                c.addDictionaryWord(dictionaryEntry(line));
            }
        }
        return c;
    }

    /**
     * Reads a word list file; English morphology is used when the file name starts with {@code en}.
     *
     * @param file the file
     * @return a new checker
     * @throws IOException if reading fails
     */
    public static DictionarySpellChecker fromFile(Path file) throws IOException {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        Morphology m = name.startsWith("en") || name.equals("words") ? new EnglishMorphology() : null;
        try (InputStream in = Files.newInputStream(file)) {
            return fromStream(in, m);
        }
    }

    /**
     * Looks for a dictionary installed on this system for a language: Hunspell and MySpell directories on Linux,
     * {@code /usr/share/dict}, LibreOffice, Firefox and Thunderbird. The built-in list is not used as a fallback.
     *
     * @param locale the language, e.g. {@code Locale.US}
     * @return a checker, or empty if none was found
     */
    public static Optional<DictionarySpellChecker> discover(Locale locale) {
        String lang = locale.getLanguage();
        String full = lang + "_" + locale.getCountry();
        String dash = lang + "-" + locale.getCountry();
        List<Path> dirs = new ArrayList<>();
        for (String d : new String[] {"/usr/share/hunspell", "/usr/share/myspell", "/usr/share/myspell/dicts",
                "/usr/share/dict", "/Library/Spelling", "/opt/homebrew/share/hunspell"}) {
            dirs.add(Path.of(d));
        }
        for (String root : new String[] {System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)")}) {
            if (root != null) {
                dirs.add(Path.of(root, "LibreOffice", "share", "extensions", "dict-" + lang));
                dirs.add(Path.of(root, "Mozilla Firefox", "dictionaries"));
                dirs.add(Path.of(root, "Mozilla Thunderbird", "dictionaries"));
            }
        }
        for (Path dir : dirs) {
            for (String name : new String[] {full + ".dic", dash + ".dic", lang + ".dic", lang + "_" + lang.toUpperCase(Locale.ROOT) + ".dic"}) {
                Path f = dir.resolve(name);
                if (Files.isRegularFile(f)) {
                    try {
                        return Optional.of(fromFile(f));
                    } catch (IOException e) {
                        // try the next candidate
                    }
                }
            }
        }
        Path words = Path.of("/usr/share/dict/words");
        if (lang.equals("en") && Files.isRegularFile(words)) {
            try {
                return Optional.of(fromFile(words));
            } catch (IOException e) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** A dictionary line without Hunspell flags and morphological fields. */
    private static String dictionaryEntry(String line) {
        String s = line;
        int hash = s.indexOf('#');
        if (hash >= 0) {
            s = s.substring(0, hash);
        }
        s = s.strip();
        int slash = s.indexOf('/');
        if (slash >= 0) {
            s = s.substring(0, slash);
        }
        int space = s.indexOf(' ');
        if (space >= 0) {
            s = s.substring(0, space);
        }
        int tab = s.indexOf('\t');
        return tab >= 0 ? s.substring(0, tab) : s;
    }

    // ------------------------------------------------------------------ content

    /**
     * Adds words to the dictionary (not the user dictionary). Words are separated by white space.
     *
     * @param text the words
     */
    public void addWords(String text) {
        for (String w : text.split("\\s+")) {
            addDictionaryWord(w);
        }
    }

    private void addDictionaryWord(String raw) {
        String w = raw.strip();
        if (w.isEmpty()) {
            return;
        }
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) && c != '\'') {
                return; // not a plain word (digits, hyphens, ...)
            }
            if (Character.isLetter(c)) {
                alphabet.add(Character.toLowerCase(c));
            }
        }
        String lower = w.toLowerCase(Locale.ROOT);
        boolean hasUpper = !w.equals(lower);
        if (hasUpper) {
            capitalized.add(w);
            words.putIfAbsent(lower, Integer.MAX_VALUE); // known, but only valid in the listed capitalization
        } else {
            words.merge(lower, words.size(), (old, now) -> Math.min(old, now));
        }
    }

    /**
     * Returns the number of words in the dictionary, without the user dictionary.
     *
     * @return the word count
     */
    public int size() {
        return words.size();
    }

    /**
     * Sets the morphology.
     *
     * @param morphology accepts inflected forms, or {@code null}
     */
    public void setMorphology(Morphology morphology) {
        this.morphology = morphology;
    }

    @Override
    public boolean canLearn() {
        return true;
    }

    @Override
    public void addWord(String word) {
        String w = word.strip();
        if (!w.isEmpty()) {
            user.add(w);
        }
    }

    /**
     * Removes a word from the user dictionary.
     *
     * @param word the word as it was added
     * @return {@code true} if it was there
     */
    public boolean removeWord(String word) {
        return user.remove(word.strip());
    }

    /**
     * Returns the user dictionary.
     *
     * @return the words, sorted
     */
    public List<String> getUserWords() {
        return List.copyOf(user);
    }

    /**
     * Adds the words of a UTF-8 file (one per line) to the user dictionary.
     *
     * @param file the file; a missing file is not an error
     * @throws IOException if it exists but cannot be read
     */
    public void loadUserWords(Path file) throws IOException {
        if (Files.isRegularFile(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                addWord(line);
            }
        }
    }

    /**
     * Writes the user dictionary to a UTF-8 file, one word per line.
     *
     * @param file the file; missing folders are created
     * @throws IOException if it cannot be written
     */
    public void saveUserWords(Path file) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(file, user, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ checking

    @Override
    public boolean isCorrect(String word) {
        if (word.isEmpty()) {
            return true;
        }
        if (user.contains(word) || user.contains(word.toLowerCase(Locale.ROOT)) && !hasInnerUpper(word)) {
            return true;
        }
        String lower = word.toLowerCase(Locale.ROOT);
        boolean allUpper = word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT)) && !word.equals(lower);
        boolean firstUpper = Character.isUpperCase(word.charAt(0));
        if (allUpper) {
            return knownAnyCase(lower);
        }
        if (hasInnerUpper(word)) {
            return capitalized.contains(word);
        }
        if (firstUpper && capitalized.contains(word)) {
            return true;
        }
        return knownLowercase(lower) || morphologyAccepts(lower);
    }

    private static boolean hasInnerUpper(String w) {
        for (int i = 1; i < w.length(); i++) {
            if (Character.isUpperCase(w.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** A word listed in lowercase (so valid in any capitalization), or in the user dictionary. */
    private boolean knownLowercase(String lower) {
        Integer rank = words.get(lower);
        return rank != null && rank != Integer.MAX_VALUE || user.contains(lower);
    }

    /** Also accepts words that are only listed capitalized: an all-capitals word is a shouted name too. */
    private boolean knownAnyCase(String lower) {
        return words.containsKey(lower) || user.contains(lower) || morphologyAccepts(lower)
                || user.stream().anyMatch(u -> u.equalsIgnoreCase(lower));
    }

    private boolean morphologyAccepts(String lower) {
        return morphology != null && morphology.accepts(lower, this::knownLowercase);
    }

    // ------------------------------------------------------------------ suggestions

    @Override
    public List<String> suggest(String word, int maxSuggestions) {
        if (word.isEmpty() || maxSuggestions <= 0) {
            return List.of();
        }
        String lower = word.toLowerCase(Locale.ROOT);
        Map<String, Integer> found = new HashMap<>(); // candidate -> edit distance
        Set<String> edits1 = edits(lower);
        for (String e : edits1) {
            if (e.length() > 1 && !e.equals(lower) && accepted(e)) {
                found.put(e, 1);
            }
        }
        for (int i = 1; i < lower.length() - 1; i++) {
            String a = lower.substring(0, i);
            String b = lower.substring(i);
            if (splitPart(a) && splitPart(b)) {
                found.putIfAbsent(a + " " + b, 1);
            }
        }
        if (found.size() < maxSuggestions && lower.length() >= 4 && lower.length() <= MAX_EDIT2_LENGTH) {
            for (String e1 : edits1) {
                for (String e2 : edits(e1)) {
                    if (e2.length() > 1 && !found.containsKey(e2) && !e2.equals(lower) && accepted(e2)) {
                        found.put(e2, 2);
                    }
                }
            }
        }
        List<String> sorted = new ArrayList<>(found.keySet());
        sorted.sort(Comparator.<String>comparingInt(found::get)
                .thenComparingInt(this::rankOf)
                .thenComparing(Comparator.naturalOrder()));
        List<String> out = new ArrayList<>();
        for (String s : sorted) {
            if (out.size() == maxSuggestions) {
                break;
            }
            out.add(matchCase(word, s));
        }
        return out;
    }

    /** Half of a suggested split ("a lot"): a listed word, at least two letters long unless it is "a" or "i". */
    private boolean splitPart(String s) {
        return (s.length() >= 2 || s.equals("a") || s.equals("i")) && knownLowercase(s);
    }

    private boolean accepted(String lower) {
        // words listed only capitalized (Kotlin) are suggested too: matchCase restores their capital
        return knownLowercase(lower) || words.containsKey(lower) || morphologyAccepts(lower);
    }

    private int rankOf(String candidate) {
        Integer r = words.get(candidate);
        if (r != null) {
            return r;
        }
        int space = candidate.indexOf(' ');
        return space > 0 ? Integer.MAX_VALUE / 2 : Integer.MAX_VALUE - 1; // inflected forms after listed words
    }

    /** All strings one deletion, transposition, replacement or insertion away. */
    private Set<String> edits(String w) {
        Set<String> out = new HashSet<>();
        int n = w.length();
        for (int i = 0; i < n; i++) {
            out.add(w.substring(0, i) + w.substring(i + 1));
        }
        for (int i = 0; i < n - 1; i++) {
            out.add(w.substring(0, i) + w.charAt(i + 1) + w.charAt(i) + w.substring(i + 2));
        }
        for (int i = 0; i < n; i++) {
            for (char c : alphabet) {
                out.add(w.substring(0, i) + c + w.substring(i + 1));
            }
        }
        for (int i = 0; i <= n; i++) {
            for (char c : alphabet) {
                out.add(w.substring(0, i) + c + w.substring(i));
            }
        }
        return out;
    }

    /** Gives a suggestion the capitalization style of the misspelled word. */
    private String matchCase(String original, String suggestion) {
        if (original.length() > 1 && original.equals(original.toUpperCase(Locale.ROOT))) {
            return suggestion.toUpperCase(Locale.ROOT);
        }
        if (Character.isUpperCase(original.charAt(0))) {
            return Character.toUpperCase(suggestion.charAt(0)) + suggestion.substring(1);
        }
        for (String cap : capitalized) {
            if (cap.equalsIgnoreCase(suggestion)) {
                return cap;
            }
        }
        return suggestion;
    }
}
