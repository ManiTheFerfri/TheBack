package com.theback.worldgen.level0;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.maze.MazeCell;
import com.theback.worldgen.maze.MazeCell.ResolvedRoom;
import com.theback.worldgen.maze.MazeCell.RoomCount;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Exact headless port of upstream {@code com.sp.world.generation.maze_generator.Level0MazeGenerator}.
 *
 * <p>Preserves every upstream quirk verbatim:
 * <ul>
 *   <li>Inverted compass directions: North={@code +Z}, West={@code +X}, South={@code -Z}, East={@code -X}.</li>
 *   <li>{@code LIME_WOOL} checked at {@code y=19} on all 4 directions, and at {@code y=4} on <b>North/West ONLY</b>.</li>
 *   <li>Symmetric border openings at even indices along all 4 edges.</li>
 *   <li>{@code Level0} {@link RoomCount} = {@code (8, 8, 8, 8, 8)}.</li>
 * </ul>
 */
public final class Level0MazeGenerator {
    public static final String LEVEL_ID = "level0";
    public static final RoomCount ROOM_COUNT = new RoomCount(8);
    private static final String LIME_WOOL_ID = "minecraft:lime_wool";

    private final int cols;
    private final int rows;
    private final int size;
    private final MazeCell[][] grid;
    private final Deque<MazeCell> cellStack = new ArrayDeque<>();
    private final int originX;
    private final int originY;
    private final String levelDirectory;

    private MazeCell currentCell;

    public Level0MazeGenerator(int size, int rows, int cols, int originX, int originY, String levelDirectory) {
        this.size = size;
        this.rows = rows;
        this.cols = cols;
        this.grid = new MazeCell[rows][cols];
        this.originX = originX - 32;
        this.originY = originY - 32;
        this.levelDirectory = Objects.requireNonNull(levelDirectory, "levelDirectory");
    }

    /**
     * Generates the Level 0 maze using a single advancing {@link RngSource} ({@code parallel-deterministic}).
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
     * Generates the Level 0 maze drawing a fresh {@link RngSource} from {@code stream} at each
     * upstream {@code Random.create()} site ({@code source-replay}), optionally invoking
     * {@code onPlaced} for every placed template so placement-time {@code drawing_marker}
     * block-entity seeds stay synchronized with the Fabric parity dumper.
     */
    public void setupReplay(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource.ReplayStream stream
    ) {
        setupReplay(world, templates, registry, stream, null);
    }

    public void setupReplay(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource.ReplayStream stream,
            TemplatePlacementListener onPlaced
    ) {
        Objects.requireNonNull(stream, "stream");
        setup(world, templates, registry, stream::nextRandom, onPlaced);
    }

    @FunctionalInterface
    public interface TemplatePlacementListener {
        void onPlaced(StructureTemplate template, int posX, int posY, int posZ, com.theback.nbt.BlockRotation rotation);
    }

    public void setup(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            Supplier<RngSource> rngSupplier
    ) {
        setup(world, templates, registry, rngSupplier, null);
    }

    public void setup(
            VirtualStructureWorld world,
            StructureRepository templates,
            CarrierRegistry registry,
            Supplier<RngSource> rngSupplier,
            TemplatePlacementListener onPlaced
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(rngSupplier, "rngSupplier");

        for (int y = 0; y < this.rows; y++) {
            for (int x = 0; x < this.cols; x++) {
                int wx = x + ((this.size - 1) * x) + this.originX;
                int wz = y + ((this.size - 1) * y) + this.originY;
                if (world.getBlock(wx, 19, wz).isAir()) {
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

        // Connect adjacent macro mazes symmetrically
        for (int i = 0; i < this.cols; i += 2) {
            MazeCell cell = this.grid[i][0];
            if (cell != null) {
                cell.removeSouthWall();
            }
        }
        for (int i = 0; i < this.cols; i += 2) {
            MazeCell cell = this.grid[this.cols - 1][i];
            if (cell != null) {
                cell.removeWestWall();
            }
        }
        for (int i = this.cols - 1; i >= 0; i -= 2) {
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
                    if (onPlaced == null) {
                        cell.drawWalls(world, this.levelDirectory, ROOM_COUNT, templates, registry, rngSupplier.get());
                    } else {
                        ResolvedRoom resolved = cell.resolveWalls(this.levelDirectory, ROOM_COUNT, rngSupplier.get());
                        int[] anchor = cell.placementAnchor(resolved.rotation());
                        templates.find(resolved.templatePath()).ifPresent(tpl -> {
                            world.placeTemplate(tpl, anchor[0], anchor[1], anchor[2], resolved.rotation(), registry);
                            onPlaced.onPlaced(tpl, anchor[0], anchor[1], anchor[2], resolved.rotation());
                        });
                    }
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

        // Upstream checks LIME_WOOL at y=4 on North and West ONLY
        if (isLimeWool(world, wx, 19, wz + this.size) || isLimeWool(world, wx, 4, wz + this.size)) {
            this.currentCell.removeNorthWall();
        }
        if (isLimeWool(world, wx, 19, wz - this.size)) {
            this.currentCell.removeSouthWall();
        }
        if (isLimeWool(world, wx + this.size, 19, wz) || isLimeWool(world, wx + this.size, 4, wz)) {
            this.currentCell.removeWestWall();
        }
        if (isLimeWool(world, wx - this.size, 19, wz)) {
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

    private static boolean isLimeWool(VirtualStructureWorld world, int x, int y, int z) {
        return LIME_WOOL_ID.equals(world.getBlock(x, y, z).blockId());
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
