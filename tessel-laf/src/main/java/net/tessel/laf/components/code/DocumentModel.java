package net.tessel.laf.components.code;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * File-level metadata of an editor buffer: path, charset, line separator, BOM and dirty flag.
 *
 * <p>The static {@link #read(Path)} and {@link #write(Path, String, Charset, LineSeparator, boolean)}
 * methods perform blocking I/O and are meant to be called from a background thread. Instance
 * methods must be called on the Event Dispatch Thread.</p>
 *
 * <p>Editor documents always use {@code '\n'} internally; the original separator is
 * remembered here and restored on save.</p>
 */
public final class DocumentModel {

    /** Line separator styles. */
    public enum LineSeparator {
        /** Unix: {@code \n}. */
        LF("\n", "LF"),
        /** Windows: {@code \r\n}. */
        CRLF("\r\n", "CRLF"),
        /** Classic Mac OS: {@code \r}. */
        CR("\r", "CR");

        private final String chars;
        private final String label;

        LineSeparator(String chars, String label) {
            this.chars = chars;
            this.label = label;
        }

        /**
         * Returns the separator characters.
         *
         * @return the separator
         */
        public String chars() {
            return chars;
        }

        /**
         * Returns a short display label such as {@code "CRLF"}.
         *
         * @return the label
         */
        public String label() {
            return label;
        }

        /**
         * Returns the platform default separator.
         *
         * @return LF or CRLF
         */
        public static LineSeparator platformDefault() {
            return "\r\n".equals(System.lineSeparator()) ? CRLF : LF;
        }
    }

    /**
     * Result of {@link #read(Path)}.
     *
     * @param text          content normalised to {@code \n} separators, without BOM
     * @param charset       detected or assumed charset
     * @param lineSeparator detected separator (first one found; platform default if none)
     * @param bom           whether the file started with a byte-order mark
     */
    public record LoadedFile(String text, Charset charset, LineSeparator lineSeparator, boolean bom) {
    }

    private Path path;
    private Charset charset = StandardCharsets.UTF_8;
    private LineSeparator lineSeparator = LineSeparator.platformDefault();
    private boolean bom;
    private boolean dirty;
    private final List<Consumer<Boolean>> dirtyListeners = new ArrayList<>();

    /** Creates a model for a new, unsaved buffer. */
    public DocumentModel() {
    }

    /**
     * Returns the file path.
     *
     * @return the path, or {@code null} for an unsaved buffer
     */
    public Path getPath() {
        return path;
    }

    /**
     * Sets the file path.
     *
     * @param path the path, or {@code null}
     */
    public void setPath(Path path) {
        this.path = path;
    }

    /**
     * Returns the charset used for saving.
     *
     * @return the charset
     */
    public Charset getCharset() {
        return charset;
    }

    /**
     * Sets the charset used for saving.
     *
     * @param charset the charset
     */
    public void setCharset(Charset charset) {
        this.charset = Objects.requireNonNull(charset);
    }

    /**
     * Returns the line separator used for saving.
     *
     * @return the separator
     */
    public LineSeparator getLineSeparator() {
        return lineSeparator;
    }

    /**
     * Sets the line separator used for saving.
     *
     * @param lineSeparator the separator
     */
    public void setLineSeparator(LineSeparator lineSeparator) {
        this.lineSeparator = Objects.requireNonNull(lineSeparator);
    }

    /**
     * Returns whether a byte-order mark is written on save.
     *
     * @return {@code true} if a BOM is written
     */
    public boolean hasBom() {
        return bom;
    }

    /**
     * Sets whether a byte-order mark is written on save.
     *
     * @param bom {@code true} to write a BOM
     */
    public void setBom(boolean bom) {
        this.bom = bom;
    }

    /**
     * Returns the dirty flag.
     *
     * @return {@code true} if there are unsaved changes
     */
    public boolean isDirty() {
        return dirty;
    }

    /**
     * Sets the dirty flag and notifies listeners if it changed.
     *
     * @param dirty the new value
     */
    public void setDirty(boolean dirty) {
        if (this.dirty != dirty) {
            this.dirty = dirty;
            for (Consumer<Boolean> l : List.copyOf(dirtyListeners)) {
                l.accept(dirty);
            }
        }
    }

    /**
     * Adds a listener notified with the new value whenever the dirty flag changes.
     *
     * @param l the listener
     */
    public void addDirtyListener(Consumer<Boolean> l) {
        dirtyListeners.add(Objects.requireNonNull(l));
    }

    /**
     * Removes a dirty listener.
     *
     * @param l the listener
     */
    public void removeDirtyListener(Consumer<Boolean> l) {
        dirtyListeners.remove(l);
    }

    /** Removes all listeners. */
    public void dispose() {
        dirtyListeners.clear();
    }

    /**
     * Applies the metadata of a loaded file to this model (path, charset, separator, BOM).
     *
     * @param file   the file path
     * @param loaded the load result
     */
    public void apply(Path file, LoadedFile loaded) {
        this.path = file;
        this.charset = loaded.charset();
        this.lineSeparator = loaded.lineSeparator();
        this.bom = loaded.bom();
    }

    // ------------------------------------------------------------------ I/O (background)

    /**
     * Reads a file, detecting BOM, charset and line separator. Valid UTF-8 (the default) is
     * decoded as UTF-8; files that are not valid UTF-8 fall back to ISO-8859-1 so they can be
     * opened without data loss on re-save.
     *
     * @param file the file
     * @return the normalised content and metadata
     * @throws IOException on I/O failure
     */
    public static LoadedFile read(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        int skip = 0;
        boolean bom = false;
        Charset cs = StandardCharsets.UTF_8;
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            skip = 3;
            bom = true;
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            skip = 2;
            bom = true;
            cs = StandardCharsets.UTF_16BE;
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            skip = 2;
            bom = true;
            cs = StandardCharsets.UTF_16LE;
        }
        String raw;
        try {
            raw = decodeStrict(bytes, skip, cs);
        } catch (CharacterCodingException e) {
            cs = StandardCharsets.ISO_8859_1;
            raw = new String(bytes, skip, bytes.length - skip, cs);
        }
        LineSeparator sep = detectSeparator(raw);
        String text = raw.indexOf('\r') >= 0 ? raw.replace("\r\n", "\n").replace('\r', '\n') : raw;
        return new LoadedFile(text, cs, sep, bom);
    }

    /**
     * Writes text, converting {@code \n} to the requested separator. The file is written to
     * a temporary sibling first and then moved into place, so a failed save never truncates
     * the original.
     *
     * @param file      target file
     * @param text      content with {@code \n} separators
     * @param charset   charset to encode with
     * @param separator line separator to write
     * @param bom       whether to write a BOM (UTF-8 / UTF-16 only)
     * @throws IOException on I/O failure
     */
    public static void write(Path file, String text, Charset charset, LineSeparator separator, boolean bom)
            throws IOException {
        String out = separator == LineSeparator.LF ? text : text.replace("\n", separator.chars());
        byte[] body = out.getBytes(charset);
        byte[] prefix = new byte[0];
        if (bom) {
            if (charset.equals(StandardCharsets.UTF_8)) {
                prefix = new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
            } else if (charset.equals(StandardCharsets.UTF_16BE)) {
                prefix = new byte[] {(byte) 0xFE, (byte) 0xFF};
            } else if (charset.equals(StandardCharsets.UTF_16LE)) {
                prefix = new byte[] {(byte) 0xFF, (byte) 0xFE};
            }
        }
        byte[] all = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, all, 0, prefix.length);
        System.arraycopy(body, 0, all, prefix.length, body.length);

        Path abs = file.toAbsolutePath();
        Path dir = abs.getParent();
        Path tmp = Files.createTempFile(dir, "." + abs.getFileName(), ".tmp");
        try {
            Files.write(tmp, all);
            try {
                Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Detects the first line separator used in a text.
     *
     * @param text the raw text
     * @return the separator, or the platform default if the text has no line breaks
     */
    public static LineSeparator detectSeparator(CharSequence text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                return LineSeparator.LF;
            }
            if (c == '\r') {
                return i + 1 < text.length() && text.charAt(i + 1) == '\n' ? LineSeparator.CRLF : LineSeparator.CR;
            }
        }
        return LineSeparator.platformDefault();
    }

    private static String decodeStrict(byte[] bytes, int offset, Charset cs) throws CharacterCodingException {
        CharsetDecoder dec = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer cb = dec.decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset));
        return cb.toString();
    }
}
