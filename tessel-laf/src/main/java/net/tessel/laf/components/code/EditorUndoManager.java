package net.tessel.laf.components.code;

import javax.swing.event.DocumentEvent;
import javax.swing.event.UndoableEditEvent;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.undo.CompoundEdit;
import javax.swing.undo.UndoManager;
import javax.swing.undo.UndoableEdit;

/**
 * Undo manager with editor-friendly grouping.
 *
 * <ul>
 *   <li>Consecutive single-character insertions of the same class (word characters,
 *       spaces, or punctuation) form one undo step, so typing a word undoes as a unit.</li>
 *   <li>Consecutive single-character deletions (Backspace / Delete runs) form one step.</li>
 *   <li>A line break, a pause longer than {@value #GROUP_TIMEOUT_MS} ms, a caret jump or a
 *       multi-character edit (paste) starts a new step.</li>
 *   <li>{@link #beginCompound()} / {@link #endCompound()} wrap commands (replace all, indent,
 *       move lines, ...) into a single step; calls may be nested.</li>
 * </ul>
 *
 * <p>Only document edits are ever recorded: the editor never changes character attributes,
 * so highlighting cannot appear in the history. Must be used on the EDT.</p>
 */
public final class EditorUndoManager extends UndoManager {

    private static final long serialVersionUID = 1L;

    /** Maximum pause between keystrokes that are still grouped. */
    public static final long GROUP_TIMEOUT_MS = 1500;

    private enum Kind { INSERT_WORD, INSERT_SPACE, INSERT_OTHER, REMOVE, MULTI }

    private final transient Document document;
    private CompoundEdit group;
    private Kind groupKind;
    private int expectedOffset = -1;
    private long lastTime;
    private CompoundEdit explicit;
    private int explicitDepth;
    private boolean multiActive;
    private long multiSignature;

    /**
     * Creates an undo manager for a document. Register it with
     * {@link Document#addUndoableEditListener}.
     *
     * @param document the document whose edits are recorded
     */
    public EditorUndoManager(Document document) {
        this.document = document;
        setLimit(5000);
    }

    @Override
    public synchronized void undoableEditHappened(UndoableEditEvent e) {
        UndoableEdit edit = e.getEdit();
        if (multiActive || explicit != null) {
            super.addEdit(edit);
            return;
        }
        Kind kind = null;
        int offset = -1;
        int length = 0;
        if (edit instanceof AbstractDocument.DefaultDocumentEvent dde) {
            offset = dde.getOffset();
            length = dde.getLength();
            if (dde.getType() == DocumentEvent.EventType.INSERT && length == 1) {
                char c = charAt(offset);
                if (c != '\n') {
                    if (Character.isLetterOrDigit(c) || c == '_' || c == '$') {
                        kind = Kind.INSERT_WORD;
                    } else if (c == ' ' || c == '\t') {
                        kind = Kind.INSERT_SPACE;
                    } else {
                        kind = Kind.INSERT_OTHER;
                    }
                }
            } else if (dde.getType() == DocumentEvent.EventType.REMOVE && length == 1) {
                kind = Kind.REMOVE;
            }
        }
        long now = System.currentTimeMillis();
        boolean merge = group != null && kind != null && kind == groupKind
                && now - lastTime <= GROUP_TIMEOUT_MS
                && (kind == Kind.REMOVE ? (offset == expectedOffset || offset == expectedOffset - 1)
                                        : offset == expectedOffset);
        if (!merge) {
            endGroup();
            if (kind != null) {
                group = new CompoundEdit();
                groupKind = kind;
                super.addEdit(group);
            }
        }
        super.addEdit(edit);
        if (kind == null) {
            endGroup();
        } else {
            expectedOffset = kind == Kind.REMOVE ? offset : offset + 1;
            lastTime = now;
        }
    }

    /**
     * Starts a multi-caret edit. All edits until {@link #endMultiEdit} go into one group; if
     * {@code mergeable} is set and the previous multi-caret edit was of the same kind, left the
     * carets exactly where they are now ({@code signature}) and happened recently, the group of
     * that edit is continued, so typing a word at several carets is one undo step.
     *
     * @param mergeable whether this edit may continue the previous group (typing, deleting)
     * @param signature identifies the kind of edit and the current caret positions
     */
    public synchronized void beginMultiEdit(boolean mergeable, long signature) {
        boolean merge = mergeable && group != null && groupKind == Kind.MULTI
                && signature == multiSignature
                && System.currentTimeMillis() - lastTime <= GROUP_TIMEOUT_MS;
        if (!merge) {
            endGroup();
            group = new CompoundEdit();
            groupKind = Kind.MULTI;
            super.addEdit(group);
        }
        multiActive = true;
    }

    /**
     * Ends a multi-caret edit started with {@link #beginMultiEdit}.
     *
     * @param mergeable whether a following edit may continue this group
     * @param signature identifies the kind of edit and the caret positions after it
     */
    public synchronized void endMultiEdit(boolean mergeable, long signature) {
        multiActive = false;
        lastTime = System.currentTimeMillis();
        multiSignature = signature;
        if (!mergeable) {
            endGroup();
        }
    }

    /** Closes the current typing group so the next edit starts a new undo step. */
    public synchronized void endGroup() {
        if (group != null) {
            group.end();
            group = null;
            groupKind = null;
        }
    }

    /**
     * Starts a compound edit: everything until the matching {@link #endCompound()} becomes
     * one undo step.
     */
    public synchronized void beginCompound() {
        if (explicitDepth++ == 0) {
            endGroup();
            explicit = new CompoundEdit();
            super.addEdit(explicit);
        }
    }

    /** Ends a compound edit started with {@link #beginCompound()}. */
    public synchronized void endCompound() {
        if (explicitDepth > 0 && --explicitDepth == 0) {
            explicit.end();
            explicit = null;
        }
    }

    /**
     * Returns the edit that the next {@link #undo()} would undo; used as a "save point" for
     * dirty tracking.
     *
     * @return the edit, or {@code null} if nothing can be undone
     */
    public synchronized UndoableEdit currentEdit() {
        return editToBeUndone();
    }

    @Override
    public synchronized void undo() {
        endGroup();
        super.undo();
    }

    @Override
    public synchronized void redo() {
        endGroup();
        super.redo();
    }

    @Override
    public synchronized boolean canUndo() {
        if (group != null && group.isSignificant()) {
            return true;
        }
        return super.canUndo();
    }

    @Override
    public synchronized void discardAllEdits() {
        group = null;
        groupKind = null;
        explicit = null;
        explicitDepth = 0;
        multiActive = false;
        super.discardAllEdits();
    }

    private char charAt(int offset) {
        try {
            return document.getText(offset, 1).charAt(0);
        } catch (BadLocationException ex) {
            return '\0';
        }
    }
}
