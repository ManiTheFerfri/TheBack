package com.theback.mechanics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Loads and rolls the bundled upstream {@code /data/spb-revamped/loot_tables/crate_loot_table.json}
 * using exact vanilla {@code LootPool} semantics ({@code bonus_rolls} multiplied by {@code luck},
 * {@code set_count} with {@code add=true} added to base count {@code 1}).
 */
public final class CrateLootTable {
    public static final String BUNDLED_PATH = "/data/spb-revamped/loot_tables/crate_loot_table.json";
    private static final String UPSTREAM_PREFIX = "spb-revamped:";
    private static final String THEBACK_PREFIX = "theback:";

    public record LootRoll(String itemId, int count) {
        public LootRoll {
            Objects.requireNonNull(itemId, "itemId");
            if (count < 1) {
                throw new IllegalArgumentException("LootRoll count must be >= 1: " + count);
            }
        }
    }

    public record IntRange(int min, int max) {
        public IntRange {
            if (max < min) {
                throw new IllegalArgumentException("Invalid IntRange: min=" + min + " max=" + max);
            }
        }

        public int sample(Random rng) {
            Objects.requireNonNull(rng, "rng");
            if (min == max) {
                return min;
            }
            return rng.nextInt(min, max + 1);
        }
    }

    public record SetCountFunction(IntRange count, boolean add) {
        public SetCountFunction {
            Objects.requireNonNull(count, "count");
        }
    }

    public record LootEntry(String itemId, int weight, List<SetCountFunction> countFunctions) {
        public LootEntry {
            Objects.requireNonNull(itemId, "itemId");
            if (weight <= 0) {
                throw new IllegalArgumentException("LootEntry weight must be > 0: " + weight);
            }
            countFunctions = List.copyOf(Objects.requireNonNull(countFunctions, "countFunctions"));
        }
    }

    public record LootPool(IntRange rolls, double bonusRolls, List<LootEntry> entries, int totalWeight) {
        public LootPool {
            Objects.requireNonNull(rolls, "rolls");
            entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
            if (entries.isEmpty() || totalWeight <= 0) {
                throw new IllegalArgumentException("LootPool must have at least one positive-weight entry");
            }
        }
    }

    private final List<LootPool> pools;

    public CrateLootTable(List<LootPool> pools) {
        this.pools = List.copyOf(Objects.requireNonNull(pools, "pools"));
    }

    public static CrateLootTable loadBundled() {
        try (InputStream in = CrateLootTable.class.getResourceAsStream(BUNDLED_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled loot table: " + BUNDLED_PATH);
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return load(reader);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + BUNDLED_PATH, e);
        }
    }

    public static CrateLootTable load(Reader reader) {
        Objects.requireNonNull(reader, "reader");
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        JsonArray poolsArr = root.getAsJsonArray("pools");
        List<LootPool> pools = new ArrayList<>();
        if (poolsArr != null) {
            for (JsonElement poolEl : poolsArr) {
                JsonObject poolObj = poolEl.getAsJsonObject();
                IntRange rolls = parseRange(poolObj.get("rolls"));
                double bonusRolls = poolObj.has("bonus_rolls") ? poolObj.get("bonus_rolls").getAsDouble() : 0.0;
                JsonArray entriesArr = poolObj.getAsJsonArray("entries");
                List<LootEntry> entries = new ArrayList<>();
                int totalWeight = 0;
                for (JsonElement entryEl : entriesArr) {
                    JsonObject entryObj = entryEl.getAsJsonObject();
                    String type = entryObj.has("type") ? entryObj.get("type").getAsString() : "minecraft:item";
                    if (!"minecraft:item".equals(type)) {
                        continue;
                    }
                    String itemId = normalizeItemId(entryObj.get("name").getAsString());
                    int weight = entryObj.has("weight") ? entryObj.get("weight").getAsInt() : 1;
                    List<SetCountFunction> countFunctions = new ArrayList<>();
                    if (entryObj.has("functions") && entryObj.get("functions").isJsonArray()) {
                        for (JsonElement fnEl : entryObj.getAsJsonArray("functions")) {
                            JsonObject fnObj = fnEl.getAsJsonObject();
                            String fnName = fnObj.get("function").getAsString();
                            if ("minecraft:set_count".equals(fnName)) {
                                IntRange countRange = parseRange(fnObj.get("count"));
                                boolean add = fnObj.has("add") && fnObj.get("add").getAsBoolean();
                                countFunctions.add(new SetCountFunction(countRange, add));
                            }
                        }
                    }
                    entries.add(new LootEntry(itemId, weight, countFunctions));
                    totalWeight += weight;
                }
                pools.add(new LootPool(rolls, bonusRolls, entries, totalWeight));
            }
        }
        return new CrateLootTable(pools);
    }

    public List<LootPool> pools() {
        return pools;
    }

    public List<LootRoll> roll(Random rng) {
        return roll(rng, 0.0);
    }

    /**
     * Performs a pure, server-less loot roll matching vanilla {@code LootPool} semantics.
     */
    public List<LootRoll> roll(Random rng, double luck) {
        Objects.requireNonNull(rng, "rng");
        List<LootRoll> results = new ArrayList<>();
        for (LootPool pool : pools) {
            int baseRolls = pool.rolls().sample(rng);
            int bonus = (int) Math.floor(pool.bonusRolls() * luck);
            int totalRolls = Math.max(0, baseRolls + bonus);
            for (int r = 0; r < totalRolls; r++) {
                LootEntry entry = pickWeighted(pool, rng);
                int count = 1;
                for (SetCountFunction fn : entry.countFunctions()) {
                    int value = fn.count().sample(rng);
                    count = fn.add() ? count + value : value;
                }
                if (count > 0) {
                    results.add(new LootRoll(entry.itemId(), count));
                }
            }
        }
        return Collections.unmodifiableList(results);
    }

    public List<ItemStack> rollItemStacks(Random rng, double luck) {
        List<LootRoll> rolls = roll(rng, luck);
        List<ItemStack> items = new ArrayList<>(rolls.size());
        for (LootRoll roll : rolls) {
            items.add(createItem(roll));
        }
        return items;
    }

    /**
     * Places rolled items into distinct random empty slots of the given crate inventory.
     */
    public static void populateInventory(Inventory inventory, List<ItemStack> items, Random rng) {
        Objects.requireNonNull(inventory, "inventory");
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(rng, "rng");
        int size = inventory.getSize();
        List<Integer> slots = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ItemStack existing = inventory.getItem(i);
            if (existing == null || existing.isEmpty()) {
                slots.add(i);
            }
        }
        Collections.shuffle(slots, rng);
        int idx = 0;
        for (ItemStack item : items) {
            if (item == null || item.isEmpty() || idx >= slots.size()) {
                break;
            }
            inventory.setItem(slots.get(idx++), item);
        }
    }

    private static ItemStack createItem(LootRoll roll) {
        return switch (roll.itemId()) {
            case BackroomsItems.BACKSHROOM_ID -> BackroomsItems.createBackshroom(roll.count());
            case BackroomsItems.CANNED_FOOD_ID -> BackroomsItems.createCannedFood(roll.count());
            default -> throw new IllegalStateException("Unsupported crate loot item ID: " + roll.itemId());
        };
    }

    private static LootEntry pickWeighted(LootPool pool, Random rng) {
        int target = rng.nextInt(pool.totalWeight());
        for (LootEntry entry : pool.entries()) {
            target -= entry.weight();
            if (target < 0) {
                return entry;
            }
        }
        return pool.entries().getLast();
    }

    private static IntRange parseRange(JsonElement el) {
        if (el.isJsonPrimitive()) {
            int v = el.getAsInt();
            return new IntRange(v, v);
        }
        JsonObject obj = el.getAsJsonObject();
        return new IntRange(obj.get("min").getAsInt(), obj.get("max").getAsInt());
    }

    public static String normalizeItemId(String raw) {
        if (raw.startsWith(UPSTREAM_PREFIX)) {
            return THEBACK_PREFIX + raw.substring(UPSTREAM_PREFIX.length());
        }
        return raw;
    }
}
