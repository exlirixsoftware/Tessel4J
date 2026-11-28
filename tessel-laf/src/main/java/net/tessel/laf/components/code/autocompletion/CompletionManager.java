package net.tessel.laf.components.code.autocompletion;

import net.tessel.laf.components.code.CodeEditor;
import net.tessel.laf.components.code.CodeTextArea;
import net.tessel.laf.components.code.EditingLogic;
import net.tessel.laf.components.code.LexResult;
import net.tessel.laf.components.code.Lexer;
import net.tessel.laf.components.code.SyntaxHighlighter;
import net.tessel.laf.components.code.Token;
import net.tessel.laf.components.code.TokenType;
import java.awt.Component;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import javax.swing.AbstractAction;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.CaretEvent;
import javax.swing.event.CaretListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.Position;

/**
 * Completion for one {@link CodeEditor}: owns the providers, decides when to ask them, ranks
 * their items, shows the popup, accepts items, runs snippet sessions and signature help.
 * Obtain it with {@link CodeEditor#getCompletionManager()}.
 *
 * <p>Triggering: Ctrl+Space always (even with an empty prefix); automatically after typing an
 * identifier character (debounced, {@link CompletionSettings#autoTriggerDelayMs()}); at once
 * after a trigger character such as '.' or '@'. Never automatically inside strings or
 * comments, where Ctrl+Space offers only providers that opt in (word completion). While the
 * popup is open, typing filters it locally; providers are asked again only when the prefix is
 * deleted past its start or a trigger character is typed.</p>
 *
 * <p>Threading: everything here runs on the EDT; providers run on background threads with a
 * timeout, and results of superseded requests are discarded. When disabled, no key is
 * intercepted and the editor behaves exactly as without completion.</p>
 */
public final class CompletionManager {

    /** Action name of Ctrl+Space. */
    public static final String INVOKE_ACTION = "completion-invoke";
    /** Action name of Ctrl+Shift+Space. */
    public static final String SIGNATURE_ACTION = "completion-signature-help";

    private static final System.Logger LOG = System.getLogger(CompletionManager.class.getName());
    private static final int DOC_DELAY_MS = 220;
    private static final int LOCALITY_RADIUS = 3000;

    private static final class Session {
        final long id;
        final CompletionContext ctx;
        final CancellationToken token;
        final Anchor start;
        final List<CompletionRanker.Candidate> candidates = new ArrayList<>();
        final Map<String, CompletionProvider> providers = new HashMap<>();
        final Set<String> nearby;
        final SnippetFields.Range choiceRange;
        boolean done;
        /** Prefix of the last refilter; typing more resets a selection the user made. */
        String lastPrefix;

        Session(long id, CompletionContext ctx, CancellationToken token, Anchor start, Set<String> nearby,
                SnippetFields.Range choiceRange) {
            this.id = id;
            this.ctx = ctx;
            this.token = token;
            this.start = start;
            this.nearby = nearby;
            this.choiceRange = choiceRange;
        }
    }

    /**
     * Tracks the start of the typed prefix across edits. A {@link Position} placed exactly at
     * an insertion point moves past the inserted text, so the anchor sits on the character
     * before the prefix (offset 0 never moves).
     */
    private record Anchor(Position pos, int delta) {
        int getOffset() {
            return pos.getOffset() + delta;
        }
    }

    private Anchor anchor(int offset) throws BadLocationException {
        Document doc = area.getDocument();
        return offset == 0 ? new Anchor(doc.createPosition(0), 0) : new Anchor(doc.createPosition(offset - 1), 1);
    }

    private final CodeEditor editor;
    private final CodeTextArea area;
    private final List<CompletionProvider> providers = new CopyOnWriteArrayList<>();
    private final List<SignatureHelpProvider> signatureProviders = new CopyOnWriteArrayList<>();
    private final List<CompletionListener> listeners = new CopyOnWriteArrayList<>();
    private final Map<String, UsageHistory> histories = new HashMap<>();
    private final ProviderRunner runner = new ProviderRunner(ProviderRunner.DEFAULT_TIMEOUT_MS);
    private final CompletionRanker ranker = new CompletionRanker();
    private final DocumentWordProvider words = new DocumentWordProvider();
    private final SnippetEngine snippets = new SnippetEngine();
    private final CompletionPopup popup;
    private final SignatureHelpPopup signaturePopup;
    private final Timer autoTimer;
    private final Timer docTimer;
    private final Timer signatureTimer;
    private CompletionSettings settings = CompletionSettings.defaults();
    private Session session;
    private long sessionIds;
    private CancellationToken signatureToken;
    private SnippetSession snippet;
    private Window window;
    private boolean disposed;

    private final KeyListener keys = new KeyAdapter() {
        @Override
        public void keyPressed(KeyEvent e) {
            onKeyPressed(e);
        }

        @Override
        public void keyTyped(KeyEvent e) {
            onKeyTyped(e);
        }
    };
    private final CaretListener caretListener = this::onCaret;
    private final FocusListener focusListener = new FocusAdapter() {
        @Override
        public void focusLost(FocusEvent e) {
            Component other = e.getOppositeComponent();
            if (other != null && SwingUtilities.isDescendingFrom(other, popup.content())) {
                return;
            }
            hide();
            signaturePopup.hide();
        }
    };
    private final ComponentListener scrollListener = new ComponentAdapter() {
        @Override
        public void componentMoved(ComponentEvent e) {
            followCaret();
        }

        @Override
        public void componentResized(ComponentEvent e) {
            followCaret();
        }
    };
    private final ComponentListener windowListener = new ComponentAdapter() {
        @Override
        public void componentMoved(ComponentEvent e) {
            followCaret();
        }
    };
    private final PropertyChangeListener documentListener = this::onDocumentSwap;
    private final PropertyChangeListener languageListener = this::onLanguageChange;

    private void onDocumentSwap(java.beans.PropertyChangeEvent e) {
        hide();
        signaturePopup.hide();
        endSnippet();
        words.attach((Document) e.getNewValue());
    }

    private void onLanguageChange(java.beans.PropertyChangeEvent e) {
        hide();
        signaturePopup.hide();
        endSnippet();
    }

    /**
     * Creates the manager for an editor and installs the built-in providers. Called by
     * {@link CodeEditor}; applications use {@link CodeEditor#getCompletionManager()}.
     *
     * @param editor the editor
     */
    public CompletionManager(CodeEditor editor) {
        this(editor, true);
    }

    /**
     * Creates the manager for an editor.
     *
     * @param editor   the editor
     * @param builtIns whether to install the built-in providers
     */
    public CompletionManager(CodeEditor editor, boolean builtIns) {
        this.editor = Objects.requireNonNull(editor);
        this.area = editor.getTextArea();
        docTimer = new Timer(DOC_DELAY_MS, e -> loadDocumentation());
        docTimer.setRepeats(false);
        Timer docs = docTimer;
        popup = new CompletionPopup(area, this::acceptIndex, i -> docs.restart());
        signaturePopup = new SignatureHelpPopup(area);
        autoTimer = new Timer(settings.autoTriggerDelayMs(), e -> autoTrigger());
        autoTimer.setRepeats(false);
        signatureTimer = new Timer(80, e -> requestSignatureHelp(false));
        signatureTimer.setRepeats(false);
        words.attach(area.getDocument());
        area.addKeyListener(keys);
        area.addCaretListener(caretListener);
        area.addFocusListener(focusListener);
        area.addComponentListener(scrollListener);
        area.addPropertyChangeListener("document", documentListener);
        editor.addPropertyChangeListener("language", languageListener);
        InputMap im = area.getInputMap(JComponent.WHEN_FOCUSED);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK), INVOKE_ACTION);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
                SIGNATURE_ACTION);
        area.getActionMap().put(INVOKE_ACTION, action(this::trigger));
        area.getActionMap().put(SIGNATURE_ACTION, action(() -> requestSignatureHelp(true)));
        if (builtIns) {
            JavaCompletionSupport.installBuiltIns(this, JdkIndex.shared());
        }
    }

    private static AbstractAction action(Runnable r) {
        return new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        };
    }

    // ------------------------------------------------------------------ public API

    /**
     * Registers a provider (it serves the languages it declares).
     *
     * @param provider the provider
     */
    public void register(CompletionProvider provider) {
        providers.add(Objects.requireNonNull(provider));
    }

    /**
     * Removes a provider.
     *
     * @param provider the provider
     */
    public void unregister(CompletionProvider provider) {
        providers.remove(provider);
    }

    /**
     * Returns the registered providers.
     *
     * @return a snapshot
     */
    public List<CompletionProvider> getProviders() {
        return List.copyOf(providers);
    }

    /**
     * Registers a signature-help provider.
     *
     * @param provider the provider
     */
    public void registerSignatureHelpProvider(SignatureHelpProvider provider) {
        signatureProviders.add(Objects.requireNonNull(provider));
    }

    /**
     * Removes a signature-help provider.
     *
     * @param provider the provider
     */
    public void unregisterSignatureHelpProvider(SignatureHelpProvider provider) {
        signatureProviders.remove(provider);
    }

    /**
     * Returns the current settings.
     *
     * @return the settings
     */
    public CompletionSettings getSettings() {
        return settings;
    }

    /**
     * Applies settings immediately.
     *
     * @param s the settings
     */
    public void setSettings(CompletionSettings s) {
        settings = Objects.requireNonNull(s);
        autoTimer.setInitialDelay(s.autoTriggerDelayMs());
        autoTimer.setDelay(s.autoTriggerDelayMs());
        if (!s.enabled()) {
            hide();
            signaturePopup.hide();
            endSnippet();
        }
    }

    /**
     * Turns completion on or off.
     *
     * @param enabled {@code false} to restore the editor's plain behaviour
     */
    public void setEnabled(boolean enabled) {
        setSettings(settings.withEnabled(enabled));
    }

    /**
     * Returns whether completion is enabled.
     *
     * @return the flag
     */
    public boolean isEnabled() {
        return settings.enabled();
    }

    /**
     * Sets the auto-trigger debounce delay.
     *
     * @param ms milliseconds (default 150)
     */
    public void setAutoTriggerDelay(int ms) {
        setSettings(settings.withAutoTriggerDelay(ms));
    }

    /**
     * Sets the minimum identifier length for automatic opening.
     *
     * @param n characters (default 1)
     */
    public void setMinPrefixLength(int n) {
        setSettings(settings.withMinPrefixLength(n));
    }

    /**
     * Sets the maximum number of items shown.
     *
     * @param n items (default 200)
     */
    public void setMaxResults(int n) {
        setSettings(settings.withMaxResults(n));
    }

    /**
     * Sets the per-provider timeout.
     *
     * @param ms milliseconds (default 500)
     */
    public void setProviderTimeout(long ms) {
        runner.setTimeoutMs(ms);
    }

    /**
     * Adds a listener for shown / accepted / cancelled events.
     *
     * @param l the listener
     */
    public void addCompletionListener(CompletionListener l) {
        listeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a listener.
     *
     * @param l the listener
     */
    public void removeCompletionListener(CompletionListener l) {
        listeners.remove(l);
    }

    /**
     * Returns the document-word provider (e.g. to share words between editors with
     * {@link DocumentWordProvider#setOtherSources}).
     *
     * @return the provider
     */
    public DocumentWordProvider getWordProvider() {
        return words;
    }

    /**
     * Returns the snippet registry.
     *
     * @return the engine
     */
    public SnippetEngine getSnippetEngine() {
        return snippets;
    }

    /**
     * Returns the usage history of a language.
     *
     * @param language language name
     * @return the history (loaded on first use)
     */
    public UsageHistory getUsageHistory(String language) {
        return histories.computeIfAbsent(language, UsageHistory::forLanguage);
    }

    /** Clears the usage history of the current language. */
    public void clearUsageHistory() {
        getUsageHistory(language()).clear();
    }

    /** Opens completion at the caret (Ctrl+Space), even with an empty prefix. */
    public void trigger() {
        if (settings.enabled() && !disposed) {
            autoTimer.stop();
            startSession(CompletionContext.TriggerKind.INVOKED, '\0');
        }
    }

    /** Closes the completion popup (signature help and snippets are not affected). */
    public void hide() {
        boolean was = session != null && (popup.isVisible() || !session.done);
        cancelSession();
        popup.hide();
        detachWindow();
        if (was) {
            for (CompletionListener l : listeners) {
                l.cancelled();
            }
        }
    }

    /**
     * Returns whether the completion popup is visible.
     *
     * @return {@code true} if showing
     */
    public boolean isShowing() {
        return popup.isVisible();
    }

    /**
     * Returns whether signature help is visible.
     *
     * @return {@code true} if showing
     */
    public boolean isSignatureHelpShowing() {
        return signaturePopup.isVisible();
    }

    /**
     * Returns the signature help currently shown.
     *
     * @return the help, if visible
     */
    public Optional<SignatureHelp> currentSignatureHelp() {
        return signaturePopup.isVisible() ? Optional.ofNullable(signaturePopup.help()) : Optional.empty();
    }

    /**
     * Returns the items currently listed, best first.
     *
     * @return the items (empty when hidden)
     */
    public List<CompletionItem> getVisibleItems() {
        if (!popup.isVisible()) {
            return List.of();
        }
        List<CompletionItem> out = new ArrayList<>();
        for (CompletionRanker.Ranked r : popup.items()) {
            out.add(r.item());
        }
        return out;
    }

    /**
     * Returns the selected item.
     *
     * @return the item, if the popup is visible
     */
    public Optional<CompletionItem> getSelectedItem() {
        CompletionRanker.Ranked r = popup.isVisible() ? popup.selected() : null;
        return Optional.ofNullable(r == null ? null : r.item());
    }

    /** Accepts the selected item, as Enter does. */
    public void acceptSelected() {
        accept(popup.selected(), '\0');
    }

    /**
     * Returns the active snippet session.
     *
     * @return the session, if a snippet is being filled in
     */
    public Optional<SnippetSession> getSnippetSession() {
        return Optional.ofNullable(snippet != null && snippet.isActive() ? snippet : null);
    }

    /**
     * Inserts a snippet at the caret (replacing the selection) and starts navigating its
     * placeholders.
     *
     * @param snippetText snippet syntax, see {@link SnippetParser}
     */
    public void insertSnippet(String snippetText) {
        int s = area.getSelectionStart();
        int e = area.getSelectionEnd();
        insertSnippetAt(snippetText, s, e, null);
    }

    /** Removes all listeners and stops background work. */
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        hide();
        signaturePopup.hide();
        endSnippet();
        autoTimer.stop();
        docTimer.stop();
        signatureTimer.stop();
        area.removeKeyListener(keys);
        area.removeCaretListener(caretListener);
        area.removeFocusListener(focusListener);
        area.removeComponentListener(scrollListener);
        area.removePropertyChangeListener("document", documentListener);
        editor.removePropertyChangeListener("language", languageListener);
        area.getInputMap(JComponent.WHEN_FOCUSED).remove(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK));
        area.getInputMap(JComponent.WHEN_FOCUSED).remove(
                KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
        area.getActionMap().remove(INVOKE_ACTION);
        area.getActionMap().remove(SIGNATURE_ACTION);
        words.attach(null);
        for (UsageHistory h : histories.values()) {
            h.saveAsync();
        }
        runner.close();
        listeners.clear();
    }

    // ------------------------------------------------------------------ context

    private String language() {
        return editor.getLanguage().name();
    }

    /**
     * Builds the context for the current caret position.
     *
     * @param kind    trigger kind
     * @param trigger trigger character or '\0'
     * @return the context snapshot
     */
    public CompletionContext buildContext(CompletionContext.TriggerKind kind, char trigger) {
        String text = area.getText();
        int caret = Math.min(area.getCaretPosition(), text.length());
        int start = caret;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start - 1))) {
            start--;
        }
        int line = area.lineOf(caret);
        int lineStart = area.lineStart(line);
        String before = text.substring(Math.min(lineStart, caret), caret);
        SyntaxHighlighter sh = area.getSyntaxHighlighter();
        Lexer lexer = sh.getLexer();
        LexResult lr = lexer.tokenizeLine(before, sh.getStartState(line));
        String tokenText = "";
        TokenType tokenType = null;
        boolean inString = false;
        boolean inComment = false;
        if (!lr.tokens().isEmpty()) {
            Token last = lr.tokens().get(lr.tokens().size() - 1);
            tokenText = before.substring(last.start(), Math.min(before.length(), last.end()));
            tokenType = last.type();
            if (tokenType == TokenType.STRING || tokenType == TokenType.CHAR) {
                char q = tokenType == TokenType.STRING ? '"' : '\'';
                boolean textBlock = tokenText.startsWith("\"\"\"");
                inString = textBlock ? lr.endState() != Lexer.INITIAL_STATE : !closedLiteral(tokenText, q);
            } else if (tokenType.isComment()) {
                inComment = lr.endState() != Lexer.INITIAL_STATE || tokenText.startsWith("//")
                        || tokenText.startsWith("/*") && !tokenText.endsWith("*/")
                        || !tokenText.startsWith("/") && !tokenText.endsWith("*/");
            }
        } else if (lr.endState() != Lexer.INITIAL_STATE && caret > lineStart) {
            inComment = true;
        }
        Path file = editor.getDocumentModel().getPath();
        return new CompletionContext(text, caret, line, caret - lineStart, text.substring(start, caret), start,
                tokenText, tokenType, inString, inComment, language(), kind, trigger, file);
    }

    private static boolean closedLiteral(String s, char q) {
        if (s.length() < 2 || s.charAt(s.length() - 1) != q) {
            return false;
        }
        int backslashes = 0;
        for (int i = s.length() - 2; i > 0 && s.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return backslashes % 2 == 0;
    }

    private List<CompletionProvider> activeProviders(CompletionContext ctx) {
        List<CompletionProvider> out = new ArrayList<>();
        for (CompletionProvider p : providers) {
            if (!settings.snippetsEnabled() && SnippetProvider.ID.equals(p.id())) {
                continue;
            }
            if (!p.languages().isEmpty() && !p.languages().contains(ctx.languageId())) {
                continue;
            }
            if (ctx.insideStringOrComment() && !p.activeInStringsAndComments()) {
                continue;
            }
            try {
                if (p.isApplicable(ctx)) {
                    out.add(p);
                }
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "isApplicable failed for " + p.id(), e);
            }
        }
        return out;
    }

    /**
     * After a trigger character, providers registered for it (members after '.') replace the
     * generic word provider, which they fall back to themselves when they cannot resolve the
     * receiver; this keeps words from flashing up before the members arrive.
     */
    private static List<CompletionProvider> preferTriggerProviders(CompletionContext ctx, List<CompletionProvider> active) {
        char before = ctx.charBeforePrefix();
        boolean triggered = active.stream().anyMatch(p -> p.triggerCharacters().contains(before));
        if (!triggered || ctx.insideStringOrComment()) {
            return active;
        }
        List<CompletionProvider> out = new ArrayList<>(active);
        out.removeIf(p -> p instanceof DocumentWordProvider);
        return out;
    }

    private boolean isTriggerCharacter(char c) {
        String lang = language();
        for (CompletionProvider p : providers) {
            if ((p.languages().isEmpty() || p.languages().contains(lang)) && p.triggerCharacters().contains(c)) {
                return true;
            }
        }
        return false;
    }

    private Rectangle caretRect() {
        try {
            Rectangle2D r = area.modelToView2D(area.getCaretPosition());
            return r == null ? null : r.getBounds();
        } catch (BadLocationException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ sessions

    private void startSession(CompletionContext.TriggerKind kind, char trigger) {
        if (area.getMultiCaret().hasSecondary() || !area.isEditable()) {
            return;
        }
        CompletionContext ctx = buildContext(kind, trigger);
        List<CompletionProvider> active = preferTriggerProviders(ctx, activeProviders(ctx));
        cancelSession();
        if (active.isEmpty()) {
            popup.hide();
            return;
        }
        Anchor start;
        try {
            start = anchor(ctx.prefixStart());
        } catch (BadLocationException e) {
            return;
        }
        Session s = new Session(++sessionIds, ctx, new CancellationToken(), start,
                CompletionRanker.nearbyIdentifiers(ctx.text(), ctx.caret(), LOCALITY_RADIUS), null);
        for (CompletionProvider p : active) {
            s.providers.put(p.id(), p);
        }
        session = s;
        if (kind == CompletionContext.TriggerKind.INVOKED) {
            showItems(List.of(), true);
        }
        runner.run(ctx, active, s.token,
                r -> SwingUtilities.invokeLater(() -> onResult(s, r)),
                () -> SwingUtilities.invokeLater(() -> onDone(s)));
    }

    private void onResult(Session s, ProviderRunner.Result r) {
        if (session != s || s.token.isCancelled()) {
            return;
        }
        for (CompletionItem item : r.items()) {
            s.candidates.add(new CompletionRanker.Candidate(item, r.provider().id(), r.provider().priority()));
        }
        refilter();
    }

    private void onDone(Session s) {
        if (session != s) {
            return;
        }
        s.done = true;
        refilter();
    }

    private void cancelSession() {
        if (session != null) {
            session.token.cancel();
            session = null;
        }
        docTimer.stop();
    }

    private void refilter() {
        Session s = session;
        if (s == null) {
            return;
        }
        if (s.choiceRange != null) {
            return;
        }
        int start = s.start.getOffset();
        int caret = area.getCaretPosition();
        if (caret < start) {
            // the prefix was deleted past its start: ask again for the new position
            hide();
            if (settings.autoTrigger() && caret > 0 && Character.isJavaIdentifierPart(area.charAt(caret - 1))) {
                autoTimer.restart();
            }
            return;
        }
        String prefix = area.textBetween(start, caret);
        if (!prefix.equals(s.lastPrefix)) {
            s.lastPrefix = prefix;
            popup.clearUserChoice(); // the best match for the new prefix goes to the top
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (!Character.isJavaIdentifierPart(prefix.charAt(i))) {
                hide();
                return;
            }
        }
        if (s.ctx.prefix().isEmpty() && !prefix.isEmpty() && !s.ctx.afterDot() && !s.ctx.afterAt()) {
            // providers that need a first character (JDK types) have not been asked yet
            startSession(s.ctx.triggerKind() == CompletionContext.TriggerKind.INVOKED
                    ? CompletionContext.TriggerKind.INVOKED : CompletionContext.TriggerKind.TYPING, '\0');
            return;
        }
        List<CompletionRanker.Ranked> ranked = ranker.rank(s.candidates, new CompletionRanker.Query(prefix,
                settings.caseSensitive(), settings.maxResults(), s.ctx.afterDot(), s.ctx.afterAt(), s.nearby,
                getUsageHistory(s.ctx.languageId())));
        if (ranked.isEmpty()) {
            if (s.done) {
                hide();
            } else if (popup.isVisible()) {
                showItems(ranked, true);
            }
            return;
        }
        showItems(ranked, !s.done);
    }

    private void showItems(List<CompletionRanker.Ranked> items, boolean loading) {
        Rectangle caret = caretRect();
        if (caret == null) {
            return;
        }
        // late provider results keep only a selection the user made; otherwise the top item is selected
        CompletionRanker.Ranked sel = popup.isVisible() && popup.userChose() ? popup.selected() : null;
        popup.show(items, loading, caret, area.getTheme(), area.getFont(), sel != null ? sel.item().label() : null);
        attachWindow();
        if (!items.isEmpty()) {
            docTimer.restart();
            List<CompletionItem> shown = new ArrayList<>();
            for (CompletionRanker.Ranked r : items) {
                shown.add(r.item());
            }
            for (CompletionListener l : listeners) {
                l.shown(shown);
            }
        }
    }

    private void autoTrigger() {
        if (!settings.enabled() || !settings.autoTrigger() || disposed || !area.isFocusOwner() && !area.isShowing()) {
            return;
        }
        if (snippet != null && snippet.isActive()) {
            return; // Tab moves between placeholders; Ctrl+Space still opens completion
        }
        CompletionContext ctx = buildContext(CompletionContext.TriggerKind.TYPING, '\0');
        if (ctx.insideStringOrComment() || ctx.prefix().length() < Math.max(1, settings.minPrefixLength())) {
            return;
        }
        startSession(CompletionContext.TriggerKind.TYPING, '\0');
    }

    private void followCaret() {
        if (popup.isVisible()) {
            Rectangle r = caretRect();
            if (r == null || !area.getVisibleRect().intersects(r)) {
                hide();
            } else {
                popup.reanchor(r);
            }
        }
        if (signaturePopup.isVisible()) {
            signaturePopup.hide();
        }
    }

    private void attachWindow() {
        Window w = SwingUtilities.getWindowAncestor(area);
        if (w != window) {
            detachWindow();
            window = w;
            if (w != null) {
                w.addComponentListener(windowListener);
            }
        }
    }

    private void detachWindow() {
        if (window != null) {
            window.removeComponentListener(windowListener);
            window = null;
        }
    }

    // ------------------------------------------------------------------ keys and caret

    private void onKeyPressed(KeyEvent e) {
        if (!settings.enabled()) {
            return;
        }
        int code = e.getKeyCode();
        int mods = e.getModifiersEx() & (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK
                | InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
        boolean plain = mods == 0;
        if (popup.isVisible() && plain) {
            boolean handled = true;
            switch (code) {
                case KeyEvent.VK_UP -> popup.move(-1);
                case KeyEvent.VK_DOWN -> popup.move(1);
                case KeyEvent.VK_PAGE_UP -> popup.move(-CompletionPopup.MAX_ROWS);
                case KeyEvent.VK_PAGE_DOWN -> popup.move(CompletionPopup.MAX_ROWS);
                case KeyEvent.VK_HOME -> popup.move(Integer.MIN_VALUE);
                case KeyEvent.VK_END -> popup.move(Integer.MAX_VALUE);
                case KeyEvent.VK_ENTER, KeyEvent.VK_TAB -> accept(popup.selected(), '\0');
                case KeyEvent.VK_ESCAPE -> hide();
                default -> handled = false;
            }
            if (handled) {
                e.consume();
                return;
            }
        }
        if (popup.isVisible() && (code == KeyEvent.VK_BACK_SPACE || code == KeyEvent.VK_DELETE)) {
            SwingUtilities.invokeLater(this::refilter);
        }
        if (signaturePopup.isVisible() && !popup.isVisible() && plain) {
            if (code == KeyEvent.VK_ESCAPE) {
                signaturePopup.hide();
                e.consume();
                return;
            }
            SignatureHelp h = signaturePopup.help();
            if ((code == KeyEvent.VK_UP || code == KeyEvent.VK_DOWN) && h != null && h.signatures().size() > 1) {
                signaturePopup.cycle(code == KeyEvent.VK_UP ? -1 : 1, caretRect());
                e.consume();
                return;
            }
        }
        if (snippet != null && snippet.isActive() && !popup.isVisible()) {
            if (code == KeyEvent.VK_TAB && plain) {
                snippet.next();
                e.consume();
            } else if (code == KeyEvent.VK_TAB && mods == InputEvent.SHIFT_DOWN_MASK) {
                snippet.previous();
                e.consume();
            } else if (code == KeyEvent.VK_ESCAPE && plain) {
                snippet.end();
                e.consume();
            } else if (code == KeyEvent.VK_ENTER && plain) {
                snippet.finish();
                e.consume();
            }
        }
    }

    private void onKeyTyped(KeyEvent e) {
        if (!settings.enabled() || e.isConsumed()) {
            return;
        }
        char c = e.getKeyChar();
        int mods = e.getModifiersEx();
        boolean ctrl = (mods & InputEvent.CTRL_DOWN_MASK) != 0;
        boolean alt = (mods & InputEvent.ALT_DOWN_MASK) != 0;
        if (c == KeyEvent.CHAR_UNDEFINED || c < 0x20 || c == 0x7F || (mods & InputEvent.META_DOWN_MASK) != 0
                || ctrl != alt) {
            return;
        }
        if (popup.isVisible() && session != null && session.choiceRange == null) {
            CompletionRanker.Ranked sel = popup.selected();
            if (sel != null && sel.item().commitCharacters().contains(c)) {
                accept(sel, c);
            }
        } else if (popup.isVisible() && session != null && session.choiceRange != null) {
            hide();
        }
        SwingUtilities.invokeLater(() -> afterTyped(c));
    }

    private void afterTyped(char c) {
        if (!settings.enabled() || disposed) {
            return;
        }
        if (area.getMultiCaret().hasSecondary()) {
            hide();
            return;
        }
        if (c == '(' || c == ',' || c == ')') {
            requestSignatureHelp(false);
        } else if (signaturePopup.isVisible()) {
            signatureTimer.restart();
        }
        if (session != null) {
            if (Character.isJavaIdentifierPart(c)) {
                refilter();
                return;
            }
            if (isTriggerCharacter(c)) {
                startSession(CompletionContext.TriggerKind.TRIGGER_CHARACTER, c);
                return;
            }
            hide();
        }
        if (isTriggerCharacter(c)) {
            CompletionContext ctx = buildContext(CompletionContext.TriggerKind.TRIGGER_CHARACTER, c);
            if (!ctx.insideStringOrComment()) {
                startSession(CompletionContext.TriggerKind.TRIGGER_CHARACTER, c);
            }
            return;
        }
        if (Character.isJavaIdentifierPart(c) && settings.autoTrigger()) {
            autoTimer.restart();
        }
    }

    private void onCaret(CaretEvent e) {
        Session s = session;
        if (s != null && popup.isVisible()) {
            int dot = e.getDot();
            if (s.choiceRange != null) {
                if (dot < s.choiceRange.start() || dot > s.choiceRange.end()) {
                    hide();
                }
            } else {
                int start = s.start.getOffset();
                String between = dot >= start ? area.textBetween(start, dot) : null;
                if (between == null || !between.chars().allMatch(Character::isJavaIdentifierPart)) {
                    hide();
                } else {
                    popup.reanchor(caretRect());
                }
            }
        }
        if (signaturePopup.isVisible()) {
            signatureTimer.restart();
        }
    }

    // ------------------------------------------------------------------ accepting

    private void acceptIndex(int index) {
        accept(popup.itemAt(index), '\0');
    }

    private void accept(CompletionRanker.Ranked r, char commit) {
        Session s = session;
        if (s == null || r == null) {
            return;
        }
        CompletionItem item = r.item();
        int caret = area.getCaretPosition();
        int len = area.getDocument().getLength();
        int start;
        int end;
        if (s.choiceRange != null) {
            start = s.choiceRange.start();
            end = s.choiceRange.end();
        } else {
            start = item.replaceStart() >= 0 ? Math.min(item.replaceStart(), caret) : s.start.getOffset();
            end = caret;
            while (end < len && Character.isJavaIdentifierPart(area.charAt(end))) {
                end++;
            }
        }
        cancelSession();
        popup.hide();
        detachWindow();
        String insert = item.insertText();
        boolean asSnippet = item.insertFormat() == CompletionItem.InsertFormat.SNIPPET;
        if (commit == '(' && (item.kind() == CompletionItem.Kind.METHOD || item.kind() == CompletionItem.Kind.CONSTRUCTOR)) {
            insert = item.label();
            asSnippet = false;
        }
        if (asSnippet && !settings.snippetsEnabled()) {
            insert = SnippetParser.parse(insert).text();
            asSnippet = false;
        }
        int from = start;
        int to = end;
        if (asSnippet) {
            insertSnippetAt(insert, from, to, item);
        } else {
            String text = insert;
            int[] base = {from};
            area.runAsSingleEdit(() -> base[0] = applyEdits(item, from, to, text));
            area.setCaretPosition(Math.min(base[0] + text.length(), area.getDocument().getLength()));
        }
        recordUsage(item);
        for (CompletionListener l : listeners) {
            l.accepted(item);
        }
        if ((item.kind() == CompletionItem.Kind.METHOD || item.kind() == CompletionItem.Kind.CONSTRUCTOR)
                && insert.contains("(")) {
            SwingUtilities.invokeLater(() -> requestSignatureHelp(false));
        }
    }

    private void insertSnippetAt(String snippetText, int start, int end, CompletionItem item) {
        endSnippet();
        int line = area.lineOf(start);
        String indent = EditingLogic.leadingWhitespace(area.lineText(line));
        SnippetParser.ParsedSnippet ps = SnippetParser.parse(snippetText, indent, area.getIndentUnit());
        int[] base = {start};
        area.runAsSingleEdit(() -> base[0] = applyEdits(item, start, end, ps.text()));
        snippet = new SnippetSession(area, ps, base[0], ended -> {
            if (snippet == ended) {
                snippet = null;
            }
        }, this::showChoices);
        if (!snippet.isActive()) {
            snippet = null;
        }
    }

    /** Replaces [start, end) by text, applies additional edits and the import; returns the new start. */
    private int applyEdits(CompletionItem item, int start, int end, String text) {
        Document doc = area.getDocument();
        int base = start;
        try {
            doc.remove(start, end - start);
            doc.insertString(start, text, null);
            if (item != null) {
                List<TextEdit> edits = new ArrayList<>(item.additionalEdits());
                edits.sort(Comparator.comparingInt(TextEdit::start).reversed());
                for (TextEdit te : edits) {
                    if (te.end() <= start) {
                        doc.remove(te.start(), te.end() - te.start());
                        doc.insertString(te.start(), te.text(), null);
                        base += te.text().length() - (te.end() - te.start());
                    }
                }
                if (item.importClass() != null) {
                    Optional<TextEdit> imp = ImportInserter.importEdit(area.getText(), item.importClass());
                    if (imp.isPresent() && imp.get().end() <= base) {
                        TextEdit te = imp.get();
                        doc.remove(te.start(), te.end() - te.start());
                        doc.insertString(te.start(), te.text(), null);
                        base += te.text().length() - (te.end() - te.start());
                    }
                }
            }
        } catch (BadLocationException e) {
            LOG.log(System.Logger.Level.WARNING, "could not apply completion", e);
        }
        return base;
    }

    private void recordUsage(CompletionItem item) {
        UsageHistory h = getUsageHistory(language());
        h.record(item);
        h.saveAsync();
    }

    private void endSnippet() {
        if (snippet != null) {
            SnippetSession s = snippet;
            snippet = null;
            s.end();
        }
    }

    /** Offers the choices of a snippet choice placeholder in the popup. */
    private void showChoices(SnippetFields.Range range) {
        if (!settings.enabled() || range.choices().isEmpty()) {
            return;
        }
        cancelSession();
        CompletionContext ctx = buildContext(CompletionContext.TriggerKind.INVOKED, '\0');
        Anchor start;
        try {
            start = anchor(range.start());
        } catch (BadLocationException e) {
            return;
        }
        Session s = new Session(++sessionIds, ctx, new CancellationToken(), start, Set.of(), range);
        s.done = true;
        List<CompletionRanker.Ranked> items = new ArrayList<>();
        for (String choice : range.choices()) {
            CompletionItem item = CompletionItem.builder(choice.isEmpty() ? "(none)" : choice, CompletionItem.Kind.TEXT)
                    .insertText(choice).detail("choice").build();
            items.add(new CompletionRanker.Ranked(item, "snippet-choice", 0, new int[0]));
        }
        session = s;
        showItems(items, false);
    }

    // ------------------------------------------------------------------ documentation

    private void loadDocumentation() {
        Session s = session;
        CompletionRanker.Ranked r = popup.selected();
        if (s == null || r == null || !popup.isVisible()) {
            return;
        }
        if (!settings.showDocumentation()) {
            popup.setDocumentation(null, area.getTheme());
            return;
        }
        CompletionProvider p = s.providers.get(r.providerId());
        if (p == null) {
            popup.setDocumentation(r.item().documentation(), area.getTheme());
            return;
        }
        CompletionItem item = r.item();
        CompletableFuture.supplyAsync(() -> {
            try {
                return p.resolveDocumentation(item);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "documentation failed for " + p.id(), e);
                return Optional.<String>empty();
            }
        }, runner.executor()).orTimeout(1, TimeUnit.SECONDS).whenComplete((doc, err) -> SwingUtilities.invokeLater(() -> {
            CompletionRanker.Ranked now = popup.selected();
            if (session == s && now != null && now.item() == item) {
                popup.setDocumentation(err == null ? doc.orElse(null) : null, area.getTheme());
            }
        }));
    }

    // ------------------------------------------------------------------ signature help

    private void requestSignatureHelp(boolean manual) {
        if (!settings.enabled() || disposed || signatureProviders.isEmpty()) {
            return;
        }
        if (signatureToken != null) {
            signatureToken.cancel();
        }
        CompletionContext ctx = buildContext(CompletionContext.TriggerKind.INVOKED, '\0');
        if (ctx.insideStringOrComment()) {
            signaturePopup.hide();
            return;
        }
        Optional<ActiveParameter.Call> call = ActiveParameter.find(ctx.text(), ctx.caret());
        if (call.isEmpty()) {
            signaturePopup.hide();
            return;
        }
        CancellationToken token = new CancellationToken();
        signatureToken = token;
        String lang = ctx.languageId();
        List<SignatureHelpProvider> ps = signatureProviders.stream()
                .filter(p -> p.languages().isEmpty() || p.languages().contains(lang)).toList();
        if (ps.isEmpty()) {
            return;
        }
        SignatureHelpProvider p = ps.get(0);
        int paren = call.get().openParen();
        CompletableFuture.supplyAsync(() -> p.signatureHelp(ctx, token), runner.executor())
                .thenCompose(f -> f)
                .orTimeout(ProviderRunner.DEFAULT_TIMEOUT_MS * 2, TimeUnit.MILLISECONDS)
                .whenComplete((help, err) -> SwingUtilities.invokeLater(() -> {
                    if (token.isCancelled() || signatureToken != token) {
                        return;
                    }
                    if (err != null || help == null || help.isEmpty()) {
                        if (err != null) {
                            LOG.log(System.Logger.Level.INFO, "signature help failed", err);
                        }
                        signaturePopup.hide();
                        return;
                    }
                    signaturePopup.show(help.get(), paren, caretRect(), area.getTheme(), area.getFont());
                }));
    }
}
