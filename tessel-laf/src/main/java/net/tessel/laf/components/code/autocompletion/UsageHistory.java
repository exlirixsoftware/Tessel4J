package net.tessel.laf.components.code.autocompletion;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Remembers which completion items were accepted, how often and how recently, to rank them
 * higher next time. The weight of an entry grows with its use count and halves every
 * {@value #HALF_LIFE_DAYS} days without use; entries that decayed below a threshold are
 * dropped when the history is loaded.
 *
 * <p>One history per language, persisted as a small properties file
 * ({@code usage-<language>.properties}) in the user's config directory, see
 * {@link #configDirectory()}. Thread-safe; saving happens on a background thread.</p>
 */
public final class UsageHistory {

    /** Days after which the weight of an unused entry halves. */
    public static final double HALF_LIFE_DAYS = 14;
    /** Maximum ranking bonus for a frequently and recently used item. */
    public static final int MAX_BONUS = 250;
    private static final double DROP_BELOW = 0.02;
    private static final long DAY_MS = 86_400_000L;

    private record Entry(int count, long lastUsed) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Path file;
    private final LongSupplier clock;

    /**
     * Creates a history backed by a file (loaded if it exists).
     *
     * @param file  the file, or {@code null} for an in-memory history
     * @param clock milliseconds clock (for tests); {@code System::currentTimeMillis} normally
     */
    public UsageHistory(Path file, LongSupplier clock) {
        this.file = file;
        this.clock = clock;
        load();
    }

    /**
     * Returns the history of a language in the default config directory.
     *
     * @param language the language name, e.g. {@code "Java"}
     * @return the history
     */
    public static UsageHistory forLanguage(String language) {
        String safe = language.replaceAll("[^A-Za-z0-9_-]", "_");
        return new UsageHistory(configDirectory().resolve("usage-" + safe + ".properties"), System::currentTimeMillis);
    }

    /** System property that moves the directory of usage history, snippets and the JDK index cache. */
    public static final String CONFIG_DIR_PROPERTY = "tessel.codeEditor.config.dir";

    /**
     * Returns the directory for completion data: the system property
     * {@code tessel.codeEditor.config.dir} if set, otherwise {@code ~/.tessel4j/code-editor}.
     *
     * @return the directory (not necessarily existing yet)
     */
    public static Path configDirectory() {
        String override = System.getProperty(CONFIG_DIR_PROPERTY);
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        return Path.of(System.getProperty("user.home"), ".tessel4j", "code-editor");
    }

    private static String key(CompletionItem item) {
        return item.kind() + ":" + item.label();
    }

    /**
     * Records that an item was accepted.
     *
     * @param item the accepted item
     */
    public void record(CompletionItem item) {
        long now = clock.getAsLong();
        entries.merge(key(item), new Entry(1, now), (a, b) -> new Entry(a.count() + 1, now));
    }

    /**
     * Returns the usage weight of an item in [0, 1]: frequency (logarithmic, saturating after
     * about 30 uses) times recency (half-life decay).
     *
     * @param item the item
     * @return the weight, 0 if never used
     */
    public double weight(CompletionItem item) {
        Entry e = entries.get(key(item));
        return e == null ? 0 : weight(e, clock.getAsLong());
    }

    private static double weight(Entry e, long now) {
        double ageDays = Math.max(0, now - e.lastUsed()) / (double) DAY_MS;
        double recency = Math.pow(0.5, ageDays / HALF_LIFE_DAYS);
        double frequency = Math.min(1.0, Math.log1p(e.count()) / Math.log1p(30));
        return frequency * recency;
    }

    /**
     * Returns the ranking bonus of an item, 0 to {@value #MAX_BONUS}.
     *
     * @param item the item
     * @return the bonus
     */
    public int bonus(CompletionItem item) {
        return (int) Math.round(MAX_BONUS * weight(item));
    }

    /**
     * Returns the number of remembered entries.
     *
     * @return the size
     */
    public int size() {
        return entries.size();
    }

    /** Forgets everything and deletes the file. */
    public void clear() {
        entries.clear();
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                System.getLogger(UsageHistory.class.getName()).log(System.Logger.Level.WARNING,
                        "cannot delete " + file, e);
            }
        }
    }

    /** Writes the history to its file (blocking). Does nothing for an in-memory history. */
    public void save() {
        if (file == null) {
            return;
        }
        Properties p = new Properties();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            p.setProperty(e.getKey(), e.getValue().count() + "," + e.getValue().lastUsed());
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                p.store(out, "code editor completion usage");
            }
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.getLogger(UsageHistory.class.getName()).log(System.Logger.Level.WARNING,
                    "cannot save " + file, e);
        }
    }

    /** Saves on a background thread. */
    public void saveAsync() {
        if (file != null) {
            Thread t = new Thread(this::save, "completion-usage-save");
            t.setDaemon(true);
            t.start();
        }
    }

    private void load() {
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            System.getLogger(UsageHistory.class.getName()).log(System.Logger.Level.WARNING,
                    "cannot read " + file, e);
            return;
        }
        long now = clock.getAsLong();
        for (String k : p.stringPropertyNames()) {
            String[] v = p.getProperty(k).split(",");
            if (v.length != 2) {
                continue;
            }
            try {
                Entry e = new Entry(Integer.parseInt(v[0].trim()), Long.parseLong(v[1].trim()));
                if (weight(e, now) >= DROP_BELOW) {
                    entries.put(k, e);
                }
            } catch (NumberFormatException ex) {
                // skip corrupt line
            }
        }
    }
}
