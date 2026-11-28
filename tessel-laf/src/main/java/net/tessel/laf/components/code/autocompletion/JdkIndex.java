package net.tessel.laf.components.code.autocompletion;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.module.ModuleDescriptor;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Index of the public top-level types of the JDK's exported {@code java.*} module packages,
 * built from the {@code jrt:/} file system by reading class-file headers (no class loading).
 * No Swing dependency.
 *
 * <p>Building takes about a second, so it runs once in the background and the result is
 * cached in {@code <config dir>/jdk-types.txt} together with the JDK version and home; a
 * different JDK rebuilds the cache. All instances of one JVM share the index through
 * {@link #shared()} (the only shared state of the completion package; it is immutable once
 * loaded). Until loading completes, {@link #isReady()} is {@code false} and lookups return
 * nothing.</p>
 */
public final class JdkIndex implements JavaTypeResolver.ClassIndex {

    /**
     * An indexed type.
     *
     * @param fqcn fully qualified name
     * @param kind 'C' class, 'I' interface, 'E' enum, 'A' annotation, 'R' record
     */
    public record Entry(String fqcn, char kind) {

        /**
         * Returns the simple name.
         *
         * @return the part after the last '.'
         */
        public String simpleName() {
            return fqcn.substring(fqcn.lastIndexOf('.') + 1);
        }

        /**
         * Returns the package.
         *
         * @return the part before the last '.'
         */
        public String packageName() {
            int dot = fqcn.lastIndexOf('.');
            return dot < 0 ? "" : fqcn.substring(0, dot);
        }
    }

    private static final System.Logger LOG = System.getLogger(JdkIndex.class.getName());
    private static final String FORMAT = "v1";

    private static final class Holder {
        static final JdkIndex SHARED = new JdkIndex(UsageHistory.configDirectory().resolve("jdk-types.txt"));
    }

    private final Path cacheFile;
    private final AtomicBoolean started = new AtomicBoolean();
    private final CompletableFuture<Void> loaded = new CompletableFuture<>();
    private volatile Map<String, List<Entry>> bySimpleName = Map.of();
    private volatile Set<String> fqcns = Set.of();
    private volatile Set<String> packages = Set.of();
    private volatile List<Entry> all = List.of();

    /**
     * Creates an index that caches to a file. Call {@link #startLoading()} to load it.
     *
     * @param cacheFile the cache file, or {@code null} for no disk cache
     */
    public JdkIndex(Path cacheFile) {
        this.cacheFile = cacheFile;
    }

    /**
     * Returns the index shared by all editors of this JVM, starting to load it on first use.
     *
     * @return the shared index
     */
    public static JdkIndex shared() {
        Holder.SHARED.startLoading();
        return Holder.SHARED;
    }

    /**
     * Starts loading in a background thread (only the first call has an effect).
     *
     * @return a future completed when the index is ready
     */
    public CompletableFuture<Void> startLoading() {
        if (started.compareAndSet(false, true)) {
            Thread th = new Thread(() -> {
                try {
                    List<Entry> entries = cacheFile != null ? readCache() : null;
                    if (entries == null) {
                        entries = scan();
                        if (cacheFile != null) {
                            writeCache(entries);
                        }
                    }
                    install(entries);
                    loaded.complete(null);
                } catch (RuntimeException e) {
                    LOG.log(System.Logger.Level.WARNING, "JDK index failed", e);
                    loaded.completeExceptionally(e);
                }
            }, "jdk-type-index");
            th.setDaemon(true);
            th.setPriority(Thread.MIN_PRIORITY);
            th.start();
        }
        return loaded;
    }

    /**
     * Returns whether the index has been loaded.
     *
     * @return {@code true} when lookups are available
     */
    public boolean isReady() {
        return loaded.isDone() && !loaded.isCompletedExceptionally();
    }

    /**
     * Returns all indexed types.
     *
     * @return the entries
     */
    public List<Entry> entries() {
        return all;
    }

    /**
     * Returns the types with a simple name.
     *
     * @param simpleName the name
     * @return matching entries, possibly empty
     */
    public List<Entry> bySimpleName(String simpleName) {
        return bySimpleName.getOrDefault(simpleName, List.of());
    }

    @Override
    public List<String> fqcnsForSimpleName(String simpleName) {
        List<String> out = new ArrayList<>();
        for (Entry e : bySimpleName(simpleName)) {
            out.add(e.fqcn());
        }
        return out;
    }

    @Override
    public boolean isClass(String fqcn) {
        return fqcns.contains(fqcn);
    }

    @Override
    public boolean isPackage(String pkg) {
        return packages.contains(pkg);
    }

    /**
     * Returns the indexed types and direct sub-packages of a package.
     *
     * @param pkg package name
     * @return types (as entries) of that package
     */
    public List<Entry> typesIn(String pkg) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : all) {
            if (e.packageName().equals(pkg)) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * Returns the direct sub-package names of a package (or the top-level packages for "").
     *
     * @param pkg package name
     * @return simple names of the sub-packages
     */
    public Set<String> subPackages(String pkg) {
        Set<String> out = new java.util.TreeSet<>();
        String p = pkg.isEmpty() ? "" : pkg + ".";
        for (String q : packages) {
            if (q.startsWith(p) && q.length() > p.length()) {
                String rest = q.substring(p.length());
                int dot = rest.indexOf('.');
                out.add(dot < 0 ? rest : rest.substring(0, dot));
            }
        }
        return out;
    }

    private void install(List<Entry> entries) {
        Map<String, List<Entry>> map = new HashMap<>();
        Set<String> names = new HashSet<>();
        Set<String> pkgs = new HashSet<>();
        for (Entry e : entries) {
            map.computeIfAbsent(e.simpleName(), k -> new ArrayList<>()).add(e);
            names.add(e.fqcn());
            String pk = e.packageName();
            while (!pk.isEmpty() && pkgs.add(pk)) {
                int dot = pk.lastIndexOf('.');
                pk = dot < 0 ? "" : pk.substring(0, dot);
            }
        }
        map.replaceAll((k, v) -> List.copyOf(v));
        all = List.copyOf(entries);
        fqcns = Collections.unmodifiableSet(names);
        packages = Collections.unmodifiableSet(pkgs);
        bySimpleName = Collections.unmodifiableMap(map);
    }

    private static String header() {
        return FORMAT + " " + Runtime.version() + " " + System.getProperty("java.home");
    }

    private List<Entry> readCache() {
        if (!Files.isRegularFile(cacheFile)) {
            return null;
        }
        try (BufferedReader r = Files.newBufferedReader(cacheFile, StandardCharsets.UTF_8)) {
            if (!header().equals(r.readLine())) {
                return null;
            }
            List<Entry> out = new ArrayList<>();
            String line;
            while ((line = r.readLine()) != null) {
                if (line.length() > 2 && line.charAt(1) == ' ') {
                    out.add(new Entry(line.substring(2), line.charAt(0)));
                }
            }
            return out;
        } catch (IOException e) {
            return null;
        }
    }

    private void writeCache(List<Entry> entries) {
        try {
            Files.createDirectories(cacheFile.getParent());
            Path tmp = cacheFile.resolveSibling(cacheFile.getFileName() + ".tmp");
            try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                w.write(header());
                w.newLine();
                for (Entry e : entries) {
                    w.write(e.kind());
                    w.write(' ');
                    w.write(e.fqcn());
                    w.newLine();
                }
            }
            Files.move(tmp, cacheFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.INFO, "cannot write JDK index cache " + cacheFile, e);
        }
    }

    /**
     * Scans the running JDK (blocking).
     *
     * @return the public top-level types of exported java.* packages
     */
    static List<Entry> scan() {
        List<Entry> out = new ArrayList<>();
        FileSystem jrt;
        try {
            jrt = FileSystems.getFileSystem(URI.create("jrt:/"));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.INFO, "no jrt file system", e);
            return out;
        }
        for (Module module : ModuleLayer.boot().modules()) {
            String mod = module.getName();
            if (!mod.startsWith("java.")) {
                continue;
            }
            for (ModuleDescriptor.Exports ex : module.getDescriptor().exports()) {
                if (ex.isQualified()) {
                    continue;
                }
                Path dir = jrt.getPath("/modules", mod, ex.source().replace('.', '/'));
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.class")) {
                    for (Path p : ds) {
                        String file = p.getFileName().toString();
                        if (file.indexOf('$') >= 0 || file.startsWith("package-info") || file.startsWith("module-info")) {
                            continue;
                        }
                        char kind = publicKind(p);
                        if (kind != 0) {
                            out.add(new Entry(ex.source() + "." + file.substring(0, file.length() - 6), kind));
                        }
                    }
                } catch (IOException e) {
                    LOG.log(System.Logger.Level.DEBUG, "cannot list " + dir, e);
                }
            }
        }
        out.sort((a, b) -> a.fqcn().compareTo(b.fqcn()));
        return out;
    }

    /** Reads the class-file header; returns the kind of a public type or 0. */
    private static char publicKind(Path classFile) {
        try (InputStream in = Files.newInputStream(classFile);
             DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(in, 4096))) {
            if (d.readInt() != 0xCAFEBABE) {
                return 0;
            }
            d.readUnsignedShort();
            d.readUnsignedShort();
            int count = d.readUnsignedShort();
            String[] utf8 = new String[count];
            int[] classNameIndex = new int[count];
            for (int i = 1; i < count; i++) {
                int tag = d.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf8[i] = d.readUTF();
                    case 7 -> classNameIndex[i] = d.readUnsignedShort();
                    case 8, 16, 19, 20 -> d.readUnsignedShort();
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> d.readInt();
                    case 5, 6 -> {
                        d.readLong();
                        i++;
                    }
                    case 15 -> {
                        d.readUnsignedByte();
                        d.readUnsignedShort();
                    }
                    default -> {
                        return 0;
                    }
                }
            }
            int access = d.readUnsignedShort();
            d.readUnsignedShort();
            int superIndex = d.readUnsignedShort();
            if ((access & 0x0001) == 0) {
                return 0;
            }
            if ((access & 0x2000) != 0) {
                return 'A';
            }
            if ((access & 0x0200) != 0) {
                return 'I';
            }
            if ((access & 0x4000) != 0) {
                return 'E';
            }
            String sup = superIndex > 0 && classNameIndex[superIndex] > 0 ? utf8[classNameIndex[superIndex]] : null;
            return "java/lang/Record".equals(sup) ? 'R' : 'C';
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }
}
