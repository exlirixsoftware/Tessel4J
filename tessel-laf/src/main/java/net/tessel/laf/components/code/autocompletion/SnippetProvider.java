package net.tessel.laf.components.code.autocompletion;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Offers the {@link SnippetEngine}'s snippets of the current language as completion items. */
public final class SnippetProvider implements CompletionProvider {

    /** Provider id; the manager skips this provider when snippets are disabled in the settings. */
    public static final String ID = "snippets";

    private final SnippetEngine engine;

    /**
     * Creates the provider.
     *
     * @param engine the snippet registry
     */
    public SnippetProvider(SnippetEngine engine) {
        this.engine = engine;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public int priority() {
        return 10;
    }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return !ctx.afterDot() && !ctx.afterAt() && !ctx.insideStringOrComment()
                && !engine.snippets(ctx.languageId()).isEmpty();
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        List<CompletionItem> out = new ArrayList<>();
        for (SnippetEngine.Snippet s : engine.snippets(ctx.languageId())) {
            SnippetParser.ParsedSnippet preview = SnippetParser.parse(s.body(), "", "    ");
            out.add(CompletionItem.builder(s.prefix(), CompletionItem.Kind.SNIPPET)
                    .detail(s.description())
                    .snippet(s.body())
                    .importClass(s.importClass())
                    .documentation("<html><body><b>" + JavaItems.esc(s.description()) + "</b><pre>"
                            + JavaItems.esc(preview.text()) + "</pre></body></html>")
                    .build());
        }
        return CompletableFuture.completedFuture(out);
    }
}
