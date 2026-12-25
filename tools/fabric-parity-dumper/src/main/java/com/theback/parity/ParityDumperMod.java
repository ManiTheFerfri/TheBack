package com.theback.parity;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sp.block.entity.DrawingMarkerBlockEntity;
import com.sp.block.entity.FluorescentLightBlockEntity;
import com.sp.init.BackroomsLevels;
import com.sp.init.ModBlocks;
import com.sp.world.levels.BackroomsLevelWithLights;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class ParityDumperMod implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("parity-dumper");
    private static final int EXIT_SPAWN_RADIUS = 300;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final List<LevelSpec> LEVEL_SPECS = List.of(
            new LevelSpec("level0", BackroomsLevels.LEVEL0_WORLD_KEY, 0, 63, new int[][]{
                    {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {-1, -1},
                    {2, 2}, {-2, -2}, {4, 0}, {0, 4}, {5, 5},
                    {18, 0}, {19, 0}, {20, 0}, {25, 5}, {-20, 0},
                    {-25, -5}, {30, 10}, {10, -25}, {40, 40}, {-35, 20}
            }),
            new LevelSpec("level1", BackroomsLevels.LEVEL1_WORLD_KEY, 0, 47, new int[][]{
                    {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {2, 2},
                    {-2, -2}, {4, 0}, {5, 5}, {10, 10}, {-10, -10},
                    {15, 5}, {20, 0}, {-20, 0}, {25, 10}, {-15, 15},
                    {30, -10}, {0, 25}, {8, 8}, {-8, 8}, {12, -12}
            }),
            new LevelSpec("level2", BackroomsLevels.LEVEL2_WORLD_KEY, 19, 34, new int[][]{
                    {-1, 0}, {0, 0}, {1, 0}, {-2, 0}, {-1, 1},
                    {0, 1}, {-1, -1}, {0, -1}, {-1, 2}, {0, 2},
                    {-1, 5}, {0, 5}, {-1, 10}, {0, 10}, {-1, -5},
                    {0, -5}, {-1, 20}, {0, 20}, {-1, -10}, {0, -10}
            }),
            new LevelSpec("poolrooms", BackroomsLevels.POOLROOMS_WORLD_KEY, 0, 119, new int[][]{
                    {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {-1, -1},
                    {2, 2}, {4, 4}, {5, 0}, {0, 5}, {-5, 0},
                    {5, 5}, {10, 0}, {0, 10}, {-10, 10}, {15, 5},
                    {20, 20}, {-20, 0}, {25, -5}, {30, 10}, {-15, -15}
            }),
            new LevelSpec("inf_grass", BackroomsLevels.INFINITE_FIELD_WORLD_KEY, 30, 135, new int[][]{
                    {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                    {2, 0}, {3, 0}, {5, 0}, {5, 1}, {10, 0},
                    {10, 1}, {20, 0}, {20, 1}, {-5, 0}, {-10, 0},
                    {25, 0}, {25, 1}, {30, 5}, {-20, 10}, {40, 0}
            }),
            new LevelSpec("level324", BackroomsLevels.LEVEL324_WORLD_KEY, -2, 85, new int[][]{
                    {0, 0}, {1, 0}, {2, 0}, {3, 0}, {0, 1},
                    {1, 1}, {2, 1}, {3, 1}, {-1, 0}, {4, 0},
                    {0, 2}, {0, -1}, {62, 0}, {63, 0}, {-63, 0},
                    {-62, 0}, {125, 0}, {-1, 1}, {1, 2}, {10, 5}
            })
    );

    private volatile boolean failed = false;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (failed) {
                LOGGER.error("PARITY_DUMP_EXITING_WITH_FAILURE");
                System.exit(1);
            }
        });
    }

    private void onServerStarted(MinecraftServer server) {
        Path outDir = Paths.get(System.getProperty("parity.outDir", "../../parity-refs")).toAbsolutePath().normalize();
        LOGGER.info("PARITY_DUMP_START: output directory = {}", outDir);
        try {
            Files.createDirectories(outDir);
            int totalWritten = 0;

            for (LevelSpec spec : LEVEL_SPECS) {
                ServerWorld world = server.getWorld(spec.worldKey);
                if (world == null) {
                    throw new IllegalStateException("World not loaded for level: " + spec.levelId + " (" + spec.worldKey.getValue() + ")");
                }

                LOGGER.info("PARITY_DUMP_LEVEL_START: {} ({} target chunks)", spec.levelId, spec.chunks.length);

                List<WorldChunk> loadedChunks = new ArrayList<>(spec.chunks.length);
                for (int[] coord : spec.chunks) {
                    int cx = coord[0];
                    int cz = coord[1];
                    WorldChunk chunk = (WorldChunk) world.getChunk(cx, cz, ChunkStatus.FULL, true);
                    if (chunk == null) {
                        throw new IllegalStateException("Failed to load FULL chunk for " + spec.levelId + " (" + cx + "," + cz + ")");
                    }
                    loadedChunks.add(chunk);
                }

                if ("level0".equals(spec.levelId)) {
                    resolveLevel0TickDeferred(world, loadedChunks, spec.chunks);
                }

                for (int i = 0; i < spec.chunks.length; i++) {
                    int cx = spec.chunks[i][0];
                    int cz = spec.chunks[i][1];
                    WorldChunk chunk = loadedChunks.get(i);
                    Path outFile = outDir.resolve(spec.levelId + "_" + cx + "_" + cz + ".json");
                    writeChunkFixture(world, chunk, spec, cx, cz, outFile);
                    totalWritten++;
                }

                LOGGER.info("PARITY_DUMP_LEVEL_DONE: {} ({} fixtures written)", spec.levelId, spec.chunks.length);
            }

            ParityRng.setCaptureEnabled(false);
            ParityRng.assertNoOverlappingGenerates();
            writeVisitOrder(outDir.resolve("visit-order.json"));

            LOGGER.info("PARITY_DUMP_COMPLETE: {} chunk fixtures + visit-order.json written to {} (totalRngDraws={}, initDraws={}, markerInitDraws={})",
                    totalWritten, outDir, ParityRng.getTotalRngDraws(), ParityRng.snapshotInitDraws().size(), ParityRng.snapshotMarkerInitDraws().size());
        } catch (Throwable t) {
            failed = true;
            LOGGER.error("PARITY_DUMP_FAILED", t);
        } finally {
            server.stop(false);
        }
    }

    private void resolveLevel0TickDeferred(ServerWorld world, List<WorldChunk> targetChunks, int[][] coords) {
        if (BackroomsLevels.LEVEL0_BACKROOMS_LEVEL instanceof BackroomsLevelWithLights levelWithLights) {
            LOGGER.info("Level 0 light state before deferred tick resolution: {}", levelWithLights.getLightState());
        }

        // Load orthogonal neighbor chunks so pos.down(), pos.north(), pos.west() checks are safe
        for (int[] coord : coords) {
            int cx = coord[0];
            int cz = coord[1];
            world.getChunk(cx - 1, cz, ChunkStatus.FULL, true);
            world.getChunk(cx + 1, cz, ChunkStatus.FULL, true);
            world.getChunk(cx, cz - 1, ChunkStatus.FULL, true);
            world.getChunk(cx, cz + 1, ChunkStatus.FULL, true);
        }

        int drawingMarkersTicked = 0;
        int lightsTicked = 0;
        int minY = world.getBottomY();
        int maxY = world.getTopY() - 1;

        for (int i = 0; i < targetChunks.size(); i++) {
            WorldChunk chunk = targetChunks.get(i);
            int startX = coords[i][0] << 4;
            int startZ = coords[i][1] << 4;
            BlockPos.Mutable mutable = new BlockPos.Mutable();

            List<BlockPos> markerPositions = new ArrayList<>();
            List<BlockPos> lightPositions = new ArrayList<>();

            for (int y = minY; y <= maxY; y++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        mutable.set(startX + lx, y, startZ + lz);
                        BlockState state = chunk.getBlockState(mutable);
                        if (state.getBlock() == ModBlocks.drawingMarker) {
                            markerPositions.add(mutable.toImmutable());
                        } else if (state.getBlock() == ModBlocks.FLUORESCENT_LIGHT) {
                            lightPositions.add(mutable.toImmutable());
                        }
                    }
                }
            }

            for (BlockPos pos : markerPositions) {
                BlockState state = world.getBlockState(pos);
                BlockEntity be = chunk.getBlockEntity(pos);
                if (be instanceof DrawingMarkerBlockEntity markerBe) {
                    markerBe.tick(world, pos, state);
                    drawingMarkersTicked++;
                } else {
                    throw new IllegalStateException("Expected DrawingMarkerBlockEntity at " + pos + " but found " + be);
                }
            }

            for (BlockPos pos : lightPositions) {
                BlockState state = world.getBlockState(pos);
                BlockEntity be = chunk.getBlockEntity(pos);
                if (be instanceof FluorescentLightBlockEntity lightBe) {
                    lightBe.tick(world, pos, state);
                    lightsTicked++;
                } else {
                    throw new IllegalStateException("Expected FluorescentLightBlockEntity at " + pos + " but found " + be);
                }
            }
        }

        // Assert 0 remaining drawing_marker blocks in all 20 target Level 0 chunks
        int remainingMarkers = 0;
        for (int i = 0; i < targetChunks.size(); i++) {
            WorldChunk chunk = targetChunks.get(i);
            int startX = coords[i][0] << 4;
            int startZ = coords[i][1] << 4;
            BlockPos.Mutable mutable = new BlockPos.Mutable();
            for (int y = minY; y <= maxY; y++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        mutable.set(startX + lx, y, startZ + lz);
                        if (chunk.getBlockState(mutable).getBlock() == ModBlocks.drawingMarker) {
                            remainingMarkers++;
                            LOGGER.error("Unresolved drawing_marker remaining at {}", mutable);
                        }
                    }
                }
            }
        }

        LOGGER.info("Level 0 deferred resolution complete: {} drawing_marker ticked, {} fluorescent_light ticked, {} remaining markers",
                drawingMarkersTicked, lightsTicked, remainingMarkers);

        if (remainingMarkers > 0) {
            throw new IllegalStateException("Expected 0 remaining drawing_marker blocks in Level 0 target chunks, found " + remainingMarkers);
        }
    }

    private void writeChunkFixture(ServerWorld world, WorldChunk chunk, LevelSpec spec, int cx, int cz, Path outFile) throws IOException {
        int startX = cx << 4;
        int startZ = cz << 4;
        int worldMinY = world.getBottomY();
        int worldMaxY = world.getTopY() - 1;

        int minY = spec.minY;
        int maxY = spec.maxY;

        Map<String, Integer> paletteIndex = new LinkedHashMap<>();
        List<String> palette = new ArrayList<>();
        JsonArray blocks = new JsonArray();

        BlockPos.Mutable mutable = new BlockPos.Mutable();
        for (int y = worldMinY; y <= worldMaxY; y++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    mutable.set(startX + lx, y, startZ + lz);
                    BlockState state = chunk.getBlockState(mutable);
                    Identifier blockId = Registries.BLOCK.getId(state.getBlock());
                    if ("minecraft:air".equals(blockId.toString())) {
                        continue;
                    }
                    if (y < minY) {
                        minY = y;
                    }
                    if (y > maxY) {
                        maxY = y;
                    }

                    String canonical = canonicalBlockState(blockId, state);
                    Integer idx = paletteIndex.get(canonical);
                    if (idx == null) {
                        idx = palette.size();
                        paletteIndex.put(canonical, idx);
                        palette.add(canonical);
                    }

                    JsonArray entry = new JsonArray();
                    entry.add(lx);
                    entry.add(y);
                    entry.add(lz);
                    entry.add(idx);
                    blocks.add(entry);
                }
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("level", spec.levelId);
        root.addProperty("cx", cx);
        root.addProperty("cz", cz);
        root.addProperty("minY", minY);
        root.addProperty("maxY", maxY);

        JsonArray paletteArr = new JsonArray();
        for (String p : palette) {
            paletteArr.add(p);
        }
        root.add("palette", paletteArr);
        root.add("blocks", blocks);

        Files.writeString(outFile, GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
    }

    private void writeVisitOrder(Path outFile) throws IOException {
        List<String> initDraws = ParityRng.snapshotInitDraws();
        List<long[]> initDrawIndices = ParityRng.snapshotInitDrawIndices();
        List<int[]> markerInitDraws = ParityRng.snapshotMarkerInitDraws();
        List<ParityRng.VisitEntry> visits = ParityRng.snapshotVisits();

        for (int i = 0; i < initDrawIndices.size(); i++) {
            if (initDrawIndices.get(i)[0] != i) {
                throw new IllegalStateException("Expected initDraw " + i + " (" + initDraws.get(i)
                        + ") at rngIdx " + i + " but got " + initDrawIndices.get(i)[0]);
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("seed", "0x5B2026");
        root.addProperty("exitSpawnRadius", EXIT_SPAWN_RADIUS);
        root.addProperty("rngAlgorithm", ParityRng.RNG_ALGORITHM);
        root.addProperty("totalRngDraws", ParityRng.getTotalRngDraws());

        JsonArray initDrawsArr = new JsonArray();
        for (String cls : initDraws) {
            initDrawsArr.add(cls);
        }
        root.add("initDraws", initDrawsArr);

        JsonArray markerInitDrawsArr = new JsonArray();
        for (int[] rec : markerInitDraws) {
            JsonArray entry = new JsonArray();
            entry.add(rec[0]);
            entry.add(rec[1]);
            entry.add(rec[2]);
            entry.add(rec[3]);
            markerInitDrawsArr.add(entry);
        }
        root.add("markerInitDraws", markerInitDrawsArr);

        JsonArray visitsArr = new JsonArray();
        for (ParityRng.VisitEntry v : visits) {
            JsonObject obj = new JsonObject();
            obj.addProperty("order", v.order);
            obj.addProperty("seq", v.seq);
            obj.addProperty("threadId", v.threadId);
            obj.addProperty("level", v.level);
            obj.addProperty("cx", v.cx);
            obj.addProperty("cz", v.cz);
            obj.addProperty("rngCallsBefore", v.rngCallsBefore);
            obj.addProperty("rngCallsAfter", v.rngCallsAfter);
            visitsArr.add(obj);
        }
        root.add("visits", visitsArr);

        Gson pretty = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Files.writeString(outFile, pretty.toJson(root) + "\n", StandardCharsets.UTF_8);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String canonicalBlockState(Identifier blockId, BlockState state) {
        if (state.getProperties().isEmpty()) {
            return blockId.toString();
        }
        Map<String, String> sorted = new TreeMap<>();
        for (Property property : state.getProperties()) {
            Comparable value = state.get(property);
            sorted.put(property.getName(), property.name(value));
        }
        StringBuilder sb = new StringBuilder();
        sb.append(blockId).append('[');
        boolean first = true;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        sb.append(']');
        return sb.toString();
    }

    private record LevelSpec(String levelId, RegistryKey<World> worldKey, int minY, int maxY, int[][] chunks) {
    }
}
