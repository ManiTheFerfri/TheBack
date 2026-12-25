package com.theback.level;

import com.theback.config.TheBackConfig;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LevelManagerStuckFlagTest {

    private static TheBackConfig configWithStuck(boolean stuck) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("gameplay.stuck-in-the-backrooms", stuck);
        return TheBackConfig.load(yaml);
    }

    private static World fakeOverworld(Map<NamespacedKey, Object> pdcStore) {
        PersistentDataContainer pdc = (PersistentDataContainer) Proxy.newProxyInstance(
                PersistentDataContainer.class.getClassLoader(),
                new Class<?>[]{PersistentDataContainer.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "get" -> pdcStore.get((NamespacedKey) args[0]);
                    case "set" -> {
                        pdcStore.put((NamespacedKey) args[0], args[2]);
                        yield null;
                    }
                    case "has" -> pdcStore.containsKey((NamespacedKey) args[0]);
                    case "remove" -> {
                        pdcStore.remove((NamespacedKey) args[0]);
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPersistentDataContainer" -> pdc;
                    case "getKey" -> BackroomsLevelId.OVERWORLD.namespacedKey();
                    case "getName" -> BackroomsLevelId.OVERWORLD.bukkitWorldName();
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    @Test
    void downtimeYamlEditOverridesStoredGameruleAndUpdatesBothPdcKeys() {
        Map<NamespacedKey, Object> pdcStore = new HashMap<>();
        pdcStore.put(LevelManager.STUCK_PDC_KEY, (byte) 1);
        pdcStore.put(LevelManager.STUCK_CONFIG_PDC_KEY, (byte) 1);
        World overworld = fakeOverworld(pdcStore);

        LevelManager manager = new LevelManager(Logger.getAnonymousLogger(), configWithStuck(false));
        manager.loadStuckFlagFromOverworld(overworld);

        assertFalse(manager.isStuckInTheBackrooms());
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));
    }

    @Test
    void preservedOverrideWhenStoredYamlMatchesCurrentYaml() {
        Map<NamespacedKey, Object> pdcStore = new HashMap<>();
        pdcStore.put(LevelManager.STUCK_PDC_KEY, (byte) 1);
        pdcStore.put(LevelManager.STUCK_CONFIG_PDC_KEY, (byte) 0);
        World overworld = fakeOverworld(pdcStore);

        LevelManager manager = new LevelManager(Logger.getAnonymousLogger(), configWithStuck(false));
        manager.loadStuckFlagFromOverworld(overworld);

        assertTrue(manager.isStuckInTheBackrooms());
        assertEquals((byte) 1, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));
    }

    @Test
    void missingConfigBaselineAppliesYamlAndWritesBothPdcKeys() {
        Map<NamespacedKey, Object> pdcStore = new HashMap<>();
        pdcStore.put(LevelManager.STUCK_PDC_KEY, (byte) 1);
        World overworld = fakeOverworld(pdcStore);

        LevelManager manager = new LevelManager(Logger.getAnonymousLogger(), configWithStuck(false));
        manager.loadStuckFlagFromOverworld(overworld);

        assertFalse(manager.isStuckInTheBackrooms());
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));
    }

    @Test
    void applyConfigUpdatesBothPdcKeysOnlyWhenYamlChanges() {
        Map<NamespacedKey, Object> pdcStore = new HashMap<>();
        World overworld = fakeOverworld(pdcStore);

        LevelManager manager = new LevelManager(Logger.getAnonymousLogger(), configWithStuck(false));
        manager.setStuckInTheBackrooms(true, overworld);
        assertEquals((byte) 1, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));

        // Unchanged YAML preserves runtime override
        manager.applyConfig(configWithStuck(false), overworld);
        assertTrue(manager.isStuckInTheBackrooms());
        assertEquals((byte) 1, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));

        // Changed YAML applies new value and updates both keys
        manager.applyConfig(configWithStuck(true), overworld);
        assertTrue(manager.isStuckInTheBackrooms());
        assertEquals((byte) 1, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 1, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));

        // Subsequent YAML change false -> false? No, true -> false
        manager.applyConfig(configWithStuck(false), overworld);
        assertFalse(manager.isStuckInTheBackrooms());
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_PDC_KEY));
        assertEquals((byte) 0, pdcStore.get(LevelManager.STUCK_CONFIG_PDC_KEY));
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == char.class) return '\0';
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0.0f;
        if (returnType == double.class) return 0.0d;
        return null;
    }
}
