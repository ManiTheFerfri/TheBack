package com.theback.worldgen.level2;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.worldgen.PerlinNoise;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;

import java.util.Objects;

/**
 * Headless strip synthesizer for Backrooms Level 2 ({@code x ∈ [-1..15], y ∈ [19..34]}),
 * matching upstream {@code Level2ChunkGenerator}.
 *
 * <p>Each {@code Level2Strip(cz)} covers {@code 17×16×16} blocks at
 * {@code [-1..15] × [19..34] × [cz*16 .. cz*16+15]}. Chunk {@code cx == 0} slices
 * {@code x ∈ [0..15]}; chunk {@code cx == -1} slices the spilled {@code x == -1} wall column
 * into local {@code lx == 15}; all other {@code cx} are empty.
 *
 * <p>Supports both:
 * <ul>
 *   <li>{@code parallel-deterministic}: deterministic world-level {@link PerlinNoise} +
 *       per-strip {@link RngSource#forMacroCell} (100% chunk-order independent).</li>
 *   <li>{@code source-replay}: {@link #generateChunkReplay} accepting the generator's
 *       persistent {@link PerlinNoise} field and advancing {@link RngSource.ReplayStream},
 *       matching {@code Level2ChunkGenerator} verbatim.</li>
 * </ul>
 */
public final class Level2Synthesizer {
    public static final String LEVEL_ID = "level2";
    public static final int STRIP_MIN_X = -1;
    public static final int STRIP_MAX_X = 15;
    public static final int STRIP_MIN_Y = 19;
    public static final int STRIP_MAX_Y = 34;
    public static final double NOISE_SCALE = 0.02;

    public static final long SALT_L2_NOISE = 0x4C32_5F4E_4F49_5345L;
    public static final long SALT_L2_STRIP = 0x4C32_5F53_5452_4950L;

    private final StructureRepository templates;
    private final CarrierRegistry registry;
    private final long seed;
    private final PerlinNoise noiseSampler;

    public Level2Synthesizer(StructureRepository templates, CarrierRegistry registry, long seed) {
        this(
                templates,
                registry,
                seed,
                new PerlinNoise(RngSource.forMacroCell(seed, 0, 0, SALT_L2_NOISE))
        );
    }

    public Level2Synthesizer(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            PerlinNoise noiseSampler
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.seed = seed;
        this.noiseSampler = Objects.requireNonNull(noiseSampler, "noiseSampler");
    }

    public static VirtualStructureWorld createStripWorld(int cz) {
        int minZ = cz << 4;
        return new VirtualStructureWorld(
                STRIP_MIN_X,
                STRIP_MIN_Y,
                minZ,
                STRIP_MAX_X,
                STRIP_MAX_Y,
                minZ + 15
        );
    }

    public long seed() {
        return seed;
    }

    public PerlinNoise noiseSampler() {
        return noiseSampler;
    }

    /**
     * Synthesizes a complete {@code 17×16×16} {@code Level2Strip(cz)} in
     * {@code parallel-deterministic} mode.
     */
    public VirtualStructureWorld synthesizeStrip(int cz) {
        VirtualStructureWorld strip = createStripWorld(cz);
        int z = cz << 4;

        if (cz == 0) {
            placeTemplate(strip, "level2/stairwell2_2", -1, 19, 0);
            return strip;
        }

        double noise1 = noiseSampler.sample(0.0, 0.0, z * NOISE_SCALE);
        boolean dark = !(noise1 > 0.0);
        RngSource rng = RngSource.forMacroCell(seed, 0, cz, SALT_L2_STRIP);
        int roomNumber = rng.nextBetweenInclusive(1, 18);
        String roomPath = dark ? "level2/dark_room" + roomNumber : "level2/room" + roomNumber;
        placeTemplate(strip, roomPath, -1, 19, z);
        return strip;
    }

    /**
     * Generates a single chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * matching upstream {@code Level2ChunkGenerator.generate()} and
     * {@code Level2ChunkGeneratorRngMixin} verbatim.
     */
    public void generateChunkReplay(
            VirtualStructureWorld world,
            int cx,
            int cz,
            PerlinNoise replayNoiseSampler,
            RngSource.ReplayStream stream
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(replayNoiseSampler, "replayNoiseSampler");
        Objects.requireNonNull(stream, "stream");

        if (cx != 0) {
            return;
        }
        int z = cz << 4;

        if (cz == 0) {
            placeTemplate(world, "level2/stairwell2_2", -1, 19, 0);
            return;
        }

        double noise1 = replayNoiseSampler.sample(0.0, 0.0, z * NOISE_SCALE);
        boolean dark = !(noise1 > 0.0);
        int roomNumber = stream.nextRandom().nextBetweenInclusive(1, 18);
        String roomPath = dark ? "level2/dark_room" + roomNumber : "level2/room" + roomNumber;
        placeTemplate(world, roomPath, -1, 19, z);
    }

    private void placeTemplate(VirtualStructureWorld world, String templatePath, int x, int y, int z) {
        templates.find(templatePath).ifPresent(tpl ->
                world.placeTemplate(tpl, x, y, z, BlockRotation.NONE, registry));
    }
}
