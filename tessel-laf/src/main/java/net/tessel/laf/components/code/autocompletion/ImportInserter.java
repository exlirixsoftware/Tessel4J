package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Computes the edit that adds an import to a Java source file. No Swing dependency.
 *
 * <p>Nothing is added for {@code java.lang} types, types of the file's own package, classes
 * already imported (explicitly or by a wildcard import of their package) or when another
 * class with the same simple name is already imported. Otherwise the import is inserted in
 * sorted position among the existing single-type imports (static imports are kept apart),
 * after the package declaration if there are no imports, or at the top of the file.</p>
 */
public final class ImportInserter {

    private static final Pattern IMPORT = Pattern.compile("^[ \\t]*import[ \\t]+(static[ \\t]+)?([\\w.]+(?:\\.\\*)?)[ \\t]*;",
            Pattern.MULTILINE);
    private static final Pattern PACKAGE = Pattern.compile("^[ \\t]*package[ \\t]+([\\w.]+)[ \\t]*;", Pattern.MULTILINE);
    private static final Pattern TYPE_DECL = Pattern.compile(
            "^[ \\t]*(?:(?:public|protected|private|abstract|final|sealed|non-sealed|static|strictfp)\\s+)*"
                    + "(?:class|interface|enum|record|@interface)\\s", Pattern.MULTILINE);

    private ImportInserter() {
    }

    private record ImportLine(String name, boolean isStatic, int start, int end) {
    }

    /**
     * Computes the import edit.
     *
     * @param text the source text
     * @param fqcn fully qualified class name, nested classes with '.' (e.g. {@code java.util.Map.Entry})
     * @return the edit, or empty if no import is needed
     */
    public static Optional<TextEdit> importEdit(String text, String fqcn) {
        int dot = fqcn.lastIndexOf('.');
        if (dot <= 0) {
            return Optional.empty();
        }
        String pkg = fqcn.substring(0, dot);
        String simple = fqcn.substring(dot + 1);
        if (pkg.equals("java.lang")) {
            return Optional.empty();
        }
        int limit = headerEnd(text);
        Matcher pm = PACKAGE.matcher(text);
        int packageEnd = -1;
        if (pm.find() && pm.start() < limit) {
            if (pm.group(1).equals(pkg)) {
                return Optional.empty();
            }
            packageEnd = pm.end();
        }
        List<ImportLine> imports = new ArrayList<>();
        Matcher m = IMPORT.matcher(text);
        while (m.find() && m.start() < limit) {
            imports.add(new ImportLine(m.group(2), m.group(1) != null, m.start(), m.end()));
        }
        for (ImportLine im : imports) {
            if (im.isStatic()) {
                continue;
            }
            if (im.name().equals(fqcn) || im.name().equals(pkg + ".*")) {
                return Optional.empty();
            }
            if (im.name().endsWith("." + simple)) {
                return Optional.empty(); // a different class with the same simple name
            }
        }
        String line = "import " + fqcn + ";";
        List<ImportLine> regular = imports.stream().filter(im -> !im.isStatic()).toList();
        if (!regular.isEmpty()) {
            for (ImportLine im : regular) {
                if (im.name().compareTo(fqcn) > 0) {
                    int lineStart = text.lastIndexOf('\n', im.start()) + 1;
                    return Optional.of(TextEdit.insert(lineStart, line + "\n"));
                }
            }
            ImportLine last = regular.get(regular.size() - 1);
            return Optional.of(TextEdit.insert(last.end(), "\n" + line));
        }
        if (!imports.isEmpty()) {
            // only static imports: put the regular import before them
            int lineStart = text.lastIndexOf('\n', imports.get(0).start()) + 1;
            return Optional.of(TextEdit.insert(lineStart, line + "\n\n"));
        }
        if (packageEnd >= 0) {
            return Optional.of(TextEdit.insert(packageEnd, "\n\n" + line));
        }
        return Optional.of(TextEdit.insert(0, line + "\n\n"));
    }

    /** Imports are only looked for before the first type declaration. */
    private static int headerEnd(String text) {
        Matcher t = TYPE_DECL.matcher(text);
        return t.find() ? t.start() : text.length();
    }
}
