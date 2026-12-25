package com.theback.worldgen.poolrooms;

import com.theback.carrier.CarrierRegistry;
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
 * Exact headless port of upstream {@code com.sp.world.generation.maze_generator.PoolroomsMazeGenerator}.
 *
 * <p>Preserves every upstream behavior verbatim:
 * <ul>
 *   <li>{@code Poolrooms} {@link RoomCount} = {@code (1)} (1 variant per room type).</li>
 *   <li>Cell eligible iff {@code y=18} is air/null; walls drawn at {@code y=20}.</li>
 *   <li>2× straight-corridor bias via {@code lastRoomDir}.</li>
 *   <li>All 5 directional wool markers checked at {@code y=19}:
 *       {@code YELLOW_WOOL}/{@code PINK_WOOL} (+Z North),
 *       {@code RED_WOOL}/{@code PINK_WOOL} (-Z South),
 *       {@code ORANGE_WOOL}/{@code PINK_WOOL} (+X West),
 *       {@code LIME_WOOL}/{@code PINK_WOOL} (-X East).</li>
 *   <li>Asymmetric border openings: {@code S: 0,2,4,6,8; W: 1,3,5,7,9; N: 8,6,4,2,0; E: 9,7,5,3,1}.</li>
 *   <li>Door probabilities: {@code 1/5} on X-axis connections, {@code 1/3} on Z-axis connections.</li>
 * </ul>
 */
public final class PoolroomsMazeGenerator {
    public static final String LEVEL_ID = "poolrooms";
    public static final RoomCount ROOM_COUNT = new RoomCount(1);

    private static final String YELLOW_WOOL_ID = "minecraft:yellow_wool";
    private static final String RED_WOOL_ID = "minecraft:red_wool";
    private static final String ORANGE_WOOL_ID = "minecraft:orange_wool";
    private static final String LIME_WOOL_ID = "minecraft:lime_wool";
    private static final String PINK_WOOL_ID = "minecraft:pink_wool";

    private final int cols;
    private final int rows;
    private final int size;
    private final MazeCell[][] grid;
    private final Deque<MazeCell> cellStack = new ArrayDeque<>();
    private final int originX;
    private final int originY;
    private final String levelDirectory;

    private int lastRoomDir;
    private MazeCell currentCell;

    public PoolroomsMazeGenerator(int size, int rows, int cols, int originX, int originY, String levelDirectory) {
        this.size = size;
        this.rows = rows;
        this.cols = cols;
        this.grid = new MazeCell[rows][cols];
        this.originX = originX - 32;
        this.originY = originY - 32;
        this.levelDirectory = Objects.requireNonNull(levelDirectory, "levelDirectory");
    }

    /**
     * Generates the Poolrooms maze using a single advancing {@link RngSource} ({@code parallel-deterministic}).
     */
    public void setup(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource random
    ) {
        Objects.requireNonNull(random, "random");
        setup(world, templates, registry, () -> random);
    }

    /**
     * Generates the Poolrooms maze drawing a fresh {@link RngSource} from {@code stream} at each
     * upstream {@code Random.create()} site ({@code source-replay}).
     */
    public void setupReplay(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource.ReplayStream stream
    ) {
        Objects.requireNonNull(stream, "stream");
        setup(world, templates, registry, stream::nextRandom);
    }

    public void setup(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            Supplier<RngSource> rngSupplier
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(rngSupplier, "rngSupplier");

        for (int y = 0; y < this.rows; y++) {
            for (int x = 0; x < this.cols; x++) {
                int wx = x + ((this.size - 1) * x) + this.originX;
                int wz = y + ((this.size - 1) * y) + this.originY;
                if (world.getBlock(wx, 18, wz).isAir()) {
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
                removeWalls(this.currentCell, randNeighbor, rngSupplier.get());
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
                    cell.drawWallsWithDoors(world, this.levelDirectory, ROOM_COUNT, templates, registry, rngSupplier.get());
                }
            }
        }
    }

    /**
     * Exposes the generated maze grid (primarily for unit tests inspecting borders/doors/walls).
     */
    public MazeCell[][] grid() {
        return this.grid;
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

        List<MazeCell> neighbors = new ArrayList<>(8);
        List<Integer> roomDir = new ArrayList<>(8);

        if (y + 1 < this.rows) north = grid[x][y + 1];
        if (x + 1 < this.cols) west = grid[x + 1][y];
        if (y - 1 >= 0) south = grid[x][y - 1];
        if (x - 1 >= 0) east = grid[x - 1][y];

        if (north != null && !north.isVisited()) {
            neighbors.add(north);
            roomDir.add(1);
            if (this.lastRoomDir == 1) {
                neighbors.add(north);
                roomDir.add(1);
            }
        }
        if (west != null && !west.isVisited()) {
            neighbors.add(west);
            roomDir.add(2);
            if (this.lastRoomDir == 2) {
                neighbors.add(west);
                roomDir.add(2);
            }
        }
        if (south != null && !south.isVisited()) {
            neighbors.add(south);
            roomDir.add(3);
            if (this.lastRoomDir == 3) {
                neighbors.add(south);
                roomDir.add(3);
            }
        }
        if (east != null && !east.isVisited()) {
            neighbors.add(east);
            roomDir.add(4);
            if (this.lastRoomDir == 4) {
                neighbors.add(east);
                roomDir.add(4);
            }
        }

        int wx = this.currentCell.getWorldXPos();
        int wz = this.currentCell.getWorldYPos();

        String northId = world.getBlock(wx, 19, wz + this.size).blockId();
        if (YELLOW_WOOL_ID.equals(northId) || PINK_WOOL_ID.equals(northId)) {
            this.currentCell.removeNorthWall();
        }
        String southId = world.getBlock(wx, 19, wz - this.size).blockId();
        if (RED_WOOL_ID.equals(southId) || PINK_WOOL_ID.equals(southId)) {
            this.currentCell.removeSouthWall();
        }
        String westId = world.getBlock(wx + this.size, 19, wz).blockId();
        if (ORANGE_WOOL_ID.equals(westId) || PINK_WOOL_ID.equals(westId)) {
            this.currentCell.removeWestWall();
        }
        String eastId = world.getBlock(wx - this.size, 19, wz).blockId();
        if (LIME_WOOL_ID.equals(eastId) || PINK_WOOL_ID.equals(eastId)) {
            this.currentCell.removeEastWall();
        }

        if (!neighbors.isEmpty()) {
            int r = rngSupplier.get().nextBetweenInclusive(0, neighbors.size() - 1);
            this.lastRoomDir = roomDir.get(r);
            return neighbors.get(r);
        }
        return null;
    }

    public static void removeWalls(MazeCell currentCell, MazeCell neighbor, RngSource random) {
        if (currentCell.getGridPosX() - neighbor.getGridPosX() != 0) {
            int x = currentCell.getGridPosX() - neighbor.getGridPosX();
            int door = random.nextBetweenInclusive(1, 5);

            if (x > 0) {
                if (door == 1) {
                    currentCell.removeEastWall();
                    currentCell.addEastDoor();
                    neighbor.removeWestWall();
                    neighbor.addWestDoor();
                } else {
                    currentCell.removeEastWall();
                    neighbor.removeWestWall();
                }
            } else {
                if (door == 1) {
                    currentCell.removeWestWall();
                    currentCell.addWestDoor();
                    neighbor.removeEastWall();
                    neighbor.addEastDoor();
                } else {
                    currentCell.removeWestWall();
                    neighbor.removeEastWall();
                }
            }
        }

        if (currentCell.getGridPosY() - neighbor.getGridPosY() != 0) {
            int y = currentCell.getGridPosY() - neighbor.getGridPosY();
            int door = random.nextBetweenInclusive(1, 3);

            if (y > 0) {
                if (door == 1) {
                    currentCell.removeSouthWall();
                    currentCell.addSouthDoor();
                    neighbor.removeNorthWall();
                    neighbor.addNorthDoor();
                } else {
                    currentCell.removeSouthWall();
                    neighbor.removeNorthWall();
                }
            } else {
                if (door == 1) {
                    currentCell.removeNorthWall();
                    currentCell.addNorthDoor();
                    neighbor.removeSouthWall();
                    neighbor.addSouthDoor();
                } else {
                    currentCell.removeNorthWall();
                    neighbor.removeSouthWall();
                }
            }
        }
    }
}
