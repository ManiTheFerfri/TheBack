package com.theback.nbt;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.NbtReader.CompoundTag;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lazy, thread-safe cached loader for structure templates bundled under
 * {@code /data/spb-revamped/structures/<relativePath>.nbt}.
 *
 * <p>Accepts relative paths with or without the {@code .nbt} suffix. Returns {@link Optional#empty()}
 * when the resource does not exist (including the intentionally absent
 * {@code poolrooms/dark/megaroom_16x16_1} and {@code poolrooms/dark/megaroom_16x24_3} NBTs), and throws
 * on corrupt NBTs or unknown palette blocks.
 */
public final class StructureRepository {
    public static final String DEFAULT_RESOURCE_PREFIX = "/data/spb-revamped/structures/";

    private final CarrierRegistry carrierRegistry;
    private final ClassLoader classLoader;
    private final String resourcePrefix;
    private final ConcurrentHashMap<String, Optional<StructureTemplate>> cache = new ConcurrentHashMap<>();

    public StructureRepository(CarrierRegistry carrierRegistry) {
        this(carrierRegistry, StructureRepository.class.getClassLoader(), DEFAULT_RESOURCE_PREFIX);
    }

    public StructureRepository(CarrierRegistry carrierRegistry, ClassLoader classLoader, String resourcePrefix) {
        this.carrierRegistry = Objects.requireNonNull(carrierRegistry, "carrierRegistry");
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
        Objects.requireNonNull(resourcePrefix, "resourcePrefix");
        String normalized = resourcePrefix.startsWith("/") ? resourcePrefix.substring(1) : resourcePrefix;
        if (!normalized.isEmpty() && !normalized.endsWith("/")) {
            normalized = normalized + "/";
        }
        this.resourcePrefix = normalized;
    }

    /**
     * Loads and caches a structure template by relative path (with or without {@code .nbt} suffix).
     * Returns {@link Optional#empty()} if absent; throws on corrupt NBT or unknown palette block.
     */
    public Optional<StructureTemplate> find(String relativePath) {
        String key = normalizePath(relativePath);
        return cache.computeIfAbsent(key, this::loadTemplate);
    }

    /**
     * Loads a structure template by relative path, throwing {@link IllegalStateException} if missing.
     */
    public StructureTemplate require(String relativePath) {
        String key = normalizePath(relativePath);
        return find(key).orElseThrow(() -> new IllegalStateException("Missing structure NBT: " + key));
    }

    public int cachedEntryCount() {
        return cache.size();
    }

    private Optional<StructureTemplate> loadTemplate(String normalizedKey) {
        String resourcePath = resourcePrefix + normalizedKey + ".nbt";
        try (InputStream in = classLoader.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return Optional.empty();
            }
            CompoundTag root = NbtReader.read(in);
            return Optional.of(StructureTemplate.fromNbt(normalizedKey, root, carrierRegistry));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to parse structure NBT: " + resourcePath, e);
        }
    }

    static String normalizePath(String relativePath) {
        if (relativePath == null) {
            throw new IllegalArgumentException("Structure path must not be null");
        }
        String s = relativePath.trim().replace('\\', '/');
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        if (s.endsWith(".nbt")) {
            s = s.substring(0, s.length() - 4);
        }
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Structure path must not be blank");
        }
        for (String segment : s.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Invalid structure path segment in '" + relativePath + "'");
            }
        }
        return s;
    }
}
