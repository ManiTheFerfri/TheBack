package com.theback;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PluginBuildContractTest {
    @Test
    void bundlesStructureTemplatesAndCrateLootTable() {
        assertNotNull(getClass().getResource("/data/spb-revamped/structures/level0/megaroom1.nbt"));
        assertNotNull(getClass().getResource("/data/spb-revamped/structures/level324/gas_station.nbt"));
        assertNotNull(getClass().getResource("/data/spb-revamped/loot_tables/crate_loot_table.json"));
    }

    @Test
    void excludesTexturesAndAudioFromJarResources() {
        assertNull(getClass().getResource("/assets/spb-revamped/sounds.json"));
    }
}
