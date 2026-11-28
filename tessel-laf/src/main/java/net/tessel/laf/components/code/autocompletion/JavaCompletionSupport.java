package net.tessel.laf.components.code.autocompletion;

/**
 * Registers the built-in providers on a {@link CompletionManager}: document words (all
 * languages), snippets, and for Java keywords, local symbols, JDK types, members after '.',
 * annotations after '@' and signature help.
 */
public final class JavaCompletionSupport {

    private JavaCompletionSupport() {
    }

    /**
     * Installs the built-in providers.
     *
     * @param manager the manager
     * @param index   the JDK index to use (normally {@link JdkIndex#shared()})
     */
    public static void installBuiltIns(CompletionManager manager, JdkIndex index) {
        JavaAnalysis analysis = new JavaAnalysis(index);
        DocumentWordProvider words = manager.getWordProvider();
        manager.register(words);
        manager.register(new SnippetProvider(manager.getSnippetEngine()));
        manager.register(new KeywordProvider(analysis));
        manager.register(new LocalSymbolProvider(analysis));
        manager.register(new JdkTypeProvider(analysis));
        manager.register(new MemberProvider(analysis, words));
        manager.register(new AnnotationProvider(analysis));
        manager.registerSignatureHelpProvider(new JavaSignatureHelpProvider(analysis));
    }
}
