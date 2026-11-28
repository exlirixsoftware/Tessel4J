package net.tessel.gallery.pages;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.tessel.gallery.Layouts;
import net.tessel.gallery.Page;
import net.tessel.laf.Severity;
import net.tessel.laf.Tessel;
import net.tessel.laf.TextStyle;
import net.tessel.laf.ButtonStyle;
import net.tessel.laf.components.DropDownButton;
import net.tessel.laf.components.NumberBox;
import net.tessel.laf.components.Snackbar;
import net.tessel.laf.components.TextBlock;
import net.tessel.laf.components.ToggleSwitch;
import net.tessel.laf.components.code.CaretStyle;
import net.tessel.laf.components.code.CodeEditor;
import net.tessel.laf.components.code.CodeTextArea;
import net.tessel.laf.components.code.FoldMarkerStyle;
import net.tessel.laf.components.code.Language;
import net.tessel.laf.components.code.MarkerSeverity;
import net.tessel.laf.components.code.Token;
import net.tessel.laf.components.code.TokenType;
import net.tessel.laf.components.code.autocompletion.CancellationToken;
import net.tessel.laf.components.code.autocompletion.CompletionContext;
import net.tessel.laf.components.code.autocompletion.CompletionItem;
import net.tessel.laf.components.code.autocompletion.CompletionProvider;
import net.tessel.laf.components.code.autocompletion.CompletionSettings;
import net.tessel.laf.components.code.autocompletion.CompletionSettingsDialog;
import net.tessel.laf.components.code.macro.Macro;
import net.tessel.laf.components.code.macro.MacroListener;
import net.tessel.laf.components.code.macro.MacroManager;
import net.tessel.laf.components.code.macro.MacroStep;
import net.tessel.laf.components.code.spelling.SpellCheckManager;

/** The {@link CodeEditor}: syntax highlighting, folding, minimap, error strip, multiple carets and autocomplete. */
public class CodeEditorPage extends Page {

    private static final String SAMPLE = """
            package demo;

            import java.util.List;

            /**
             * Sample class: try Ctrl+/, Ctrl+D, Alt+Up/Down, Ctrl+F, folding in the gutter.
             * Turn on the spell checker to see a mispelled word here and in the strings below.
             */
            @SuppressWarnings("unused")
            public final class Hello {
                private static final int ANSWER = 0x2A;
                private final double ratio = 3.14e-2;

                public static void main(String[] args) {
                    // TODO: type an extra ')' somewhere and watch the error strip (F2 jumps to problems)
                    List<String> names = List.of("Ada", "Linus", "Grace");
                    for (String n : names) {
                        if (n.length() > 3) {
                            System.out.println("Hello, " + n + '!');
                        }
                    }
                    String query = "SELECT * FROM users WHERE id = 1"; // Ctrl+Space inside offers SQL keywords
                    String greeting = "Helo wrld"; // teh quick brown fox
                    String block = \"""
                        Text blocks span
                        multiple lines
                        \""";
                    /* multi-line
                       comment */
                    char c = '\\n';
                }
            }
            """;

    private CompletionSettings completionSettings = CompletionSettings.defaults();
    private final Timer lint;

    public CodeEditorPage() {
        super("Code Editor", "A code editor with highlighting, folding, a minimap, an error strip, multiple carets and "
                + "autocomplete. It follows the Tessel theme and accent.");

        CodeEditor editor = new CodeEditor();
        editor.setLanguage("Java");
        editor.setText(SAMPLE);
        editor.setPreferredSize(new Dimension(600, 520));
        editor.getCompletionManager().register(new SqlKeywordProvider());

        // Gutter icons: click the column left of the line numbers to toggle a breakpoint.
        Icon breakpoint = new BreakpointIcon();
        editor.setIconColumnAlwaysVisible(true);
        editor.addGutterClickListener((line, iconArea, e) -> {
            if (iconArea && SwingUtilities.isLeftMouseButton(e) && !editor.removeLineIcon(line)) {
                editor.setLineIcon(line, breakpoint, "Breakpoint on line " + line + " (click to remove)");
            }
        });

        // Error strip: a small checker re-runs 400 ms after the last edit.
        lint = new Timer(400, e -> lint(editor));
        lint.setRepeats(false);
        editor.getTextArea().addEditListener(lint::restart);
        lint.restart();

        // Controls
        JComboBox<String> language = new JComboBox<>(editor.getLanguageRegistry().languages().stream()
                .map(Language::name).toArray(String[]::new));
        language.setSelectedItem(editor.getLanguage().name());
        language.addActionListener(e -> {
            editor.setLanguage((String) language.getSelectedItem());
            lint.restart();
        });
        JComboBox<CaretStyle> caret = new JComboBox<>(CaretStyle.values());
        caret.setSelectedItem(editor.getCaretStyle());
        caret.addActionListener(e -> editor.setCaretStyle((CaretStyle) caret.getSelectedItem()));
        JComboBox<FoldMarkerStyle> folds = new JComboBox<>(FoldMarkerStyle.values());
        folds.setSelectedItem(editor.getFoldMarkerStyle());
        folds.addActionListener(e -> editor.setFoldMarkerStyle((FoldMarkerStyle) folds.getSelectedItem()));

        ToggleSwitch minimap = new ToggleSwitch("Minimap", true);
        minimap.addItemListener(e -> editor.setMinimapVisible(minimap.isSelected()));
        ToggleSwitch whitespace = new ToggleSwitch("Whitespace", false);
        whitespace.addItemListener(e -> editor.setShowWhitespace(whitespace.isSelected()));
        ToggleSwitch readOnly = new ToggleSwitch("Read-only", false);
        readOnly.addItemListener(e -> editor.setReadOnly(readOnly.isSelected()));
        ToggleSwitch follow = new ToggleSwitch("Follow Tessel theme", true);
        follow.addItemListener(e -> {
            if (follow.isSelected()) {
                editor.setFollowTesselTheme(true);
            } else {
                // Pin the current colours; any Theme of your own works the same way.
                editor.setTheme(editor.getTheme());
            }
        });

        JButton open = new JButton("Open file...");
        open.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                Path file = chooser.getSelectedFile().toPath();
                CompletableFuture<Void> loading = editor.open(file);
                loading.whenComplete((v, error) -> {
                    if (error != null) {
                        Snackbar.show(this, "Could not open " + file.getFileName(), error.getMessage(), Severity.ERROR);
                    } else {
                        language.setSelectedItem(editor.getLanguage().name());
                        lint.restart();
                    }
                });
            }
        });
        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            if (editor.getDocumentModel().getPath() == null) {
                JFileChooser chooser = new JFileChooser();
                if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
                    return;
                }
                editor.saveAs(chooser.getSelectedFile().toPath());
            } else {
                editor.save();
            }
        });
        JButton completion = new JButton("Completion settings...");
        completion.addActionListener(e -> CompletionSettingsDialog.show(this, completionSettings, s -> {
            completionSettings = s;
            editor.getCompletionManager().setSettings(s);
        }, () -> editor.getCompletionManager().clearUsageHistory()));


        // Spell checker
        SpellCheckManager spelling = editor.getSpellCheckManager();
        ToggleSwitch spellSwitch = new ToggleSwitch("Spell check", false);
        spellSwitch.addItemListener(e -> spelling.setEnabled(spellSwitch.isSelected()));
        ToggleSwitch spellIdentifiers = new ToggleSwitch("Identifiers", false);
        spellIdentifiers.addItemListener(e ->
                spelling.setOptions(spelling.getOptions().withCheckIdentifiers(spellIdentifiers.isSelected())));
        JLabel spellCount = Tessel.label("", TextStyle.SECONDARY);
        spelling.addSpellCheckListener(m -> spellCount.setText(spelling.isEnabled()
                ? m.getMisspellings().size() + " misspelled (F7: next, right-click or Alt+Enter: fix)" : ""));

        // Macros
        MacroManager macros = editor.getMacroManager();
        JButton record = new JButton("Record macro");
        record.addActionListener(e -> macros.toggleRecording());
        JButton play = new JButton("Play");
        play.setEnabled(false);
        play.addActionListener(e -> macros.playLast());
        NumberBox times = new NumberBox(5, 1, 1000);
        times.setPreferredSize(new Dimension(130, times.getPreferredSize().height));
        JButton repeat = new JButton("Play x times");
        repeat.setEnabled(false);
        repeat.addActionListener(e -> macros.play(macros.getLastMacro(), (int) times.getValue()));
        JButton toEnd = new JButton("Until nothing changes");
        toEnd.setEnabled(false);
        toEnd.addActionListener(e -> macros.playUntilNoProgress(macros.getLastMacro()));
        JButton saveMacro = new JButton("Save...");
        saveMacro.setEnabled(false);
        saveMacro.addActionListener(e -> {
            String name = JOptionPane.showInputDialog(this, "Name of the macro:", "Save macro", JOptionPane.PLAIN_MESSAGE);
            if (name != null && !name.isBlank() && macros.getLastMacro() != null) {
                macros.saveMacro(name.strip(), macros.getLastMacro());
            }
        });
        DropDownButton saved = new DropDownButton("Saved macros");
        saved.setMenuSupplier(() -> {
            JPopupMenu menu = new JPopupMenu();
            for (Macro m : macros.getMacros()) {
                JMenuItem item = new JMenuItem(m.getName() + " (" + m.size() + " steps)");
                item.addActionListener(ev -> macros.play(m));
                menu.add(item);
            }
            if (menu.getComponentCount() == 0) {
                JMenuItem none = new JMenuItem("Nothing saved yet");
                none.setEnabled(false);
                menu.add(none);
            }
            return menu;
        });
        JLabel macroStatus = Tessel.label("Record some edits, then play them back (Ctrl+Shift+R / Ctrl+Shift+E).",
                TextStyle.SECONDARY);
        Runnable macroButtons = () -> {
            boolean recording = macros.isRecording();
            Tessel.style(record, recording ? ButtonStyle.DANGER : ButtonStyle.STANDARD);
            record.setText(recording ? "Stop recording" : "Record macro");
            boolean has = macros.getLastMacro() != null && !recording;
            play.setEnabled(has);
            repeat.setEnabled(has);
            toEnd.setEnabled(has);
            saveMacro.setEnabled(has);
        };
        macros.addMacroListener(new MacroListener() {
            @Override
            public void recordingStarted(MacroManager m) {
                macroStatus.setText("Recording... edit the text, then press Stop recording.");
                macroButtons.run();
            }

            @Override
            public void recordingStopped(MacroManager m, Macro macro) {
                macroStatus.setText(macro == null ? "Recording cancelled."
                        : "Recorded " + macro.size() + " steps: " + describe(macro));
                macroButtons.run();
            }
        });

        section("Editor", Layouts.stack(12,
                editor,
                Layouts.row(Layouts.field("Language", language), Layouts.field("Caret", caret),
                        Layouts.field("Fold markers", folds)),
                Layouts.row(minimap, whitespace, readOnly, follow),
                Layouts.row(open, save, completion)));

        section("Spell checker", Layouts.stack(12,
                Layouts.row(spellSwitch, spellIdentifiers),
                spellCount,
                new TextBlock("It checks comments, strings and plain text with the built-in English starter list "
                        + "(load a real dictionary with DictionarySpellChecker.fromFile or discover). "
                        + "Right-click a wavy word for suggestions, Ignore All and Add to Dictionary.",
                        TextStyle.CAPTION)));

        section("Macros", Layouts.stack(12,
                Layouts.row(record, play, times, repeat, toEnd, saveMacro, saved),
                macroStatus));

        section("Shortcuts", new TextBlock("""
                Ctrl+Space completion, Ctrl+Shift+Space signature help, Ctrl+/ comment, Ctrl+D duplicate line, \
                Alt+Up/Down move lines, Ctrl+F find, Ctrl+H replace, Ctrl+G go to line, F2 next problem, \
                Alt+Shift+Click add a caret, Alt+J select next occurrence, Ctrl+Shift+[ fold, Ctrl+Plus/Minus zoom. \
                Click the gutter icon column to toggle a breakpoint.""", TextStyle.SECONDARY));
    }

    /** A short description of a macro for the status line. */
    private static String describe(Macro macro) {
        StringBuilder sb = new StringBuilder();
        for (MacroStep step : macro.getSteps()) {
            if (sb.length() > 60) {
                sb.append(" ...");
                break;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(step.kind() == MacroStep.Kind.TYPE ? "type \"" + step.value() + "\"" : step.value().replace("code-", ""));
        }
        return sb.toString();
    }

    /** Demo checker for the error strip: unmatched brackets are errors, long lines warnings, TODO comments hints. */
    private static void lint(CodeEditor ed) {
        CodeTextArea a = ed.getTextArea();
        int lines = a.getLineCount();
        if (!"Java".equals(ed.getLanguage().name()) || lines > 20_000) {
            ed.clearProblems();
            return;
        }
        List<CodeEditor.Problem> found = new ArrayList<>();
        ArrayDeque<int[]> open = new ArrayDeque<>(); // {char, line, column}
        for (int line = 0; line < lines; line++) {
            String text = a.lineText(line);
            if (text.length() > 120) {
                found.add(new CodeEditor.Problem(line + 1, MarkerSeverity.WARNING,
                        "Line is " + text.length() + " characters long (limit 120)", 121, text.length() - 120));
            }
            for (Token t : a.getSyntaxHighlighter().getTokens(line)) {
                if (t.start() >= text.length()) {
                    continue;
                }
                char c = text.charAt(t.start());
                if (t.type().isComment()) {
                    String body = text.substring(t.start(), Math.min(text.length(), t.end()));
                    int at = Math.max(body.indexOf("TODO"), body.indexOf("FIXME"));
                    if (at >= 0) {
                        found.add(new CodeEditor.Problem(line + 1, MarkerSeverity.INFO, body.substring(at).strip(),
                                t.start() + at + 1, body.length() - at));
                    }
                } else if (t.type() == TokenType.BRACKET) {
                    if ("([{".indexOf(c) >= 0) {
                        open.push(new int[] {c, line, t.start()});
                    } else {
                        char expected = c == ')' ? '(' : c == ']' ? '[' : '{';
                        if (!open.isEmpty() && open.peek()[0] == expected) {
                            open.pop();
                        } else {
                            found.add(new CodeEditor.Problem(line + 1, MarkerSeverity.ERROR, "Unmatched '" + c + "'",
                                    t.start() + 1, 1));
                        }
                    }
                }
            }
        }
        for (int[] o : open) {
            found.add(new CodeEditor.Problem(o[1] + 1, MarkerSeverity.ERROR, "'" + (char) o[0] + "' is never closed",
                    o[2] + 1, 1));
        }
        ed.setProblems(found);
    }

    @Override
    public void removeNotify() {
        lint.stop();
        super.removeNotify();
    }

    /** A custom completion provider: SQL keywords inside Java strings that start with "SELECT". */
    private static final class SqlKeywordProvider implements CompletionProvider {
        private static final List<String> WORDS = List.of("SELECT", "FROM", "WHERE", "JOIN", "GROUP BY",
                "ORDER BY", "LIMIT", "AND", "OR", "NOT", "NULL", "INSERT", "UPDATE", "DELETE");

        @Override
        public String id() {
            return "gallery-sql";
        }

        @Override
        public int priority() {
            return 60;
        }

        @Override
        public boolean activeInStringsAndComments() {
            return true;
        }

        @Override
        public boolean isApplicable(CompletionContext ctx) {
            String line = ctx.text().substring(ctx.caret() - ctx.column(), ctx.caret());
            return ctx.insideString() && line.matches(".*\"\\s*SELECT\\b.*");
        }

        @Override
        public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
            return CompletableFuture.completedFuture(WORDS.stream()
                    .map(w -> CompletionItem.builder(w, CompletionItem.Kind.KEYWORD).detail("SQL").build()).toList());
        }
    }

    /** A red breakpoint dot (16 x 16; the gutter scales it to the line height). */
    private static final class BreakpointIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Tessel.palette().danger);
                g2.fillOval(x + 2, y + 2, 12, 12);
                g2.setColor(new Color(0, 0, 0, 60));
                g2.drawOval(x + 2, y + 2, 12, 12);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}
