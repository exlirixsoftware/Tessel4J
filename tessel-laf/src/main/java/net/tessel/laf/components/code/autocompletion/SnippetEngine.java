package net.tessel.laf.components.code.autocompletion;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry of code snippets per language. No Swing dependency.
 *
 * <p>Snippets come from three places, later ones overriding earlier ones with the same
 * prefix: the built-in Java snippets, a classpath resource
 * {@code /net/tessel/laf/components/code/autocompletion/snippets/<language>.properties}, and a user file
 * {@code <config dir>/snippets/<language>.properties} (see {@link UsageHistory#configDirectory()}).
 * Properties format, one snippet per name:</p>
 * <pre>
 * psvm.prefix=psvm
 * psvm.description=main method
 * psvm.body=public static void main(String[] args) {\n\t$0\n}
 * psvm.import=java.util.List          (optional)
 * </pre>
 */
public final class SnippetEngine {

    /**
     * A snippet.
     *
     * @param prefix      the word that triggers it
     * @param description shown as detail
     * @param body        snippet syntax, see {@link SnippetParser}
     * @param importClass class to import on insertion, or {@code null}
     */
    public record Snippet(String prefix, String description, String body, String importClass) {
    }

    private final Map<String, Map<String, Snippet>> byLanguage = new ConcurrentHashMap<>();

    /** Creates an engine with the built-in Java snippets and any snippet files found. */
    public SnippetEngine() {
        for (Snippet s : javaBuiltIns()) {
            register("Java", s);
        }
        loadResource("Java");
        loadUserFile("Java", UsageHistory.configDirectory().resolve("snippets").resolve("Java.properties"));
    }

    /**
     * Adds or replaces a snippet.
     *
     * @param language language name
     * @param snippet  the snippet
     */
    public void register(String language, Snippet snippet) {
        byLanguage.computeIfAbsent(language, k -> new LinkedHashMap<>()).put(snippet.prefix(), snippet);
    }

    /**
     * Returns the snippets of a language.
     *
     * @param language language name
     * @return the snippets in registration order
     */
    public List<Snippet> snippets(String language) {
        Map<String, Snippet> m = byLanguage.get(language);
        return m == null ? List.of() : List.copyOf(m.values());
    }

    /**
     * Loads snippets from a properties file (missing files are ignored).
     *
     * @param language language name
     * @param file     the file
     * @return the number of snippets loaded
     */
    public int loadUserFile(String language, Path file) {
        if (!Files.isRegularFile(file)) {
            return 0;
        }
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties p = new Properties();
            p.load(r);
            return addAll(language, p);
        } catch (IOException e) {
            System.getLogger(SnippetEngine.class.getName()).log(System.Logger.Level.WARNING, "cannot read " + file, e);
            return 0;
        }
    }

    private void loadResource(String language) {
        try (InputStream in = SnippetEngine.class.getResourceAsStream("snippets/" + language + ".properties")) {
            if (in != null) {
                Properties p = new Properties();
                p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
                addAll(language, p);
            }
        } catch (IOException e) {
            System.getLogger(SnippetEngine.class.getName()).log(System.Logger.Level.WARNING, "cannot read snippets", e);
        }
    }

    /**
     * Adds snippets from properties in the documented format.
     *
     * @param language language name
     * @param p        the properties
     * @return the number of snippets added
     */
    public int addAll(String language, Properties p) {
        int n = 0;
        for (String key : p.stringPropertyNames()) {
            if (!key.endsWith(".body")) {
                continue;
            }
            String name = key.substring(0, key.length() - ".body".length());
            String prefix = p.getProperty(name + ".prefix", name);
            register(language, new Snippet(prefix, p.getProperty(name + ".description", name),
                    p.getProperty(key), p.getProperty(name + ".import")));
            n++;
        }
        return n;
    }

    /**
     * Returns the built-in Java snippets.
     *
     * @return main, sout, fori, foreach, if, ifelse, while, try, trycatch, switch, class,
     *         record, interface, lambda, method, getter, setter and test
     */
    public static List<Snippet> javaBuiltIns() {
        List<Snippet> s = new ArrayList<>();
        s.add(new Snippet("main", "public static void main", "public static void main(String[] args) {\n\t$0\n}", null));
        s.add(new Snippet("sout", "System.out.println", "System.out.println($0);", null));
        s.add(new Snippet("fori", "for loop with index",
                "for (int ${1:i} = 0; $1 < ${2:length}; $1++) {\n\t$0\n}", null));
        s.add(new Snippet("foreach", "enhanced for loop", "for (${1:var} ${2:item} : ${3:items}) {\n\t$0\n}", null));
        s.add(new Snippet("if", "if statement", "if (${1:condition}) {\n\t$0\n}", null));
        s.add(new Snippet("ifelse", "if / else", "if (${1:condition}) {\n\t$2\n} else {\n\t$0\n}", null));
        s.add(new Snippet("while", "while loop", "while (${1:condition}) {\n\t$0\n}", null));
        s.add(new Snippet("try", "try with resources", "try (${1:var resource = $2}) {\n\t$0\n}", null));
        s.add(new Snippet("trycatch", "try / catch",
                "try {\n\t$1\n} catch (${2:Exception} ${3:e}) {\n\t${0:throw new RuntimeException($3);}\n}", null));
        s.add(new Snippet("switch", "switch expression",
                "switch (${1:value}) {\n\tcase ${2:constant} -> $3;\n\tdefault -> $0;\n}", null));
        s.add(new Snippet("class", "class declaration", "public class ${1:Name} {\n\t$0\n}", null));
        s.add(new Snippet("record", "record declaration", "public record ${1:Name}(${2:String value}) {\n\t$0\n}", null));
        s.add(new Snippet("interface", "interface declaration", "public interface ${1:Name} {\n\t$0\n}", null));
        s.add(new Snippet("lambda", "lambda expression", "(${1:x}) -> $0", null));
        s.add(new Snippet("method", "method declaration",
                "${1|public,private,protected,|} ${2:void} ${3:name}($4) {\n\t$0\n}", null));
        s.add(new Snippet("getter", "getter method",
                "public ${1:String} get${2:Name}() {\n\treturn ${3:name};\n}", null));
        s.add(new Snippet("setter", "setter method",
                "public void set${1:Name}(${2:String} ${3:value}) {\n\tthis.${4:name} = $3;\n}", null));
        s.add(new Snippet("test", "JUnit 5 test method",
                "@Test\nvoid ${1:shouldWork}() {\n\t$0\n}", "org.junit.jupiter.api.Test"));
        return s;
    }
}
