package com.theback.worldgen.level1;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.maze.MazeCell;
import com.theback.worldgen.maze.MazeCell.RoomCount;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Exact headless port of upstream {@code com.sp.world.generation.maze_generator.Level1MazeGenerator}.
 *
 * <p>Preserves every upstream quirk verbatim:
 * <ul>
 *   <li>{@code Level1} {@link RoomCount} = {@code (6, 24, 24, 12, 24)}.</li>
 *   <li>{@code spawnRandomRooms} runs BEFORE the grid scan ({@code 1/9} {@code level1/storage},
 *       {@code 8/9} {@code level1/pillars}, {@code rx, rz ∈ [1..6]}, 3×3 stride-8 check at
 *       {@code y=20 == AIR && y=26 != YELLOW_WOOL}).</li>
 *   <li>{@code YELLOW_WOOL} at {@code y=26} checked on <b>East (-X) ONLY</b>
 *       (+ {@code LIME_WOOL} at {@code y=19} on all 4 directions).</li>
 *   <li>Asymmetric border openings: {@code S: 0,2,4,6,8; W: 1,3,5,7,9; N: 8,6,4,2,0; E: 9,7,5,3,1}.</li>
 *   <li>{@code grid[0][0] == null} guard.</li>
 * </ul>
 */
public final class Level1MazeGenerator {
    public static final String LEVEL_ID = "level1";
    public static final RoomCount ROOM_COUNT = new RoomCount(6, 24, 24, 12, 24);
    private static final String LIME_WOOL_ID = "minecraft:lime_wool";
    private static final String YELLOW_WOOL_ID = "minecraft:yellow_wool";

    private final int cols;
    private final int rows;
    private final int size;
    private final MazeCell[][] grid;
    private final Deque<MazeCell> cellStack = new ArrayDeque<>();
    private final int originX;
    private final int originY;
    private final String levelDirectory;

    private MazeCell currentCell;

    public Level1MazeGenerator(int size, int rows, int cols, int originX, int originY, String levelDirectory) {
        this.size = size;
        this.rows = rows;
        this.cols = cols;
        this.grid = new MazeCell[rows][cols];
        this.originX = originX - 32;
        this.originY = originY - 32;
        this.levelDirectory = Objects.requireNonNull(levelDirectory, "levelDirectory");
    }

    /**
     * Generates the Level 1 maze using a single advancing {@link RngSource} ({@code parallel-deterministic}).
     */
    public void setup(
            VirtualStructureWorld world,
            boolean spawnRandomRooms,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource random
    ) {
        Objects.requireNonNull(random, "random");
        setup(world, spawnRandomRooms, templates, registry, () -> random);
    }

    /**
     * Generates the Level 1 maze drawing a fresh {@link RngSource} from {@code stream} at each
     * upstream {@code Random.create()} site ({@code source-replay}).
     */
    public void setupReplay(
            VirtualStructureWorld world,
            boolean spawnRandomRooms,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource.ReplayStream stream
    ) {
        Objects.requireNonNull(stream, "stream");
        setup(world, spawnRandomRooms, templates, registry, stream::nextRandom);
    }

    public void setup(
            VirtualStructureWorld world,
            boolean spawnRandomRooms,
            StructureRepository templates,
            CarrierRegistry registry,
            Supplier<RngSource> rngSupplier
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(rngSupplier, "rngSupplier");

        if (spawnRandomRooms) {
            spawnRandomRooms(world, this.originX, this.originY, templates, registry, rngSupplier.get());
        }

        for (int y = 0; y < this.rows; y++) {
            for (int x = 0; x < this.cols; x++) {
                int wx = x + ((this.size - 1) * x) + this.originX;
                int wz = y + ((this.size - 1) * y) + this.originY;
                if (world.getBlock(wx, 20, wz).isAir() && world.getBlock(wx, 26, wz).isAir()) {
                    this.grid[x][y] = new MazeCell(wz, wx, this.size, y, x);
                }
            }
        }

        this.currentCell = this.grid[0][0];
        if (this.currentCell == null) {
            return;
        }
        this.currentCell.setVisited(true);
        this.cellStack.push(this.currentCell);

        while (!this.cellStack.isEmpty()) {
            MazeCell randNeighbor = checkNeighbors(
                    this.grid, this.currentCell.getGridPosY(), this.currentCell.getGridPosX(), world, rngSupplier);

            while (randNeighbor != null) {
                randNeighbor.setVisited(true);
                removeWalls(this.currentCell, randNeighbor);
                this.currentCell = randNeighbor;
                this.cellStack.push(this.currentCell);
                randNeighbor = checkNeighbors(
                        this.grid, this.currentCell.getGridPosY(), this.currentCell.getGridPosX(), world, rngSupplier);
            }
            this.currentCell = this.cellStack.pop();
        }

        // Asymmetric border openings matching upstream verbatim:
        // S: 0,2,4,6,8; W: 1,3,5,7,9; N: 8,6,4,2,0; E: 9,7,5,3,1
        for (int i = 0; i < this.cols; i += 2) {
            MazeCell cell = this.grid[i][0];
            if (cell != null) {
                cell.removeSouthWall();
            }
        }
        for (int i = 1; i < this.cols; i += 2) {
            MazeCell cell = this.grid[this.cols - 1][i];
            if (cell != null) {
                cell.removeWestWall();
            }
        }
        for (int i = this.cols - 2; i >= 0; i -= 2) {
            MazeCell cell = this.grid[i][this.cols - 1];
            if (cell != null) {
                cell.removeNorthWall();
            }
        }
        for (int i = this.cols - 1; i >= 0; i -= 2) {
            MazeCell cell = this.grid[0][i];
            if (cell != null) {
                cell.removeEastWall();
            }
        }

        for (MazeCell[] col : this.grid) {
            for (MazeCell cell : col) {
                if (cell != null) {
                    cell.drawWalls(world, this.levelDirectory, ROOM_COUNT, templates, registry, rngSupplier.get());
                }
            }
        }
    }

    private MazeCell checkNeighbors(
            MazeCell[][] grid,
            int y,
            int x,
            VirtualStructureWorld world,
            Supplier<RngSource> rngSupplier
    ) {
        MazeCell north = null;
        MazeCell west = null;
        MazeCell south = null;
        MazeCell east = null;

        List<MazeCell> neighbors = new ArrayList<>(4);

        if (y + 1 < this.rows) north = grid[x][y + 1];
        if (x + 1 < this.cols) west = grid[x + 1][y];
        if (y - 1 >= 0) south = grid[x][y - 1];
        if (x - 1 >= 0) east = grid[x - 1][y];

        if (north != null && !north.isVisited()) {
            neighbors.add(north);
        }
        if (west != null && !west.isVisited()) {
            neighbors.add(west);
        }
        if (south != null && !south.isVisited()) {
            neighbors.add(south);
        }
        if (east != null && !east.isVisited()) {
            neighbors.add(east);
        }

        int wx = this.currentCell.getWorldXPos();
        int wz = this.currentCell.getWorldYPos();

        if (isBlock(world, wx, 19, wz + this.size, LIME_WOOL_ID)) {
            this.currentCell.removeNorthWall();
        }
        if (isBlock(world, wx, 19, wz - this.size, LIME_WOOL_ID)) {
            this.currentCell.removeSouthWall();
        }
        if (isBlock(world, wx + this.size, 19, wz, LIME_WOOL_ID)) {
            this.currentCell.removeWestWall();
        }
        // Upstream checks YELLOW_WOOL at y=26 on East (-X) ONLY
        if (isBlock(world, wx - this.size, 19, wz, LIME_WOOL_ID)
                || isBlock(world, wx - this.size, 26, wz, YELLOW_WOOL_ID)) {
            this.currentCell.removeEastWall();
        }

        if (!neighbors.isEmpty()) {
            int r = rngSupplier.get().nextBetweenInclusive(0, neighbors.size() - 1);
            return neighbors.get(r);
        }
        return null;
    }

    public static void removeWalls(MazeCell currentCell, MazeCell neighbor) {
        if (currentCell.getGridPosX() - neighbor.getGridPosX() != 0) {
            int dx = currentCell.getGridPosX() - neighbor.getGridPosX();
            if (dx > 0) {
                currentCell.removeEastWall();
                neighbor.removeWestWall();
            } else {
                currentCell.removeWestWall();
                neighbor.removeEastWall();
            }
        }

        if (currentCell.getGridPosY() - neighbor.getGridPosY() != 0) {
            int dy = currentCell.getGridPosY() - neighbor.getGridPosY();
            if (dy > 0) {
                currentCell.removeSouthWall();
                neighbor.removeNorthWall();
            } else {
                currentCell.removeNorthWall();
                neighbor.removeSouthWall();
            }
        }
    }

    public void spawnRandomRooms(
            VirtualStructureWorld world,
            int x,
            int z,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource random
    ) {
        boolean place = true;
        String roomPath = random.nextBetweenInclusive(0, 8) == 0
                ? "level1/storage"
                : "level1/pillars";

        int randomPosX = random.nextBetweenInclusive(1, 6);
        int randomPosZ = random.nextBetweenInclusive(1, 6);

        int xOffset = x + (randomPosX * this.size);
        int zOffset = z + (randomPosZ * this.size);

        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                int cx = xOffset + this.size * i;
                int cz = zOffset + this.size * j;
                if (!world.getBlock(cx, 20, cz).isAir()
                        || isBlock(world, cx, 26, cz, YELLOW_WOOL_ID)) {
                    place = false;
                }
            }
        }

        if (place) {
            templates.find(roomPath).ifPresent(tpl ->
                    world.placeTemplate(tpl, xOffset, 19, zOffset, BlockRotation.NONE, registry));
        }
    }

    private static boolean isBlock(VirtualStructureWorld world, int x, int y, int z, String blockId) {
        return blockId.equals(world.getBlock(x, y, z).blockId());
    }

    /**
     * Returns the final wall bitmask ({@code NORTH=8, WEST=4, SOUTH=2, EAST=1}) for grid cell
     * {@code (gridX, gridY)}, or {@code -1} if that cell was skipped as non-air.
     */
    public int wallsAt(int gridX, int gridY) {
        MazeCell cell = this.grid[gridX][gridY];
        return cell == null ? -1 : cell.getWalls();
    }
}
