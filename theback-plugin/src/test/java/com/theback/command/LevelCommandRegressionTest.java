package com.theback.command;

import com.theback.level.BackroomsLevelId;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LevelCommandRegressionTest {

    @Test
    void levelOverworldWithActiveSessionRoutesThroughEscapeHandlerAndInvokesCancelCallback() {
        UUID playerId = UUID.randomUUID();
        AtomicInteger escapeCalls = new AtomicInteger();
        AtomicInteger cancelCalls = new AtomicInteger();
        AtomicInteger teleportCalls = new AtomicInteger();
        List<String> messages = new ArrayList<>();

        World overworld = fakeWorld("minecraft:overworld");
        Player player = fakeAdminPlayer(playerId, teleportCalls, messages);
        CommandSourceStack source = fakeSource(player);
        LevelCommand cmd = new LevelCommand(
                level -> level == BackroomsLevelId.OVERWORLD ? overworld : null,
                id -> id.equals(playerId),
                p -> {
                    escapeCalls.incrementAndGet();
                    return true;
                },
                p -> cancelCalls.incrementAndGet()
        );

        cmd.execute(source, new String[]{"overworld"});

        assertEquals(1, escapeCalls.get(), "/level overworld with an active session must invoke escapeToOverworld");
        assertEquals(1, cancelCalls.get(), "/level overworld must invoke cutscene cancel callback after successful escape");
        assertEquals(0, teleportCalls.get(), "/level overworld must NOT raw-teleport past SessionLifecycleManager");
        assertTrue(messages.stream().anyMatch(m -> m.contains("restored your inventory")));
    }

    @Test
    void levelOverworldWithActiveSessionAndFailedEscapeDoesNotRawTeleport() {
        UUID playerId = UUID.randomUUID();
        AtomicInteger escapeCalls = new AtomicInteger();
        AtomicInteger cancelCalls = new AtomicInteger();
        AtomicInteger teleportCalls = new AtomicInteger();
        List<String> messages = new ArrayList<>();

        World overworld = fakeWorld("minecraft:overworld");
        Player player = fakeAdminPlayer(playerId, teleportCalls, messages);
        CommandSourceStack source = fakeSource(player);
        LevelCommand cmd = new LevelCommand(
                level -> level == BackroomsLevelId.OVERWORLD ? overworld : null,
                id -> id.equals(playerId),
                p -> {
                    escapeCalls.incrementAndGet();
                    return false;
                },
                p -> cancelCalls.incrementAndGet()
        );

        cmd.execute(source, new String[]{"overworld"});

        assertEquals(1, escapeCalls.get());
        assertEquals(0, cancelCalls.get(), "Failed escape must not invoke cutscene cancel callback");
        assertEquals(0, teleportCalls.get(), "Failed escape must not raw-teleport admin into Overworld Restore Quarantine");
        assertTrue(messages.stream().anyMatch(m -> m.contains("/gimmmiemyinventoryback")));
    }

    @Test
    void levelOverworldWithoutActiveSessionTeleportsDirectly() {
        UUID playerId = UUID.randomUUID();
        AtomicInteger escapeCalls = new AtomicInteger();
        AtomicInteger teleportCalls = new AtomicInteger();
        List<String> messages = new ArrayList<>();

        World overworld = fakeWorld("minecraft:overworld");
        Player player = fakeAdminPlayer(playerId, teleportCalls, messages);
        CommandSourceStack source = fakeSource(player);
        LevelCommand cmd = new LevelCommand(
                level -> level == BackroomsLevelId.OVERWORLD ? overworld : null,
                id -> false,
                p -> {
                    escapeCalls.incrementAndGet();
                    return true;
                }
        );

        cmd.execute(source, new String[]{"overworld"});

        assertEquals(0, escapeCalls.get());
        assertEquals(1, teleportCalls.get(), "Players without a Backrooms session should teleport directly to Overworld");
    }

    private static World fakeWorld(String key) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> key;
                    default -> method.getReturnType() == boolean.class ? false
                            : method.getReturnType() == int.class ? 0
                            : method.getReturnType() == double.class ? 0d : null;
                }
        );
    }

    private static Player fakeAdminPlayer(UUID id, AtomicInteger teleportCalls, List<String> messages) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "hasPermission", "isOp" -> true;
                    case "teleport" -> {
                        if (args != null && args.length >= 1 && args[0] instanceof Location) {
                            teleportCalls.incrementAndGet();
                        }
                        yield true;
                    }
                    case "sendMessage" -> {
                        if (args != null && args.length >= 1 && args[0] instanceof String s) {
                            messages.add(s);
                        }
                        yield null;
                    }
                    default -> method.getReturnType() == boolean.class ? false
                            : method.getReturnType() == int.class ? 0
                            : method.getReturnType() == long.class ? 0L : null;
                }
        );
    }

    private static CommandSourceStack fakeSource(Player player) {
        return (CommandSourceStack) Proxy.newProxyInstance(
                CommandSourceStack.class.getClassLoader(),
                new Class<?>[]{CommandSourceStack.class},
                (proxy, method, args) -> "getSender".equals(method.getName()) ? player : null
        );
    }
}
