package com.theback.command;

import com.theback.config.TheBackConfig;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.light.LightLeaseRegistry.BlockSnapshot;
import com.theback.light.LightLeaseRegistry.LightWorldAdapter;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpbCommandRegressionTest {

    private static TheBackConfig defaultConfig() {
        return TheBackConfig.load(new YamlConfiguration());
    }

    private static LightLeaseRegistry dummyLights() {
        return new LightLeaseRegistry(new LightWorldAdapter() {
            @Override
            public BlockSnapshot readBlock(BlockKey key) {
                return BlockSnapshot.air();
            }

            @Override
            public void setLightBlock(BlockKey key, int level, boolean waterlogged) {}

            @Override
            public void restoreBlock(BlockKey key, BlockSnapshot original) {}
        });
    }

    @Test
    void resetReportsActualLoadedWorldFolderNameAndFallsBackWhenUnloaded() {
        Map<BackroomsLevelId, World> worlds = new HashMap<>();
        worlds.put(BackroomsLevelId.LEVEL0, fakeWorld(BackroomsLevelId.LEVEL0, new File("backrooms_theback_level0")));

        LevelManager manager = new LevelManager(Logger.getAnonymousLogger(), defaultConfig());
        SpbCommand cmd = new SpbCommand(
                "0.1.0",
                manager,
                worlds::get,
                dummyLights(),
                SpbCommandRegressionTest::defaultConfig,
                () -> new TheBackConfig.ReloadResult(defaultConfig(), List.of()),
                s -> {}
        );

        List<String> loadedMessages = new ArrayList<>();
        cmd.execute(sourceFor(fakeAdmin(loadedMessages)), new String[]{"reset", "level0"});
        assertEquals(1, loadedMessages.size());
        assertTrue(loadedMessages.get(0).contains("'backrooms_theback_level0'"), loadedMessages.get(0));
        assertFalse(loadedMessages.get(0).contains("'world_theback_level0'"), loadedMessages.get(0));

        List<String> unloadedMessages = new ArrayList<>();
        cmd.execute(sourceFor(fakeAdmin(unloadedMessages)), new String[]{"reset", "level1"});
        assertEquals(1, unloadedMessages.size());
        assertTrue(unloadedMessages.get(0).contains("'world_theback_level1'"), unloadedMessages.get(0));
    }

    @Test
    void leaveChecksStuckFlagAndTeleportReturnValue() {
        World level0 = fakeWorld(BackroomsLevelId.LEVEL0, new File("world_theback_level0"));
        World overworld = fakeWorld(BackroomsLevelId.OVERWORLD, new File("world"));
        Map<BackroomsLevelId, World> worlds = Map.of(
                BackroomsLevelId.LEVEL0, level0,
                BackroomsLevelId.OVERWORLD, overworld
        );

        LevelManager manager = new LevelManager(Logger.getAnonymousLogger(), defaultConfig());
        SpbCommand cmd = new SpbCommand(
                "0.1.0",
                manager,
                worlds::get,
                dummyLights(),
                SpbCommandRegressionTest::defaultConfig,
                () -> new TheBackConfig.ReloadResult(defaultConfig(), List.of()),
                s -> {}
        );

        // 1. stuck_in_the_backrooms blocks /spb leave without calling teleport
        manager.setStuckInTheBackrooms(true, null);
        List<String> stuckMsgs = new ArrayList<>();
        AtomicInteger stuckTeleports = new AtomicInteger();
        Player stuckPlayer = fakePlayer(level0, stuckMsgs, stuckTeleports, true);
        cmd.execute(sourceFor(stuckPlayer), new String[]{"leave"});
        assertEquals(0, stuckTeleports.get());
        assertEquals(List.of("stuck_in_the_backrooms is enabled; you cannot leave the Backrooms."), stuckMsgs);

        // 2. teleport returning false reports failure honestly
        manager.setStuckInTheBackrooms(false, null);
        List<String> failMsgs = new ArrayList<>();
        AtomicInteger failTeleports = new AtomicInteger();
        Player failPlayer = fakePlayer(level0, failMsgs, failTeleports, false);
        cmd.execute(sourceFor(failPlayer), new String[]{"leave"});
        assertEquals(1, failTeleports.get());
        assertEquals(List.of("Could not return you to the Overworld."), failMsgs);

        // 3. teleport returning true reports success
        List<String> okMsgs = new ArrayList<>();
        AtomicInteger okTeleports = new AtomicInteger();
        Player okPlayer = fakePlayer(level0, okMsgs, okTeleports, true);
        cmd.execute(sourceFor(okPlayer), new String[]{"leave"});
        assertEquals(1, okTeleports.get());
        assertEquals(List.of("Returned to the Overworld."), okMsgs);
    }

    private static CommandSourceStack sourceFor(CommandSender sender) {
        return (CommandSourceStack) Proxy.newProxyInstance(
                CommandSourceStack.class.getClassLoader(),
                new Class<?>[]{CommandSourceStack.class},
                (p, method, args) -> "getSender".equals(method.getName()) ? sender : defaultValue(method.getReturnType())
        );
    }

    private static CommandSender fakeAdmin(List<String> messages) {
        return (CommandSender) Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                (p, method, args) -> switch (method.getName()) {
                    case "isOp" -> true;
                    case "hasPermission" -> true;
                    case "sendMessage" -> {
                        if (args != null && args.length > 0 && args[0] instanceof String s) {
                            messages.add(s);
                        }
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Player fakePlayer(
            World world,
            List<String> messages,
            AtomicInteger teleports,
            boolean teleportResult
    ) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world;
                    case "teleport" -> {
                        teleports.incrementAndGet();
                        yield teleportResult;
                    }
                    case "sendMessage" -> {
                        if (args != null && args.length > 0 && args[0] instanceof String s) {
                            messages.add(s);
                        }
                        yield null;
                    }
                    case "isOp" -> false;
                    case "hasPermission" -> false;
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static World fakeWorld(BackroomsLevelId level, File folder) {
        final World[] ref = new World[1];
        ref[0] = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getKey" -> level.namespacedKey();
                    case "getName" -> folder.getName();
                    case "getWorldFolder" -> folder;
                    case "getPlayers" -> List.of();
                    case "getSpawnLocation" -> new Location(ref[0], 0, 64, 0);
                    case "equals" -> p == args[0];
                    case "hashCode" -> System.identityHashCode(p);
                    default -> defaultValue(method.getReturnType());
                }
        );
        return ref[0];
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
