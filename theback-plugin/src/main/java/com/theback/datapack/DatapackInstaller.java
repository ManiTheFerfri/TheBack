package com.theback.datapack;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Extracts and maintains the bundled {@code theback-datapack} inside a world's {@code datapacks/} directory.
 * Uses a deterministic SHA-256 marker plus full directory content verification to skip redundant rewrites
 * and atomically replace stale or tampered installations without leaving obsolete files behind.
 */
public final class DatapackInstaller {

    public static final String DATAPACK_FOLDER_NAME = "theback-datapack";
    public static final String SHA_MARKER_FILE = ".theback-sha256";
    public static final String RESOURCE_PREFIX = "datapack/";

    private DatapackInstaller() {
    }

    /**
     * Installs or updates {@code theback-datapack} under {@code worldDatapacksDir} from the bundled plugin resources.
     *
     * @param worldDatapacksDir path to the target world's {@code datapacks} directory
     * @return {@code true} if the datapack was freshly installed or replaced; {@code false} if already up to date
     * @throws IOException if the bundled datapack cannot be located or filesystem operations fail
     */
    public static boolean ensureInstalled(Path worldDatapacksDir) throws IOException {
        Map<String, byte[]> entries = loadBundledEntries();
        return installEntries(entries, worldDatapacksDir);
    }

    /**
     * Installs or updates {@code theback-datapack} under {@code worldDatapacksDir} from a source directory.
     *
     * @param sourceDir         directory containing {@code pack.mcmeta} and datapack {@code data/} files
     * @param worldDatapacksDir path to the target world's {@code datapacks} directory
     * @return {@code true} if the datapack was freshly installed or replaced; {@code false} if already up to date
     * @throws IOException if reading {@code sourceDir} or writing to {@code worldDatapacksDir} fails
     */
    public static boolean installFromDirectory(Path sourceDir, Path worldDatapacksDir) throws IOException {
        if (!Files.isDirectory(sourceDir)) {
            throw new IOException("Datapack source directory does not exist: " + sourceDir);
        }
        Map<String, byte[]> entries = readDirectoryEntries(sourceDir);
        return installEntries(entries, worldDatapacksDir);
    }

    /**
     * Computes the deterministic SHA-256 digest over all regular files in {@code dir},
     * excluding {@link #SHA_MARKER_FILE}.
     */
    static String computeDirectorySha256(Path dir) throws IOException {
        return computeSha256(readDirectoryEntries(dir));
    }

    private static boolean installEntries(Map<String, byte[]> entries, Path worldDatapacksDir) throws IOException {
        if (entries.isEmpty()) {
            throw new IOException("Bundled datapack is empty");
        }
        if (!entries.containsKey("pack.mcmeta")) {
            throw new IOException("Datapack is missing pack.mcmeta");
        }

        String expectedSha = computeSha256(entries);
        Files.createDirectories(worldDatapacksDir);
        Path targetDir = worldDatapacksDir.resolve(DATAPACK_FOLDER_NAME);

        if (isUpToDate(targetDir, expectedSha)) {
            return false;
        }

        long stamp = System.nanoTime();
        Path tempDir = worldDatapacksDir.resolve("." + DATAPACK_FOLDER_NAME + ".tmp-" + stamp);
        Path backupDir = worldDatapacksDir.resolve("." + DATAPACK_FOLDER_NAME + ".old-" + stamp);

        try {
            Files.createDirectories(tempDir);
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                Path destination = resolveSafe(tempDir, entry.getKey());
                Path parent = destination.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.write(destination, entry.getValue());
            }
            Files.writeString(tempDir.resolve(SHA_MARKER_FILE), expectedSha + "\n", StandardCharsets.UTF_8);

            replaceDirectory(targetDir, tempDir, backupDir);
            return true;
        } finally {
            if (Files.exists(tempDir)) {
                deleteRecursively(tempDir);
            }
        }
    }

    private static boolean isUpToDate(Path targetDir, String expectedSha) throws IOException {
        if (!Files.isDirectory(targetDir)) {
            return false;
        }
        Path marker = targetDir.resolve(SHA_MARKER_FILE);
        if (!Files.isRegularFile(marker)) {
            return false;
        }
        String recordedSha = Files.readString(marker, StandardCharsets.UTF_8).trim();
        if (!expectedSha.equals(recordedSha)) {
            return false;
        }
        return expectedSha.equals(computeDirectorySha256(targetDir));
    }

    private static void replaceDirectory(Path targetDir, Path tempDir, Path backupDir) throws IOException {
        if (Files.exists(targetDir)) {
            moveDirectory(targetDir, backupDir);
            try {
                moveDirectory(tempDir, targetDir);
            } catch (IOException moveFailure) {
                try {
                    moveDirectory(backupDir, targetDir);
                } catch (IOException rollbackFailure) {
                    moveFailure.addSuppressed(rollbackFailure);
                }
                throw moveFailure;
            }
            deleteRecursively(backupDir);
        } else {
            moveDirectory(tempDir, targetDir);
        }
    }

    private static void moveDirectory(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, destination);
        }
    }

    private static Map<String, byte[]> loadBundledEntries() throws IOException {
        CodeSource codeSource = DatapackInstaller.class.getProtectionDomain().getCodeSource();
        if (codeSource != null && codeSource.getLocation() != null) {
            try {
                Path location = Path.of(codeSource.getLocation().toURI());
                if (Files.isRegularFile(location)) {
                    Map<String, byte[]> jarEntries = readJarEntries(location);
                    if (!jarEntries.isEmpty()) {
                        return jarEntries;
                    }
                } else if (Files.isDirectory(location)) {
                    Path datapackDir = location.resolve("datapack");
                    if (Files.isDirectory(datapackDir)) {
                        return readDirectoryEntries(datapackDir);
                    }
                }
            } catch (URISyntaxException | IllegalArgumentException ignored) {
                // Fall through to classloader resource lookup.
            }
        }

        ClassLoader classLoader = DatapackInstaller.class.getClassLoader();
        URL markerUrl = classLoader != null ? classLoader.getResource(RESOURCE_PREFIX + "pack.mcmeta") : null;
        if (markerUrl != null) {
            try {
                URI uri = markerUrl.toURI();
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    Path datapackDir = Path.of(uri).getParent();
                    if (datapackDir != null && Files.isDirectory(datapackDir)) {
                        return readDirectoryEntries(datapackDir);
                    }
                } else if ("jar".equalsIgnoreCase(uri.getScheme())) {
                    String raw = uri.getRawSchemeSpecificPart();
                    int sep = raw.indexOf("!/");
                    if (sep > 0) {
                        Path jarPath = Path.of(URI.create(raw.substring(0, sep)));
                        return readJarEntries(jarPath);
                    }
                }
            } catch (URISyntaxException | IllegalArgumentException ignored) {
                // Handled by exception below.
            }
        }

        throw new IOException("Could not locate bundled datapack resources under '" + RESOURCE_PREFIX + "'");
    }

    private static Map<String, byte[]> readJarEntries(Path jarPath) throws IOException {
        Map<String, byte[]> entries = new TreeMap<>();
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> enumeration = jar.entries();
            while (enumeration.hasMoreElements()) {
                JarEntry entry = enumeration.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith(RESOURCE_PREFIX)) {
                    continue;
                }
                String relative = name.substring(RESOURCE_PREFIX.length());
                if (relative.isEmpty() || SHA_MARKER_FILE.equals(relative)) {
                    continue;
                }
                try (InputStream in = jar.getInputStream(entry)) {
                    entries.put(relative, in.readAllBytes());
                }
            }
        }
        return entries;
    }

    private static Map<String, byte[]> readDirectoryEntries(Path rootDir) throws IOException {
        Path normalizedRoot = rootDir.toAbsolutePath().normalize();
        Map<String, byte[]> entries = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(normalizedRoot)) {
            for (Path path : walk.toList()) {
                if (!Files.isRegularFile(path)) {
                    continue;
                }
                String relative = normalizedRoot.relativize(path).toString().replace('\\', '/');
                if (SHA_MARKER_FILE.equals(relative)) {
                    continue;
                }
                entries.put(relative, Files.readAllBytes(path));
            }
        }
        return entries;
    }

    private static Path resolveSafe(Path baseDir, String relativePath) throws IOException {
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase.resolve(relativePath).normalize();
        if (!resolved.startsWith(normalizedBase)) {
            throw new IOException("Refusing to write outside datapack target directory: " + relativePath);
        }
        return resolved;
    }

    private static String computeSha256(Map<String, byte[]> sortedEntries) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, byte[]> entry : sortedEntries.entrySet()) {
                byte[] keyBytes = entry.getKey().getBytes(StandardCharsets.UTF_8);
                byte[] valueBytes = entry.getValue();
                digest.update(keyBytes);
                digest.update((byte) 0);
                digest.update(Integer.toString(valueBytes.length).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(valueBytes);
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 digest unavailable", e);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (exc != null) {
                    throw exc;
                }
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
