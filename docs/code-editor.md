# Code Editor

`CodeEditor` is a code editor component for Tessel4J: a single `JPanel` in pure Java 17+ Swing with no third-party
libraries. It follows the Tessel theme and accent (see "Theming"), is framed by the rounded outline of the other
Tessel inputs, and the gallery's **Code Editor** page shows it with all its features.

## Architecture overview

- **`CodeEditor`**: the public facade. It wraps a `JScrollPane` (with `CodeTextArea` and a `LineNumberGutter` row header), an inline `FindReplacePanel` and a `StatusBar`.
- **`CodeTextArea`** (`JTextArea` over a `PlainDocument`) uses a custom UI delegate (`CodeTextAreaUI`) that installs **one custom `View` (`CodeView`)**. The view paints only the clipped rows, takes token colours from a cache, and maps model↔view with folded lines skipped.
- **Highlighting never touches the document.** There are no `setCharacterAttributes` calls, so style changes can't enter undo history and typing doesn't flicker. `SyntaxHighlighter` keeps a per-line token cache with the lexer state at each line's start and end.
- **Incremental lexing:** after an edit, lines are re-lexed until the start state matches the old one (usually one line). If that hasn't happened within 1,000 lines, a `SwingWorker` finishes the job on a text snapshot. Lines that get painted before then are lexed on demand, visible region first.
- **The lexing layer has no Swing dependency** (`Lexer`, `JavaLexer`, `PlainTextLexer`, `Token`, `TokenType`, `LexResult`, `EditingLogic`, `SearchOptions`), so it can be unit-tested on its own.
- **`FoldModel`** builds brace regions from the highlighter's per-line brace list, so braces inside strings and comments are ignored. Collapsed folds are anchored with `Position`s.
- **`EditorUndoManager`** groups typing by word and runs of spaces, groups delete runs, and turns multi-step commands into one step (`beginCompound`/`endCompound`).
- **`EditorActions`** binds all keys through `InputMap`/`ActionMap`, plus a private `Keymap` default action for typed characters (auto-close, skip-over, dedent).
- **`DocumentModel`** holds the path, charset, BOM, line separator and dirty flag, and does blocking I/O. `CodeEditor` runs that I/O in `SwingWorker`s.
- **`Theme`** (record) and **`ThemeManager`** (one instance per app, with listeners) provide the colours. There's no static mutable state anywhere except the read-only JDK class index shared by all editors, and `dispose()` removes every listener.
- **`macro.MacroManager`** (one per editor, `getMacroManager()`) records the typed characters and editor actions into an immutable `Macro` and plays them back. See "Macros".
- **`spelling.SpellCheckManager`** (one per editor, `getSpellCheckManager()`) underlines misspelled words through a second squiggle model of the text area and offers suggestions. See "Spell checker".
- **`autocompletion.CompletionManager`** (one per editor, `getCompletionManager()`) adds autocomplete, snippets and signature help through pluggable `CompletionProvider`s. See "Autocomplete".

## Assumptions

1. **JDK 17+, `javac` only.** Swing documents always use `\n` internally. The original separator (LF/CRLF/CR) and BOM are remembered and written back on save.
2. **Charset.** Files decode as UTF-8 by default (UTF-16 if a BOM says so). A file that isn't valid UTF-8 falls back to ISO-8859-1, so it opens and re-saves byte-for-byte instead of failing.
3. **Text style.** The font is monospaced and tokens use colour only (no bold or italic). This keeps caret positions exact.
4. **Folding.** A collapsed `{…}` hides the lines after the opening line. It also hides the closing-brace line when that line holds only the brace (plus `;`, `)`, `,` or a comment), and a `…}` placeholder is drawn. A closing line with more code, such as `} else {`, `} catch (…) {` or `return x; }`, stays visible with its own fold marker, and the placeholder is just `…`. A block with nothing between its braces can't be collapsed. Moving the caret into a fold expands it. The gutter's fold markers come in three styles, chosen with `setFoldMarkerStyle` or the gallery's "Fold markers" box: `BOX` (a square with minus/plus, the default), `CHEVRON` (⌄ expanded, › collapsed) and `TRIANGLE` (▼ expanded, ▶ collapsed). The placeholder is a button: clicking it unfolds the block without moving the caret. Hovering it for about a third of a second shows the hidden lines in a popup. The popup is a read-only `CodeTextArea` with a line-number gutter, using the real line numbers, colours, font and tab size. It shows up to 30 lines, followed by a "… N more lines" note if there are more. One preview editor is reused for every hover. Its highlighting continues the lexer state of the file, so a fold that starts inside a comment is coloured correctly.
5. **Go to line** (Ctrl+G) uses a small input dialog. Only Find/Replace had to be inline.
6. **Async file API.** `open`, `save` and `saveAs` return `CompletableFuture<Void>`, completed on the EDT, because file I/O must stay off the EDT. `save()` fails with `IllegalStateException` if the buffer has no path yet.
7. **Shortcuts.** "Ctrl" means the platform menu-shortcut key (Cmd on macOS). For keyboards without a direct `/` key, Ctrl+Shift+7 and Ctrl+Numpad-/ also toggle comments.
8. **Type heuristic.** `JavaLexer` treats identifiers that start upper-case and contain a lower-case letter (`String`) as `TYPE`, plus single capitals (`T`). `ALL_CAPS` names count as constants (`IDENTIFIER`).

## Project tree

```
tessel-laf/src/
├── main/java/net/tessel/laf/components/code/
│   ├── CodeEditor.java          public facade (JPanel)
│   ├── CodeTextArea.java        editing surface (JTextArea)
│   ├── CodeTextAreaUI.java      UI delegate: view, caret, highlighter, background layer
│   ├── CodeView.java            custom View: painting, folds, model<->view, navigation
│   ├── CodeCaret.java           caret painting for every CaretStyle
│   ├── CaretStyle.java          caret shapes: line, thick line, underline, block, block border
│   ├── LineNumberGutter.java    icon column, line numbers, current line, fold markers
│   ├── LineIconModel.java       per-line gutter icons that follow edits
│   ├── ErrorStrip.java          overview ruler: problems, find matches, caret line
│   ├── Minimap.java             miniature of the whole file with a draggable viewport slider
│   ├── ExternalScrollBar.java   the vertical scrollbar, placed between minimap and error strip
│   ├── ErrorStripModel.java     problem markers per line that follow edits
│   ├── MarkerSeverity.java      ERROR / WARNING / INFO with default colours
│   ├── LineShift.java           shared "keep data on its line while editing" rules
│   ├── MultiCaret.java          multiple carets: editing, movement, occurrences, box selection
│   ├── SyntaxHighlighter.java   incremental per-line token cache + background lexing
│   ├── FoldModel.java           brace regions, collapsed state, line<->row mapping
│   ├── FoldPreview.java         hover popup showing the hidden lines of a fold
│   ├── FoldMarkerStyle.java     BOX / CHEVRON / TRIANGLE fold markers
│   ├── EditorUndoManager.java   grouped undo
│   ├── EditorActions.java       key bindings and editing commands
│   ├── EditingLogic.java        pure indent / comment rules (unit-tested)
│   ├── FindReplacePanel.java    inline find / replace bar
│   ├── SearchOptions.java       search options + pure matching / replace planning
│   ├── StatusBar.java           line:col, selection, language, encoding, EOL, INS/OVR
│   ├── DocumentModel.java       path, charset, BOM, line separator, dirty flag, file I/O
│   ├── Lexer.java               lexer interface (no Swing)
│   ├── JavaLexer.java           Java lexer
│   ├── PlainTextLexer.java      fallback lexer
│   ├── LexResult.java  Token.java  TokenType.java
│   ├── Language.java            name + lexer + extensions
│   ├── LanguageRegistry.java    extension -> language mapping
│   ├── Theme.java               colour record (light / dark factories)
│   ├── ThemeManager.java        available themes + runtime switching
│   ├── macro/                     macro API
│   │   ├── Macro.java  MacroStep.java  MacroListener.java       recorded steps, text form (no Swing)
│   │   └── MacroManager.java      record / play / library of one editor
│   ├── spelling/                  spell checker API
│   │   ├── SpellChecker.java      engine interface (check + suggest)
│   │   ├── DictionarySpellChecker.java  word-list engine, user dictionary, Hunspell .dic reader
│   │   ├── Morphology.java  EnglishMorphology.java  EnglishWords.java   inflection rules, built-in starter list
│   │   ├── WordTokenizer.java  SpellCheckOptions.java  Misspelling.java  SpellCheckListener.java
│   │   └── SpellCheckManager.java  per-editor controller: scan, underline, popup, navigation
│   └── autocompletion/            autocomplete subsystem
│       ├── CompletionProvider.java  CompletionItem.java  CompletionContext.java  TextEdit.java
│       ├── CancellationToken.java   CompletionListener.java  CompletionSettings.java     SPI + settings
│       ├── SignatureHelpProvider.java  SignatureHelp.java  SignatureInformation.java  ParameterInformation.java
│       ├── CompletionManager.java   per-editor controller: triggers, sessions, acceptance, undo
│       ├── ProviderRunner.java      background pool, per-provider timeout and isolation
│       ├── FuzzyMatcher.java  CompletionRanker.java  UsageHistory.java      matching and ranking (no Swing)
│       ├── CompletionPopup.java  CompletionCellRenderer.java  KindIcon.java  SignatureHelpPopup.java
│       ├── SnippetParser.java  SnippetEngine.java  SnippetFields.java  SnippetSession.java
│       ├── KeywordProvider.java  DocumentWordProvider.java  SnippetProvider.java  JdkTypeProvider.java
│       ├── LocalSymbolProvider.java  MemberProvider.java  AnnotationProvider.java  JavaSignatureHelpProvider.java
│       ├── JavaSourceParser.java  JavaSourceModel.java  JavaAnalysis.java     tolerant one-file Java model
│       ├── JavaTypeResolver.java  JdkIndex.java  JavaItems.java  ActiveParameter.java  ImportInserter.java
│       ├── JavaCompletionSupport.java  installs the built-in Java providers
│       └── CompletionSettingsDialog.java  settings dialog
└── test/java/net/tessel/laf/components/code/
    ├── autocompletion/            FuzzyMatcherTest, CompletionRankerTest, SnippetTest,
    │                            JavaAnalysisTest, ProviderRunnerTest, ProvidersTest
    ├── JavaLexerTest.java
    ├── JavadocLexerTest.java
    ├── EditingLogicTest.java
    ├── LineIconModelTest.java
    ├── ErrorStripModelTest.java
    ├── SquiggleRangeTest.java
    ├── MultiCaretTest.java
    ├── MinimapTest.java
    ├── CommentEnterTest.java
    ├── FoldModelTest.java
    └── FoldPlaceholderTest.java
```

## Running the tests

The unit tests (lexer, folding, multiple carets, error strip, minimap, autocomplete) live in `tessel-laf/src/test/java/net/tessel/laf/components/code/`. Put the JUnit console launcher in `lib/` (see [`lib/README.md`](../lib/README.md)) and run:

```bash
./build.sh --test        # Windows: ./build.ps1 -Test
```

The run keeps usage history and the JDK index cache out of your home directory by setting `tessel.codeEditor.config.dir` to `build/test-config`.

## Embedding

```java
CodeEditor editor = new CodeEditor();            // follows the Tessel theme and accent
editor.setLanguage("Java");
editor.setTabSize(4);
editor.addDirtyListener((ed, dirty) -> frame.setTitle((dirty ? "*" : "") + ed.getDisplayName()));
editor.open(Path.of("Main.java")).exceptionally(ex -> { showError(ex); return null; });
frame.add(editor);
// later:  editor.save();  editor.find("foo", SearchOptions.DEFAULT, true);  editor.gotoLine(42);
// when discarded:  editor.dispose();
```

Public API on `CodeEditor`:
- **Text and settings:** `getText`, `setText`, `setLanguage`, `setTheme`, `setFollowTesselTheme`, `setFontSize`, `setTabSize`, `setUseTabs`, `setReadOnly`, `setShowWhitespace`, `setGuideColumn`, `setCaretStyle`, `setOverwriteCaretStyle`
- **Files:** `open`, `save`, `saveAs`, `isDirty`
- **Listeners:** `addDirtyListener`, `addCaretPositionListener`, `addGutterClickListener`
- **Multiple carets:** `getCaretCount`, `getCaretOffsets`, `addCaret`, `clearSecondaryCarets`, `addNextOccurrence`, `selectAllOccurrences`
- **Minimap:** `setMinimapVisible`, `isMinimapVisible`
- **Fold markers:** `setFoldMarkerStyle(FoldMarkerStyle.BOX | CHEVRON | TRIANGLE)`, `getFoldMarkerStyle`
- **Error strip:** `addProblem`, `setProblems`, `getProblems`, `removeProblems`, `clearProblems`, `gotoNextProblem`, `setErrorStripVisible`, `getErrorStripModel`
- **Editing and navigation:** `undo`, `redo`, `find`, `gotoLine`, `showFindBar`
- **Gutter icons:** `setLineIcon`, `removeLineIcon`, `getLineIcon`, `getLineIconLines`, `clearLineIcons`, `setIconColumnAlwaysVisible`
- **Other:** `getEditorAction(EditorActions.X)` for menu wiring, and `dispose`

## Theming

By default (`new CodeEditor()`) the editor follows Tessel. Its colours come from `Theme.tessel()`, which builds a `Theme` from the active `Palette`: text, selection (a blend of the accent), current line, gutter, brackets, search matches, status bar and the completion popup, plus a syntax colour set tuned separately for the light and the dark background. `Tessel.setTheme(...)` and `Tessel.setAccent(...)` re-theme every open editor. The text is drawn in the Tessel monospaced font, and the outline turns accent-coloured while the editor has the focus.

```java
CodeEditor editor = new CodeEditor();                    // follows Tessel
editor.setTheme(Theme.dark());                           // pins a theme of your own (also Theme.light(), or build one)
editor.setFollowTesselTheme(true);                       // back to following Tessel
Theme mine = Theme.fromPalette(new Palette(true, myAccent));   // a Tessel look for a palette that is not the active one
```

`new CodeEditor(registry, theme)` pins the theme you pass. The built-in `Theme.light()` and `Theme.dark()` stay available, and `ThemeManager` is still there for applications that manage several themes themselves. The editor listens to Tessel only while it is on screen.

## Gutter icons

The gutter has an icon column to the left of the line numbers, for breakpoints, error markers, bookmarks and similar. Each line holds at most one icon. Line numbers in this API are one-based, like `gotoLine`.

```java
editor.setLineIcon(12, myIcon, "Breakpoint");      // any javax.swing.Icon, scaled to the line height
editor.setIconColumnAlwaysVisible(true);            // keep the column even with no icons, so it can be clicked
editor.addGutterClickListener((line, iconArea, e) -> {
    if (iconArea && !editor.removeLineIcon(line)) {
        editor.setLineIcon(line, myIcon, "Breakpoint");   // click toggles a breakpoint
    }
});
List<Integer> breakpoints = editor.getLineIconLines();
```

- **Edits:** icons follow their lines. Inserting or deleting lines above an icon moves it, pressing Enter at the very start of a line carries the icon down with the text, and deleting the whole line removes its icon. Undo doesn't restore a removed icon.
- **Column visibility:** by default the column only appears while at least one icon exists.
- **Tooltips and clicks:** hovering an icon shows its tooltip. Clicks on the icon column or the line numbers reach `GutterClickListener`; fold-marker clicks don't.
- **Folding:** icons on lines hidden inside a collapsed fold aren't drawn until the fold is expanded.
- **Gallery:** click the icon column to toggle red breakpoint dots.

## Error strip

A narrow overview ruler to the right of the editor summarises the whole file:
- **Problem marks:** one mark per line with problems, coloured by its most severe one (red error, amber warning, blue hint).
- **Find matches:** short ticks for every line with a find match.
- **Caret line:** a thin line showing where the caret is.
- **Status square:** at the top, coloured by the worst severity in the file, or green when there are none. Hovering it shows the counts.

```java
editor.setProblems(List.of(
        new CodeEditor.Problem(12, MarkerSeverity.ERROR, "';' expected", 31, 0),        // column 31, one cell
        new CodeEditor.Problem(40, MarkerSeverity.WARNING, "Unused variable 'x'", 9, 1),
        new CodeEditor.Problem(55, MarkerSeverity.WARNING, "Deprecated API")));         // whole line
editor.addProblem(7, MarkerSeverity.INFO, "TODO: tidy up");   // several per line are allowed
editor.clearProblems();
```

- **Squiggles:** every problem is also underlined in the text, with a wavy line for errors and warnings and a dotted line for hints, in the severity colour. A `Problem` takes an optional one-based `column` and `length`. Length 0 underlines a single character cell, which suits "missing `;`" errors at the end of a line. Without a column, the whole line is underlined from its first non-blank character.
- **Typing near a squiggle:** typing or deleting inside a line keeps its ranges on the same text: ranges after the edit move, and ranges containing it grow or shrink. If an edit splits a line, the range stays on the first part until the checker runs again.
- **Hover:** hovering a squiggle in the text shows its message, and hovering the strip shows the messages under the mouse.
- **Clicks:** clicking a mark jumps to its line, and clicking the status square jumps to the next problem of the worst severity. Clicking empty space scrolls to that part of the file.
- **Keyboard:** F2 / Shift+F2 go to the next / previous problem.
- **Edits:** problems follow edits the same way gutter icons do, so a checker can just call `setProblems` with fresh results after each run.
- **Alignment:** when the file fits on screen, marks line up with their text rows. Otherwise they're scaled to the strip height. Folded lines are accounted for.
- **Advanced:** for custom colours, use `getErrorStripModel()` (`ErrorStripModel.Marker` takes an optional `Color`). `setErrorStripVisible(false)` hides the strip.
- **Gallery:** a small checker runs 400 ms after each edit of a Java file. It reports unmatched brackets as errors (ignoring brackets in strings and comments), lines over 120 characters as warnings, and TODO/FIXME comments as hints, each underlined at its exact column.

## Minimap

The right-hand side of the editor is, from left to right: minimap, vertical scrollbar, error strip. The minimap shows a miniature of the whole file: 1 px per character column and 3 px per line, drawn in the theme's token colours.

- **Slider:** a translucent box marks the visible part of the file.
- **Click:** jumps to that place in the file.
- **Drag:** dragging the slider, or anywhere after clicking, scrolls the editor.
- **Mouse wheel:** scrolls the editor, the same as over the text.
- **Long files:** when the file is taller than the minimap, the minimap scrolls along with the editor, so the slider always stays inside it.
- **Folds and caret:** folded lines are skipped, and the caret line is highlighted.
- **Paint cost:** it paints only its visible rows, straight from the highlighter's token cache. A 50,000-line file paints in about 1–2 ms.
- **Scrollbar:** it's a normal scrollbar that shares the scroll pane's position, so dragging it, its arrows (one line per step), page clicks and the mouse wheel all work. It's hidden when the file fits on screen, the same as before.
- **Show or hide:** `editor.setMinimapVisible(false)` hides the minimap and gives the space back to the editor, with the scrollbar moving next to the text; it's shown by default. The gallery page has a "Minimap" switch.

## Javadoc highlighting

Inside `/** … */` comments, and Markdown documentation comments (`///`, Java 23+), `JavaLexer` splits the comment into separate token types:

| Token type | Examples |
|---|---|
| `DOC_TAG` | Block tags such as `@param`, `@return`, `@throws`, `@author`, `@since`, `@see`; inline tags such as `{@link`, `{@code`, `{@value` together with their closing `}` |
| `DOC_REFERENCE` | What a tag points at: `@param` names (including `<T>`), `@throws` types, and `@see` / `{@link}` targets such as `List#add(int, Object)` |
| `DOC_HTML` | HTML tags such as `<p>`, `<b>`, `</code>` |

- **Plain comment text:** everything else in the comment is ordinary `COMMENT` text, and so is everything in plain `/* */` and `//` comments.
- **Not treated as tags:** `@` in the middle of a word (an e-mail address, say) and `<` used as "less than".
- **Inline tags:** braces nest inside them (`{@code new int[] {1, 2}}`), and an inline tag may continue onto the next line.
- **Comment end:** `*/` always ends the comment.
- **Colours:** the built-in light and dark themes have colours for all three types. In a custom `Theme` that doesn't set them, they use the comment colour.
- **`TokenType.isComment()`:** true for all comment types, so features that skip comments (bracket matching, quote auto-closing, the gallery checker) treat Javadoc as a comment.

## Multiple carets

You can edit several places at once. Ways to get more carets:

| Gesture | Effect |
|---|---|
| Alt+Shift+Click | Add a caret, or remove the one under the mouse |
| Alt+Shift+Drag, or middle-button drag | Column (box) selection: one caret and selection per line |
| Ctrl+Alt+Up / Ctrl+Alt+Down | Add a caret on the line above / below, at the same horizontal position |
| Alt+J | Select the word at the caret; press again to add a caret at the next occurrence |
| Ctrl+Alt+Shift+J | Put a caret on every occurrence of the selection or word (up to 10,000) |
| Esc, or a plain click | Back to a single caret |

While several carets exist:
- **At every caret:** typing, Backspace, Delete, Enter (with auto-indent) and Tab all act at every caret.
- **Movement:** arrows, Home/End and Ctrl+Left/Right, with or without Shift, move every caret. Carets that meet merge.
- **Undo:** typing a word at all carets is one undo step.
- **Copy and paste:** copy joins the selections with line breaks. Pasting text with exactly one line per caret puts one line at each caret, so you can copy a column and paste it into another; otherwise every caret gets the whole text.
- **Other commands** (toggle comment, duplicate, find, ...) first return to a single caret. Undo, redo, zoom and find keep the carets.
- **Display:** secondary carets use the current caret style and blink with the primary one, and the status bar shows the caret count.
- **API:** `CodeEditor` offers `getCaretCount`, `getCaretOffsets`, `addCaret`, `clearSecondaryCarets`, `addNextOccurrence` and `selectAllOccurrences`. `getTextArea().getMultiCaret()` gives you everything else.
- **Simplified behaviour:** auto-closing brackets and overwrite mode apply only with a single caret.

## Macros

`editor.getMacroManager()` records what the user does and plays it back. Press **Ctrl+Shift+R** to start recording and again to stop (the status bar shows a red **REC** while it runs), **Ctrl+Shift+E** plays the last macro.

```java
MacroManager macros = editor.getMacroManager();
macros.startRecording();                       // or toggleRecording()
// ... the user edits ...
Macro macro = macros.stopRecording();          // also becomes macros.getLastMacro()

macros.play(macro, 10);                        // ten times, as ONE undo step
macros.playUntilNoProgress(macro);             // until a run changes nothing (end of file, "find next" finds no more)
macros.saveMacro("Wrap in quotes", macro);     // an in-memory library by name
macros.exportMacros(Path.of("macros.txt"));    // and importMacros(Path) / exportText() / importText(String)
macros.addMacroListener(new MacroListener() { public void recordingStopped(MacroManager m, Macro macro) { ... } });
```

- **What is recorded:** typed characters, and every editor action the user runs, in order: cursor movement and selection, deleting, copy / cut / paste, indent, duplicate and move lines, toggle comment, find next / previous, folding, multiple carets. Adjacent typed characters become one step.
- **Not recorded:** mouse clicks and drags, commands that open UI (find, replace, go to line, spelling suggestions) and undo / redo.
- **Playing** types through the keyboard's own code path, so auto-closing brackets, skip-over and auto-indent behave as they did while recording; actions run through the editor's action map. Paste uses whatever the clipboard holds at that time. A step that cannot run (an action that no longer exists or is disabled, or one that throws) stops the playback. Playback needs an editable editor and cannot start while recording.
- **Autocomplete** is switched off while recording and playing, so a popup cannot swallow a key; it is restored afterwards.
- **Limits:** `play` and `playUntilNoProgress` run at most `MacroManager.MAX_RUNS` (100,000) times, synchronously on the EDT.
- **Editing a macro:** `Macro` is immutable with a plain-text form, so a macro can be written by hand or stored in a project:

```
macro Wrap line in quotes
action caret-begin-line
type "
action caret-end-line
type "
```

  `type` lines escape `\n`, `\r`, `\t` and `\\`; `action` lines name an entry of the text area's action map (`EditorActions` constants such as `code-duplicate`, or the standard `caret-*` / `selection-*` names). `Macro.parse(text)` and `Macro.parseAll(text)` read them; `new Macro(name, List.of(MacroStep.type("x"), MacroStep.action("code-duplicate")))` builds one in code.
- **Hooks for your own recorder:** `CodeEditor.setTypedTextObserver(...)` reports every typed character, and `CodeEditor.insertTyped(text)` types text the way the keyboard would.

## Autocomplete

Every `CodeEditor` has a `CompletionManager` (`editor.getCompletionManager()`), with the built-in Java providers already registered. It's on by default. It is created at the end of the `CodeEditor` constructor and disposed by `CodeEditor.dispose()`.

**Round trip of one request:**

1. You type `list.ad`. The `KeyListener` restarts the 150 ms auto-trigger timer. `'.'` triggers at once.
2. On the EDT, `buildContext` snapshots the text, caret, prefix, the token under the caret and the language into an immutable `CompletionContext`. It also cancels the previous `CancellationToken`.
3. Each applicable provider (`isApplicable`) runs on the `ProviderRunner` pool, with a 500 ms timeout each. A provider that throws or is too slow is logged and skipped.
4. Each result returns to the EDT and is ignored if its session has since been replaced. `CompletionRanker` merges, dedupes, fuzzy-matches, scores and sorts, and the popup updates (showing "Loading…" until every provider has answered).
5. Typing more letters re-filters the cached candidates locally, with no provider call. Selecting an item resolves its documentation lazily, off the EDT.
6. Enter, Tab or a commit character accepts the item. Its replace range, extra edits and import go in as one compound undo edit, and the item is recorded in the usage history.

**Triggering:** Ctrl+Space opens it anywhere, including inside strings and comments (where only word completion and providers that opt in are asked). It opens on its own after you type an identifier prefix (`minPrefixLength`, default 1) or a trigger character (`.` or `@`), but never inside strings or comments. Esc closes it.

**Ranking:** match class first (exact > prefix > prefix ignoring case > camel humps > inner humps > substring > subsequence). Then usage history (with a half-life of 14 days, saved per language as `<config>/usage-<language>.properties`), names used near the caret, kind (members after `.`), provider priority and `sortText`. A document word is dropped when a real symbol with the same name is offered. `<config>` is `~/.tessel4j/code-editor`, or the `tessel.codeEditor.config.dir` system property.

**Snippets:** placeholders `$1`, `${1:default}`, choices `${2|a,b|}`, the final position `$0`, linked copies of the same number, and `\$`, `\}`, `\\` escapes. Tab and Shift+Tab move between fields, Enter or Esc finishes, and multi-line bodies are re-indented to the current line. The built-ins are `main sout fori foreach if ifelse while try trycatch switch class record interface lambda method getter setter test`. You can add your own in `<config>/snippets/Java.properties`:

```properties
psvm.prefix=psvm
psvm.description=main method
psvm.body=public static void main(String[] args) {\n\t$0\n}
```

**Signature help:** typing `(` or `,` in a call shows its overloads, with the active parameter in bold. Up/Down switch between overloads, and `)` or Esc closes it. Ctrl+Shift+Space opens it again.

**Built-in providers (Java):** keywords that fit the position (class header, statement, after `new`, …), words from all open documents, snippets, JDK types (indexed from `jrt:/`, cached as `<config>/jdk-types.txt`, and auto-imported on accept), locals, parameters, fields, methods and types declared in the file, members after `.` (type inference plus reflection for JDK types), annotations after `@`, and Java signature help.

**Settings:** `CompletionSettings` (`enabled`, `autoTrigger`, `autoTriggerDelayMs`, `minPrefixLength`, `caseSensitive`, `showDocumentation`, `snippetsEnabled`, `maxResults`) goes through `getSettings` and `setSettings`. There are also shortcuts such as `setEnabled`, `setAutoTriggerDelay`, `setMinPrefixLength`, `setMaxResults` and `setProviderTimeout`. The gallery's "Completion settings..." button opens `CompletionSettingsDialog`. The colours come from the `Theme` (`completionBackground`, `completionSelectionBackground`, `completionMatch`, `snippetPlaceholder`, `signatureActiveParameter`, …).

### How to write a provider

1. Implement `CompletionProvider`. `complete` runs on a background thread, so read only the `CompletionContext` and never touch Swing. Return `CompletableFuture.completedFuture(list)` for synchronous work. Check `token.isCancelled()` in long loops.
2. Keep `isApplicable` cheap, because it runs on the EDT for every request. Return items unfiltered: the ranker filters them against the prefix.
3. Optionally override `triggerCharacters()`, `languages()` (empty means all), `activeInStringsAndComments()` and `resolveDocumentation(item)` (called lazily, off the EDT).
4. Register it with `editor.getCompletionManager().register(provider)`. For parameter hints, implement `SignatureHelpProvider` and call `registerSignatureHelpProvider`.

This example offers `TODO(name):` style tags inside comments, as snippets:

```java
import net.tessel.laf.components.code.autocompletion.*;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Offers TODO / FIXME / NOTE tags inside comments. */
public final class TodoTagProvider implements CompletionProvider {
    private static final List<String> TAGS = List.of("TODO", "FIXME", "NOTE", "HACK");

    @Override public String id() { return "todo-tags"; }
    @Override public int priority() { return 40; }
    @Override public boolean activeInStringsAndComments() { return true; }
    @Override public Set<String> languages() { return Set.of("Java"); }

    @Override
    public boolean isApplicable(CompletionContext ctx) {
        return ctx.insideComment();
    }

    @Override
    public CompletableFuture<List<CompletionItem>> complete(CompletionContext ctx, CancellationToken token) {
        List<CompletionItem> items = TAGS.stream()
                .map(tag -> CompletionItem.builder(tag, CompletionItem.Kind.SNIPPET)
                        .detail("comment tag")
                        .snippet(tag + "(${1:" + System.getProperty("user.name") + "}): $0")
                        .documentation("<html><body>Inserts <b>" + tag + "(name):</b></body></html>")
                        .build())
                .toList();
        return CompletableFuture.completedFuture(items);
    }
}
```

```java
editor.getCompletionManager().register(new TodoTagProvider());
```

The gallery page has a second example: `CodeEditorPage.SqlKeywordProvider` (17 lines), which offers SQL keywords inside Java strings that start with `SELECT`.

## Spell checker

`editor.getSpellCheckManager()` underlines misspelled words with a wavy line (the word is in the tooltip), offers corrections, and jumps between them. It is off until you switch it on.

```java
SpellCheckManager spelling = editor.getSpellCheckManager();
spelling.setEnabled(true);                                          // built-in English starter list
spelling.setSpellChecker(DictionarySpellChecker.discover(Locale.GERMAN).orElseThrow());
spelling.setOptions(spelling.getOptions().withCheckIdentifiers(true).withMinWordLength(4));
spelling.setUserDictionaryFile(Path.of("words.txt"));               // "Add to Dictionary" is saved here
spelling.addSpellCheckListener(m -> status.setText(m.getMisspellings().size() + " misspelled"));

List<Misspelling> all = spelling.checkNow();                        // a full, synchronous scan
spelling.suggestions("teh");                                        // [the, ten, tea]
spelling.replace(all.get(0), "the");                                // one undo step
spelling.ignoreWord("tessel");                                      // until clearIgnoredWords()
spelling.addToDictionary("Tessel");
```

- **Keys:** F7 / Shift+F7 select the next / previous misspelled word (wrapping), **Alt+Enter** or a **right-click** on a word opens a popup with suggestions, *Ignore All* and *Add to Dictionary*. The popup texts are in `TesselStrings` (English, German, French, Spanish, Romanian).
- **What is checked** follows the lexer's tokens (`SpellCheckOptions`): comments (the free text of Javadoc, but not `@param`, references and HTML tags), string and character literals, optionally identifiers (split at camelCase humps and underscores), and the whole text of a plain-text document. Words of fewer than three letters, `ALL CAPS` words, words that touch a digit, URLs, e-mail addresses and string escapes (`\n`, `\u00e9`) are skipped.
- **Scanning** starts 400 ms after the last edit and runs in slices of a few milliseconds on the EDT, so typing stays smooth in large files; the underlines of the previous scan follow the text meanwhile. They are drawn through a second squiggle model of `CodeTextArea` (`addSquiggleModel`), so they never mix with the problems of the error strip. Colour: the Tessel info colour, or `setSquiggleColor`.
- **Dictionaries.** `DictionarySpellChecker` is the built-in engine. `english()` is a *starter list* of about two thousand common words plus programming vocabulary, with English inflection (`-s`, `-ed`, `-ing`, `-ly`, `-er`, prefixes, ...) so base forms are enough. It will flag rare words: load a real dictionary for serious use with `fromFile(path)` (a plain word list, one word per line, or a Hunspell `.dic`), `fromStream(...)`, `fromWords(...)`, or `discover(locale)`, which looks in the usual Hunspell, MySpell, `/usr/share/dict`, LibreOffice, Firefox and Thunderbird locations. Affix rules (`.aff`) are not applied, so inflected forms of a Hunspell dictionary only work for English (`EnglishMorphology`); for other languages the `.dic` must list the forms you need.
- **Matching:** a word listed in lowercase is correct in any capitalization (`color`, `Color`, `COLOR`); a word listed with capitals (`Java`) is correct as listed or in capitals. `addWord` keeps the user dictionary, `saveUserWords` / `loadUserWords` store it.
- **Your own engine:** implement `SpellChecker` (`isCorrect`, `suggest`, optionally `canLearn` / `addWord`) and pass it to `setSpellChecker`. It is called on the EDT with single words, so wrap slow engines in a cache.

## Keyboard reference

| Keys | Action |
|---|---|
| Ctrl+Plus / Ctrl+Minus / Ctrl+0 | Zoom in / out / reset |
| Tab / Shift+Tab | Indent (or insert spaces to the next tab stop) / unindent |
| Enter | Auto-indent: adds a level after `{`, splits `{}` onto three lines. Inside `/* */` and `/** */` comments, continues the comment with an aligned ` * `. Right after a bare `/**` or `/*`, it also closes the comment with ` */` |
| `}` on a blank line | Dedents to the matching `{` line |
| `( [ { " '` | Auto-close. Typing the closer skips over it, and Backspace inside an empty pair deletes both. With a selection, wraps it. |
| Ctrl+/ | Toggle line comments |
| Ctrl+D / Alt+Up/Down / Ctrl+Shift+K | Duplicate / move lines / delete lines |
| Ctrl+Z / Ctrl+Y (Ctrl+Shift+Z) | Undo / redo |
| Ctrl+F / Ctrl+H / F3 / Shift+F3 / Esc | Find / replace / next / previous / close bar |
| Ctrl+G | Go to line |
| F2 / Shift+F2 | Next / previous problem in the error strip |
| Alt+Shift+Click / Ctrl+Alt+Up/Down / Alt+J | Multiple carets (see "Multiple carets") |
| Insert | Toggle insert / overwrite (each mode has its own caret style; gallery: the "Caret" box) |
| Home | Smart home (first non-blank character, then column 0) |
| Ctrl+Shift+[ | Toggle the fold at the caret (or click the gutter marker) |
| Ctrl+Space | Open completion (Up/Down/PageUp/PageDown/Home/End move, Enter or Tab accepts, Esc closes) |
| Ctrl+Shift+R / Ctrl+Shift+E | Start / stop recording a macro / play the last macro (see "Macros") |
| F7 / Shift+F7 / Alt+Enter | Next / previous misspelled word / suggestions for the word at the caret (see "Spell checker") |
| Ctrl+Shift+Space | Show signature help for the call at the caret (Up/Down switch overloads) |
| Tab / Shift+Tab in a snippet | Next / previous placeholder. Enter or Esc leaves the snippet |

## Measured performance

Measured in a smoke test on this machine, with JDK 26 on Windows 11:
- **Opening a 50,003-line CRLF file:** about 150 ms until editable. The longest EDT stall was about 48 ms, and background highlighting finished about 0.5 s later.
- **Typing in the middle of that file:** about 2.6 ms per keystroke on average (worst about 6 ms), including a synchronous repaint of the visible area.
- **Typing `/*` at the top**, which turns the whole file into a comment: about 15 ms. 1,000 lines are re-lexed synchronously and the rest in the background.

## How to add a new language

1. Implement `Lexer`. Return tokens that cover the whole line contiguously, and return an end state if a construct continues onto the next line (see `JavaLexer.STATE_BLOCK_COMMENT`). Keep the class stateless, because it also runs on a background thread.
2. Register it, with its file extensions, in the registry you pass to the editors:

```java
LanguageRegistry languages = LanguageRegistry.createDefault();
languages.register(new Language("JSON", new JsonLexer(), Set.of("json")));
CodeEditor editor = new CodeEditor(languages, Theme.light());
```

Highlighting, bracket matching (`BRACKET` tokens), folding (`{`/`}` `BRACKET` tokens) and Ctrl+/ (`lineCommentPrefix()`) all work automatically from the tokens.

Sample lexer:

```java
package net.tessel.laf.components.code;

import java.util.ArrayList;
import java.util.List;

/** Minimal JSON lexer: strings, numbers, true/false/null, brackets and punctuation. */
public final class JsonLexer implements Lexer {

    @Override
    public LexResult tokenizeLine(CharSequence line, int startState) {
        List<Token> out = new ArrayList<>();
        int n = line.length();
        int i = 0;
        while (i < n) {
            char c = line.charAt(i);
            int start = i;
            TokenType type;
            if (Character.isWhitespace(c)) {
                while (i < n && Character.isWhitespace(line.charAt(i))) {
                    i++;
                }
                type = TokenType.WHITESPACE;
            } else if (c == '"') {
                i++;
                while (i < n && line.charAt(i) != '"') {
                    i += line.charAt(i) == '\\' ? 2 : 1;
                }
                i = Math.min(n, i + 1);
                type = TokenType.STRING;
            } else if (c == '-' || Character.isDigit(c)) {
                i++;
                while (i < n && "0123456789.eE+-".indexOf(line.charAt(i)) >= 0) {
                    i++;
                }
                type = TokenType.NUMBER;
            } else if (Character.isLetter(c)) {
                while (i < n && Character.isLetter(line.charAt(i))) {
                    i++;
                }
                String w = line.subSequence(start, i).toString();
                type = w.equals("true") || w.equals("false") || w.equals("null")
                        ? TokenType.KEYWORD : TokenType.IDENTIFIER;
            } else if ("{}[]".indexOf(c) >= 0) {
                i++;
                type = TokenType.BRACKET;
            } else {
                i++;
                type = TokenType.OPERATOR;
            }
            out.add(new Token(type, start, i - start));
        }
        return new LexResult(out, INITIAL_STATE);   // JSON has no multi-line constructs
    }

    @Override
    public String lineCommentPrefix() {
        return null;                                // no line comments: Ctrl+/ beeps
    }
}
```

## Known limitations

- Tokens are coloured but never bold or italic, and the preferred width assumes a monospaced font. Wide glyphs such as CJK characters are measured correctly for the caret, but the horizontal scroll range can come out slightly short.
- Overwrite mode replaces one character at a time, so each overwritten character is its own undo step.

### Type inference limitations (autocomplete)

Member completion uses a tolerant, single-file parser plus reflection on JDK classes. It is not a compiler:

- **Only the current file is known.** Classes from other files of your project are neither indexed nor resolved. After `.` on them you get document words, marked "type not resolved".
- **Generics:** only a class's own type parameters are substituted (`List<String>.get(0)` → `String`). Generic methods (`<T> T pick()`), wildcards, bounds, and type arguments inherited through a differently named supertype parameter fall back to the erasure.
- **No overload resolution by argument types.** For a call, the most specific return type among overloads with the same name and argument count is chosen.
- **Lambdas and method references:** lambda parameter types aren't inferred, and their members fall back to document words.
- **Scopes are approximate:** locals are visible from their declaration to the end of the enclosing block, `for` headers included. Shadowing is resolved by the nearest declaration.
- **Imports:** single-type and wildcard imports of JDK packages are honoured. Static imports, and wildcard imports of non-JDK packages, are not.
- **`var`** is inferred from simple initializers only (`new`, literals, calls and fields chained from them).
- **Expressions** are walked backwards through names, calls, `new`, literals, `this`/`super`, array indexing and casts. Ternaries, `switch` expressions and arithmetic aren't typed.
- **Indexing:** JDK types come from the packages exported by the `java.*` modules (which include `javax.swing` and friends). Types from `jdk.*` modules, and nested classes, aren't offered as type completions. The index is built once in the background and cached, so types appear only once it's ready.
