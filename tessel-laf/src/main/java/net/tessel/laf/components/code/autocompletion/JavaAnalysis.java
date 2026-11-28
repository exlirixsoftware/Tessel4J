package net.tessel.laf.components.code.autocompletion;

import java.util.Optional;

/**
 * Shares one parse of the current text between the Java providers of a completion round
 * (they all receive the same snapshot string) and gives access to the JDK index.
 * Thread-safe; the parse happens once per distinct text.
 */
public final class JavaAnalysis {

    private final JdkIndex index;
    private String lastText;
    private JavaSourceModel lastModel;

    /**
     * Creates an analysis cache.
     *
     * @param index the JDK index
     */
    public JavaAnalysis(JdkIndex index) {
        this.index = index;
    }

    /**
     * Returns the JDK index.
     *
     * @return the index
     */
    public JdkIndex index() {
        return index;
    }

    /**
     * Returns the parsed model of a text, parsing it only if it differs from the last one.
     *
     * @param text the source text
     * @return the model
     */
    public synchronized JavaSourceModel model(String text) {
        if (text != lastText && (lastText == null || !lastText.equals(text))) {
            lastModel = JavaSourceParser.parse(text);
            lastText = text;
        }
        lastText = text;
        return lastModel;
    }

    /**
     * Returns a resolver for a text.
     *
     * @param text the source text
     * @return a resolver over the text's model
     */
    public JavaTypeResolver resolver(String text) {
        return new JavaTypeResolver(model(text), index);
    }

    /**
     * Returns the class that a JDK type name denotes, for documentation.
     *
     * @param resolver a resolver
     * @param binaryName binary class name
     * @return the class, if loadable
     */
    static Optional<Class<?>> load(JavaTypeResolver resolver, String binaryName) {
        return resolver.loadClass(binaryName);
    }
}
