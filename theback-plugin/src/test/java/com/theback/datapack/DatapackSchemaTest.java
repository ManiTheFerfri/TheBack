package com.theback.datapack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatapackSchemaTest {

    private static final Set<String> EXPECTED_FILES = Set.of(
        "pack.mcmeta",
        "data/theback/dimension_type/enclosed_type.json",
        "data/theback/dimension_type/poolrooms_type.json",
        "data/theback/dimension_type/infinite_field_type.json",
        "data/theback/dimension_type/level324_type.json",
        "data/theback/dimension/level0.json",
        "data/theback/dimension/level1.json",
        "data/theback/dimension/level2.json",
        "data/theback/dimension/poolrooms.json",
        "data/theback/dimension/infinite_field.json",
        "data/theback/dimension/level324.json",
        "data/theback/worldgen/biome/level0_biome.json",
        "data/theback/worldgen/biome/level1_biome.json",
        "data/theback/worldgen/biome/level2_biome.json",
        "data/theback/worldgen/biome/poolrooms_biome.json",
        "data/theback/worldgen/biome/infinite_field_biome.json",
        "data/theback/worldgen/biome/level324_biome.json",
        "data/theback/damage_type/acid_water.json",
        "data/theback/damage_type/smiler.json",
        "data/minecraft/tags/damage_type/bypasses_cooldown.json"
    );

    private static final List<String> LEGACY_DIM_TYPE_KEYS = List.of(
        "fixed_time",
        "default_clock",
        "bed_works",
        "effects",
        "has_raids",
        "natural",
        "piglin_safe",
        "respawn_anchor_works",
        "ultrawarm"
    );

    private static final List<String> SPAWNER_KEYS = List.of(
        "ambient",
        "axolotls",
        "creature",
        "misc",
        "monster",
        "underground_water_creature",
        "water_ambient",
        "water_creature"
    );

    private record DimTypeSpec(String name, boolean hasSkylight, int minY, String skybox, String infiniburn) {
    }

    private record DimSpec(String id, String dimType) {
    }

    private record BiomeSpec(String id, double downfall, boolean hasPrecipitation, String fogColor, String skyColor) {
    }

    private static Path repoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("datapack/pack.mcmeta"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not locate repository root containing datapack/pack.mcmeta");
    }

    private static Path datapackRoot() {
        return repoRoot().resolve("datapack");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readJsonObject(Path path) throws IOException {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        Object parsed = new StrictJsonParser(text).parse();
        return assertInstanceOf(Map.class, parsed, () -> "Expected JSON object in " + path);
    }

    @Test
    void allTwentyDatapackFilesExistAndParseStrictly() throws IOException {
        Path root = datapackRoot();
        Set<String> actual = new TreeSet<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.toList()) {
                if (Files.isRegularFile(p)) {
                    actual.add(root.relativize(p).toString().replace('\\', '/'));
                }
            }
        }
        assertEquals(new TreeSet<>(EXPECTED_FILES), actual);
        assertEquals(20, actual.size());

        for (String rel : actual) {
            readJsonObject(root.resolve(rel));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void packMcmetaHasFormat94_1AndRequiredAttribution() throws IOException {
        Map<String, Object> root = readJsonObject(datapackRoot().resolve("pack.mcmeta"));
        Map<String, Object> pack = (Map<String, Object>) root.get("pack");
        assertEquals(List.of(new BigDecimal("94"), new BigDecimal("1")), pack.get("min_format"));
        assertEquals(List.of(new BigDecimal("94"), new BigDecimal("1")), pack.get("max_format"));

        String description = (String) pack.get("description");
        for (String required : List.of("GPL-3.0", "SpacePotato", "SpacePotatoee", "Herr Chaos", "MetaOne")) {
            assertTrue(description.contains(required), "Missing attribution token: " + required);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void dimensionTypesMatchVerified1_21_11Schema() throws IOException {
        List<DimTypeSpec> specs = List.of(
            new DimTypeSpec("enclosed_type", false, 0, "none", "#minecraft:infiniburn_end"),
            new DimTypeSpec("poolrooms_type", true, -64, "overworld", "#minecraft:infiniburn_end"),
            new DimTypeSpec("infinite_field_type", true, 0, "overworld", "#minecraft:infiniburn_overworld"),
            new DimTypeSpec("level324_type", true, -16, "overworld", "#minecraft:infiniburn_overworld")
        );

        for (DimTypeSpec spec : specs) {
            Path file = datapackRoot().resolve("data/theback/dimension_type/" + spec.name + ".json");
            Map<String, Object> json = readJsonObject(file);

            for (String forbidden : LEGACY_DIM_TYPE_KEYS) {
                assertFalse(json.containsKey(forbidden), spec.name + " must not contain legacy key: " + forbidden);
            }

            assertEquals(new BigDecimal("0.0"), json.get("ambient_light"));
            assertEquals(new BigDecimal("1.0"), json.get("coordinate_scale"));
            assertEquals(Boolean.FALSE, json.get("has_ceiling"));
            assertEquals(Boolean.FALSE, json.get("has_fixed_time"));
            assertEquals(spec.hasSkylight, json.get("has_skylight"));
            assertEquals(new BigDecimal("384"), json.get("height"));
            assertEquals(new BigDecimal("384"), json.get("logical_height"));
            assertEquals(BigDecimal.valueOf(spec.minY), json.get("min_y"));
            assertEquals(spec.skybox, json.get("skybox"));
            assertEquals(spec.infiniburn, json.get("infiniburn"));
            assertEquals("default", json.get("cardinal_light"));
            assertEquals(List.of(), json.get("timelines"));
            assertEquals(new BigDecimal("0"), json.get("monster_spawn_block_light_limit"));

            Map<String, Object> spawnLight = (Map<String, Object>) json.get("monster_spawn_light_level");
            assertEquals("minecraft:uniform", spawnLight.get("type"));
            assertEquals(new BigDecimal("0"), spawnLight.get("min_inclusive"));
            assertEquals(new BigDecimal("0"), spawnLight.get("max_inclusive"));
            assertFalse(spawnLight.containsKey("value"), "monster_spawn_light_level must be flat (no value wrapper)");

            Map<String, Object> attrs = (Map<String, Object>) json.get("attributes");
            Map<String, Object> bedRule = (Map<String, Object>) attrs.get("minecraft:gameplay/bed_rule");
            assertEquals("never", bedRule.get("can_set_spawn"));
            assertEquals("never", bedRule.get("can_sleep"));
            assertEquals(Boolean.FALSE, bedRule.get("explodes"));
            assertEquals(Boolean.FALSE, attrs.get("minecraft:gameplay/can_start_raid"));
            assertEquals(Boolean.TRUE, attrs.get("minecraft:gameplay/piglins_zombify"));
            assertEquals(Boolean.FALSE, attrs.get("minecraft:gameplay/respawn_anchor_works"));
            assertEquals(Boolean.FALSE, attrs.get("minecraft:gameplay/water_evaporates"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void dimensionsReferenceMatchingTypesAndBiomes() throws IOException {
        List<DimSpec> specs = List.of(
            new DimSpec("level0", "theback:enclosed_type"),
            new DimSpec("level1", "theback:enclosed_type"),
            new DimSpec("level2", "theback:enclosed_type"),
            new DimSpec("poolrooms", "theback:poolrooms_type"),
            new DimSpec("infinite_field", "theback:infinite_field_type"),
            new DimSpec("level324", "theback:level324_type")
        );

        for (DimSpec spec : specs) {
            Path file = datapackRoot().resolve("data/theback/dimension/" + spec.id + ".json");
            Map<String, Object> json = readJsonObject(file);
            assertEquals(spec.dimType, json.get("type"));

            Map<String, Object> generator = (Map<String, Object>) json.get("generator");
            assertEquals("minecraft:flat", generator.get("type"));
            Map<String, Object> settings = (Map<String, Object>) generator.get("settings");
            assertEquals("theback:" + spec.id + "_biome", settings.get("biome"));
            assertEquals(List.of(), settings.get("layers"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void biomesMatchVerified1_21_11Schema() throws IOException {
        List<BiomeSpec> specs = List.of(
            new BiomeSpec("level0_biome", 0.0, false, "#000000", "#000000"),
            new BiomeSpec("level1_biome", 0.0, false, "#000000", "#000000"),
            new BiomeSpec("level2_biome", 0.0, false, "#000000", "#000000"),
            new BiomeSpec("poolrooms_biome", 0.4, false, "#ffffff", "#ffffff"),
            new BiomeSpec("infinite_field_biome", 0.4, false, "#c0d8ff", "#78a7ff"),
            new BiomeSpec("level324_biome", 1.0, true, "#c0d8ff", "#78a7ff")
        );

        for (BiomeSpec spec : specs) {
            Path file = datapackRoot().resolve("data/theback/worldgen/biome/" + spec.id + ".json");
            Map<String, Object> json = readJsonObject(file);

            assertEquals(List.of(), json.get("carvers"), spec.id + " carvers must be an empty array");
            assertEquals(0, BigDecimal.valueOf(spec.downfall).compareTo((BigDecimal) json.get("downfall")));
            assertEquals(spec.hasPrecipitation, json.get("has_precipitation"));
            assertEquals(0, new BigDecimal("0.8").compareTo((BigDecimal) json.get("temperature")));
            assertEquals(Map.of(), json.get("spawn_costs"));

            List<Object> features = assertInstanceOf(List.class, json.get("features"));
            assertEquals(11, features.size());
            for (Object slot : features) {
                assertEquals(List.of(), slot);
            }

            Map<String, Object> spawners = (Map<String, Object>) json.get("spawners");
            assertEquals(SPAWNER_KEYS.size(), spawners.size());
            for (String key : SPAWNER_KEYS) {
                assertEquals(List.of(), spawners.get(key), spec.id + " spawner not empty: " + key);
            }

            Map<String, Object> effects = (Map<String, Object>) json.get("effects");
            assertEquals(Map.of("water_color", "#3f76e4"), effects);

            Map<String, Object> attrs = (Map<String, Object>) json.get("attributes");
            assertEquals(spec.fogColor, attrs.get("minecraft:visual/fog_color"));
            assertEquals(spec.skyColor, attrs.get("minecraft:visual/sky_color"));
            assertEquals("#050533", attrs.get("minecraft:visual/water_fog_color"));

            Map<String, Object> ambient = (Map<String, Object>) attrs.get("minecraft:audio/ambient_sounds");
            Map<String, Object> mood = (Map<String, Object>) ambient.get("mood");
            assertEquals(new BigDecimal("8"), mood.get("block_search_extent"));
            assertEquals(0, new BigDecimal("2.0").compareTo((BigDecimal) mood.get("offset")));
            Map<String, Object> moodSound = assertInstanceOf(Map.class, mood.get("sound"),
                spec.id + " mood.sound must be an inline SoundEvent object, not a bare string");
            assertEquals(Map.of("sound_id", "theback:silence"), moodSound);
            assertEquals(new BigDecimal("6000"), mood.get("tick_delay"));
        }
    }

    @Test
    void damageTypesMatchUpstreamVerbatim() throws IOException {
        Path root = repoRoot();
        for (String name : List.of("acid_water.json", "smiler.json")) {
            Path upstream = root.resolve("upstream/src/main/resources/data/spb-revamped/damage_type/" + name);
            Path target = datapackRoot().resolve("data/theback/damage_type/" + name);
            assertArrayEquals(Files.readAllBytes(upstream), Files.readAllBytes(target),
                name + " must match upstream verbatim");
        }

        Map<String, Object> acid = readJsonObject(datapackRoot().resolve("data/theback/damage_type/acid_water.json"));
        assertEquals("burning", acid.get("effects"));
        assertEquals("acid", acid.get("message_id"));
        assertEquals("never", acid.get("scaling"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) acid.get("exhaustion")));

        Map<String, Object> smiler = readJsonObject(datapackRoot().resolve("data/theback/damage_type/smiler.json"));
        assertEquals("hurt", smiler.get("effects"));
        assertEquals("smiler", smiler.get("message_id"));
        assertEquals("never", smiler.get("scaling"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) smiler.get("exhaustion")));

        Map<String, Object> bypassesCooldown = readJsonObject(
            datapackRoot().resolve("data/minecraft/tags/damage_type/bypasses_cooldown.json"));
        assertEquals(List.of("theback:smiler"), bypassesCooldown.get("values"));
    }

    @Test
    void installerExtractsIdempotentlyAndReplacesStaleContent(@TempDir Path tempDir) throws IOException {
        Path source = datapackRoot();
        Path datapacksDir = tempDir.resolve("world/datapacks");
        Path installed = datapacksDir.resolve(DatapackInstaller.DATAPACK_FOLDER_NAME);
        Path marker = installed.resolve(DatapackInstaller.SHA_MARKER_FILE);

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertTrue(Files.isRegularFile(marker));
        String initialSha = Files.readString(marker, StandardCharsets.UTF_8).trim();
        assertEquals(64, initialSha.length());

        // Count all 20 JSON files plus marker.
        try (Stream<Path> walk = Files.walk(installed)) {
            long count = walk.filter(Files::isRegularFile).count();
            assertEquals(21, count);
        }

        FileTime markerTime = Files.getLastModifiedTime(marker);
        assertFalse(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertEquals(markerTime, Files.getLastModifiedTime(marker));

        // Stale extra file triggers clean replacement and gets deleted.
        Path stale = installed.resolve("stale.json");
        Files.writeString(stale, "{}", StandardCharsets.UTF_8);
        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertFalse(Files.exists(stale));

        // Tampered file triggers clean replacement and restores original bytes.
        Path installedMeta = installed.resolve("pack.mcmeta");
        byte[] originalMeta = Files.readAllBytes(source.resolve("pack.mcmeta"));
        Files.writeString(installedMeta, "{\"tampered\":true}", StandardCharsets.UTF_8);
        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertArrayEquals(originalMeta, Files.readAllBytes(installedMeta));

        // Updated source triggers replacement and updates marker SHA.
        Path modifiedSource = tempDir.resolve("source-copy");
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path p : walk.toList()) {
                Path dest = modifiedSource.resolve(source.relativize(p));
                if (Files.isDirectory(p)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(p, dest);
                }
            }
        }
        Files.writeString(modifiedSource.resolve("data/theback/dimension/extra.json"), "{}", StandardCharsets.UTF_8);
        assertTrue(DatapackInstaller.installFromDirectory(modifiedSource, datapacksDir));
        String updatedSha = Files.readString(marker, StandardCharsets.UTF_8).trim();
        assertNotEquals(initialSha, updatedSha);
        assertTrue(Files.isRegularFile(installed.resolve("data/theback/dimension/extra.json")));

        // Switching back to original source removes extra.json and restores original SHA.
        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertFalse(Files.exists(installed.resolve("data/theback/dimension/extra.json")));
        assertEquals(initialSha, Files.readString(marker, StandardCharsets.UTF_8).trim());
    }

    @Test
    void installerTreatsCorruptMarkerBytesAsStaleAndReinstalls(@TempDir Path tempDir) throws IOException {
        Path source = datapackRoot();
        Path datapacksDir = tempDir.resolve("world/datapacks");
        Path installed = datapacksDir.resolve(DatapackInstaller.DATAPACK_FOLDER_NAME);
        Path marker = installed.resolve(DatapackInstaller.SHA_MARKER_FILE);

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        String expectedSha = Files.readString(marker, StandardCharsets.UTF_8).trim();

        // Corrupt the marker with invalid UTF-8 bytes (0xFF).
        Files.write(marker, new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFE, '\n'});

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertEquals(expectedSha, Files.readString(marker, StandardCharsets.UTF_8).trim());
        assertArrayEquals(
            Files.readAllBytes(source.resolve("pack.mcmeta")),
            Files.readAllBytes(installed.resolve("pack.mcmeta"))
        );
    }

    @Test
    void installerRecoversMatchingBackupWithoutRewriteAndCleansLeftovers(@TempDir Path tempDir) throws IOException {
        Path source = datapackRoot();
        Path datapacksDir = tempDir.resolve("world/datapacks");
        Path installed = datapacksDir.resolve(DatapackInstaller.DATAPACK_FOLDER_NAME);
        Path marker = installed.resolve(DatapackInstaller.SHA_MARKER_FILE);
        Path backupDir = datapacksDir.resolve(DatapackInstaller.BACKUP_FOLDER_NAME);
        Path stagingDir = datapacksDir.resolve(DatapackInstaller.STAGING_FOLDER_NAME);

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        FileTime preservedTime = FileTime.fromMillis(1_700_000_000_000L);
        Files.setLastModifiedTime(marker, preservedTime);

        // Simulate crash between moving target -> backup and staging -> target.
        Files.move(installed, backupDir);
        Files.createDirectories(stagingDir);
        Files.writeString(stagingDir.resolve("partial.json"), "{}", StandardCharsets.UTF_8);

        assertFalse(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertTrue(Files.isDirectory(installed));
        assertEquals(preservedTime, Files.getLastModifiedTime(marker));
        assertFalse(Files.exists(backupDir));
        assertFalse(Files.exists(stagingDir));
    }

    @Test
    void installerRecoversStaleBackupThenUpdatesCleanly(@TempDir Path tempDir) throws IOException {
        Path source = datapackRoot();
        Path datapacksDir = tempDir.resolve("world/datapacks");
        Path installed = datapacksDir.resolve(DatapackInstaller.DATAPACK_FOLDER_NAME);
        Path marker = installed.resolve(DatapackInstaller.SHA_MARKER_FILE);
        Path backupDir = datapacksDir.resolve(DatapackInstaller.BACKUP_FOLDER_NAME);
        Path stagingDir = datapacksDir.resolve(DatapackInstaller.STAGING_FOLDER_NAME);

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        String expectedSha = Files.readString(marker, StandardCharsets.UTF_8).trim();

        // Simulate crash where backup holds a stale install.
        Files.writeString(installed.resolve("old.json"), "{}", StandardCharsets.UTF_8);
        Files.writeString(marker, "0".repeat(64) + "\n", StandardCharsets.UTF_8);
        Files.move(installed, backupDir);
        Files.createDirectories(stagingDir);
        Files.writeString(stagingDir.resolve("partial.json"), "{}", StandardCharsets.UTF_8);

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertTrue(Files.isDirectory(installed));
        assertFalse(Files.exists(installed.resolve("old.json")));
        assertEquals(expectedSha, Files.readString(marker, StandardCharsets.UTF_8).trim());
        assertFalse(Files.exists(backupDir));
        assertFalse(Files.exists(stagingDir));
    }

    @Test
    void installerCleansStrandedBackupAndStagingWhenTargetIsUpToDate(@TempDir Path tempDir) throws IOException {
        Path source = datapackRoot();
        Path datapacksDir = tempDir.resolve("world/datapacks");
        Path installed = datapacksDir.resolve(DatapackInstaller.DATAPACK_FOLDER_NAME);
        Path marker = installed.resolve(DatapackInstaller.SHA_MARKER_FILE);
        Path backupDir = datapacksDir.resolve(DatapackInstaller.BACKUP_FOLDER_NAME);
        Path stagingDir = datapacksDir.resolve(DatapackInstaller.STAGING_FOLDER_NAME);

        assertTrue(DatapackInstaller.installFromDirectory(source, datapacksDir));
        FileTime markerTime = Files.getLastModifiedTime(marker);

        Files.createDirectories(backupDir);
        Files.writeString(backupDir.resolve("obsolete.json"), "{}", StandardCharsets.UTF_8);
        Files.createDirectories(stagingDir);
        Files.writeString(stagingDir.resolve("leftover.json"), "{}", StandardCharsets.UTF_8);

        assertFalse(DatapackInstaller.installFromDirectory(source, datapacksDir));
        assertEquals(markerTime, Files.getLastModifiedTime(marker));
        assertFalse(Files.exists(backupDir));
        assertFalse(Files.exists(stagingDir));
    }

    /**
     * Minimal strict JSON parser (RFC 8259 + duplicate-key rejection) to keep this test zero-dependency.
     */
    private static final class StrictJsonParser {
        private final String input;
        private int pos;

        StrictJsonParser(String input) {
            this.input = input;
        }

        Object parse() {
            skipWs();
            Object value = parseValue();
            skipWs();
            if (pos != input.length()) {
                throw error("Trailing content");
            }
            return value;
        }

        private Object parseValue() {
            skipWs();
            if (pos >= input.length()) {
                throw error("Unexpected end of input");
            }
            return switch (input.charAt(pos)) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                String key = parseString();
                if (map.containsKey(key)) {
                    throw error("Duplicate key: " + key);
                }
                skipWs();
                expect(':');
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (peek('}')) {
                    pos++;
                    return map;
                }
                expect(',');
            }
        }

        private List<Object> parseArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (peek(']')) {
                    pos++;
                    return list;
                }
                expect(',');
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c < 0x20) {
                    throw error("Unescaped control char in string");
                }
                if (c == '\\') {
                    if (pos >= input.length()) {
                        throw error("Unterminated escape");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > input.length()) {
                                throw error("Short unicode escape");
                            }
                            sb.append((char) Integer.parseInt(input.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw error("Invalid escape: \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw error("Unterminated string");
        }

        private Object parseLiteral(String literal, Object value) {
            if (!input.startsWith(literal, pos)) {
                throw error("Expected " + literal);
            }
            pos += literal.length();
            return value;
        }

        private BigDecimal parseNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            if (peek('0')) {
                pos++;
            } else {
                consumeDigits();
            }
            if (peek('.')) {
                pos++;
                consumeDigits();
            }
            if (peek('e') || peek('E')) {
                pos++;
                if (peek('+') || peek('-')) {
                    pos++;
                }
                consumeDigits();
            }
            return new BigDecimal(input.substring(start, pos));
        }

        private void consumeDigits() {
            int start = pos;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                pos++;
            }
            if (pos == start) {
                throw error("Expected digit");
            }
        }

        private void skipWs() {
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private boolean peek(char c) {
            return pos < input.length() && input.charAt(pos) == c;
        }

        private void expect(char c) {
            if (!peek(c)) {
                throw error("Expected '" + c + "'");
            }
            pos++;
        }

        private IllegalArgumentException error(String msg) {
            return new IllegalArgumentException(msg + " at position " + pos);
        }
    }
}
