package com.theback.worldgen.maze;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;

import java.util.Objects;

/**
 * Headless port of upstream {@code com.sp.world.generation.maze_generator.cells.MazeCell}.
 *
 * <p>Uses the exact upstream inverted compass bit layout:
 * <ul>
 *   <li>{@code NORTH = 8 (1000, +Z)}</li>
 *   <li>{@code WEST  = 4 (0100, +X)}</li>
 *   <li>{@code SOUTH = 2 (0010, -Z)}</li>
 *   <li>{@code EAST  = 1 (0001, -X)}</li>
 * </ul>
 */
public class MazeCell {
    public static final int NORTH = 8; // 1000 (+Z)
    public static final int WEST = 4;  // 0100 (+X)
    public static final int SOUTH = 2; // 0010 (-Z)
    public static final int EAST = 1;  // 0001 (-X)
    public static final int DEFAULT_WALL_Y = 20;

    public record RoomCount(int aRoomCount, int bRoomCount, int cRoomCount, int dRoomCount, int eRoomCount) {
        public RoomCount(int i) {
            this(i, i, i, i, i);
        }
    }

    public record ResolvedRoom(String templatePath, BlockRotation rotation, int rotatedDoors) {}

    private final int worldYPos;
    private final int worldXPos;
    private final int gridPosX;
    private final int gridPosY;
    private final int cellSize;

    private int walls;
    private int doors;
    private boolean visited;

    public MazeCell(int worldYPos, int worldXPos, int cellSize, int gridPosY, int gridPosX) {
        this.worldXPos = worldXPos;
        this.worldYPos = worldYPos;
        this.gridPosX = gridPosX;
        this.gridPosY = gridPosY;
        this.walls = 15; // 1111 North, West, South, East (1 = wall present)
        this.doors = 0;  // 0000 (1 = door present)
        this.cellSize = cellSize;
        this.visited = false;
    }

    public ResolvedRoom resolveWallsWithDoors(String levelId, RoomCount roomCount, RngSource random) {
        Objects.requireNonNull(levelId, "levelId");
        Objects.requireNonNull(roomCount, "roomCount");
        Objects.requireNonNull(random, "random");

        int aroomNumber = random.nextBetweenInclusive(1, roomCount.aRoomCount());
        int broomNumber = random.nextBetweenInclusive(1, roomCount.bRoomCount());
        int croomNumber = random.nextBetweenInclusive(1, roomCount.cRoomCount());
        int droomNumber = random.nextBetweenInclusive(1, roomCount.dRoomCount());
        int eroomNumber = random.nextBetweenInclusive(1, roomCount.eRoomCount());

        ResolvedRoom resolved = resolveWallsWithDoors(
                levelId, this.walls, this.doors,
                aroomNumber, broomNumber, croomNumber, droomNumber, eroomNumber
        );
        this.doors = resolved.rotatedDoors();
        return resolved;
    }

    public ResolvedRoom resolveWalls(String levelId, RoomCount roomCount, RngSource random) {
        Objects.requireNonNull(levelId, "levelId");
        Objects.requireNonNull(roomCount, "roomCount");
        Objects.requireNonNull(random, "random");

        int aroomNumber = random.nextBetweenInclusive(1, roomCount.aRoomCount());
        int broomNumber = random.nextBetweenInclusive(1, roomCount.bRoomCount());
        int croomNumber = random.nextBetweenInclusive(1, roomCount.cRoomCount());
        int droomNumber = random.nextBetweenInclusive(1, roomCount.dRoomCount());
        int eroomNumber = random.nextBetweenInclusive(1, roomCount.eRoomCount());

        return resolveWalls(
                levelId, this.walls,
                aroomNumber, broomNumber, croomNumber, droomNumber, eroomNumber
        );
    }

    public void drawWallsWithDoors(
            VirtualStructureWorld world,
            String levelId,
            RoomCount roomCount,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource random
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(registry, "registry");

        ResolvedRoom resolved = resolveWallsWithDoors(levelId, roomCount, random);
        int[] anchor = placementAnchor(resolved.rotation());
        templates.find(resolved.templatePath()).ifPresent(tpl ->
                world.placeTemplate(tpl, anchor[0], anchor[1], anchor[2], resolved.rotation(), registry));
    }

    public void drawWalls(
            VirtualStructureWorld world,
            String levelId,
            RoomCount roomCount,
            StructureRepository templates,
            CarrierRegistry registry,
            RngSource random
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(templates, "templates");
        Objects.requireNonNull(registry, "registry");

        ResolvedRoom resolved = resolveWalls(levelId, roomCount, random);
        int[] anchor = placementAnchor(resolved.rotation());
        templates.find(resolved.templatePath()).ifPresent(tpl ->
                world.placeTemplate(tpl, anchor[0], anchor[1], anchor[2], resolved.rotation(), registry));
    }

    /**
     * Exact upstream placement offset table ({@code MazeCell.java:247-271}).
     */
    public int[] placementAnchor(BlockRotation rotation) {
        Objects.requireNonNull(rotation, "rotation");
        return switch (rotation) {
            case NONE -> new int[]{this.worldXPos, DEFAULT_WALL_Y, this.worldYPos};
            case CLOCKWISE_90 -> new int[]{this.worldXPos + (this.cellSize - 1), DEFAULT_WALL_Y, this.worldYPos};
            case COUNTERCLOCKWISE_90 -> new int[]{this.worldXPos, DEFAULT_WALL_Y, this.worldYPos + (this.cellSize - 1)};
            case CLOCKWISE_180 -> new int[]{
                    this.worldXPos + (this.cellSize - 1),
                    DEFAULT_WALL_Y,
                    this.worldYPos + (this.cellSize - 1)
            };
        };
    }

    public static ResolvedRoom resolveWallsWithDoors(
            String levelId,
            int walls,
            int doors,
            int aroomNumber,
            int broomNumber,
            int croomNumber,
            int droomNumber,
            int eroomNumber
    ) {
        return switch (walls) {
            case 0 -> switch (doors) { // 0000 ╬
                case 0 -> new ResolvedRoom(levelId + "/aroom_" + aroomNumber, BlockRotation.NONE, doors);

                // ONE DOOR
                case 8 -> new ResolvedRoom(levelId + "/aroom_1door_" + aroomNumber, BlockRotation.NONE, doors);
                case 4 -> new ResolvedRoom(levelId + "/aroom_1door_" + aroomNumber, BlockRotation.COUNTERCLOCKWISE_90, doors);
                case 2 -> new ResolvedRoom(levelId + "/aroom_1door_" + aroomNumber, BlockRotation.CLOCKWISE_180, doors);
                case 1 -> new ResolvedRoom(levelId + "/aroom_1door_" + aroomNumber, BlockRotation.CLOCKWISE_90, doors);

                // CORNER DOORS
                case 9 -> new ResolvedRoom(levelId + "/aroom_cornerdoor_" + aroomNumber, BlockRotation.NONE, doors);
                case 3 -> new ResolvedRoom(levelId + "/aroom_cornerdoor_" + aroomNumber, BlockRotation.CLOCKWISE_90, doors);
                case 6 -> new ResolvedRoom(levelId + "/aroom_cornerdoor_" + aroomNumber, BlockRotation.CLOCKWISE_180, doors);
                case 12 -> new ResolvedRoom(levelId + "/aroom_cornerdoor_" + aroomNumber, BlockRotation.COUNTERCLOCKWISE_90, doors);

                // HALLWAY DOORS
                case 10 -> new ResolvedRoom(levelId + "/aroom_halldoor_" + aroomNumber, BlockRotation.NONE, doors);
                case 5 -> new ResolvedRoom(levelId + "/aroom_halldoor_" + aroomNumber, BlockRotation.CLOCKWISE_90, doors);

                // THREE DOORS
                case 13 -> new ResolvedRoom(levelId + "/aroom_3door_" + aroomNumber, BlockRotation.NONE, doors);
                case 11 -> new ResolvedRoom(levelId + "/aroom_3door_" + aroomNumber, BlockRotation.CLOCKWISE_90, doors);
                case 7 -> new ResolvedRoom(levelId + "/aroom_3door_" + aroomNumber, BlockRotation.CLOCKWISE_180, doors);
                case 14 -> new ResolvedRoom(levelId + "/aroom_3door_" + aroomNumber, BlockRotation.COUNTERCLOCKWISE_90, doors);

                // ALL FOUR DOORS
                default -> new ResolvedRoom(levelId + "/aroom_4door_" + aroomNumber, BlockRotation.NONE, doors);
            };

            case 8 -> { // 1000 ╦
                int rotDoors = MathStuff.rotateBits(doors, 2);
                yield new ResolvedRoom(threeWayDoor(levelId, rotDoors, broomNumber), BlockRotation.CLOCKWISE_180, rotDoors);
            }
            case 4 -> { // 0100 ╠
                int rotDoors = MathStuff.rotateBits(doors, 1);
                yield new ResolvedRoom(threeWayDoor(levelId, rotDoors, broomNumber), BlockRotation.CLOCKWISE_90, rotDoors);
            }
            case 2 -> // 0010 ╩
                    new ResolvedRoom(threeWayDoor(levelId, doors, broomNumber), BlockRotation.NONE, doors);
            case 1 -> { // 0001 ╣
                int rotDoors = MathStuff.rotateBits(doors, 3);
                yield new ResolvedRoom(threeWayDoor(levelId, rotDoors, broomNumber), BlockRotation.COUNTERCLOCKWISE_90, rotDoors);
            }

            case 12 -> { // 1100 ╔
                int rotDoors = MathStuff.rotateBits(doors, 1);
                yield new ResolvedRoom(cornerDoor(levelId, rotDoors, croomNumber), BlockRotation.CLOCKWISE_90, rotDoors);
            }
            case 10 -> { // 1010 ═
                int rotDoors = MathStuff.rotateBits(doors, 1);
                yield new ResolvedRoom(hallwayDoor(levelId, rotDoors, droomNumber), BlockRotation.CLOCKWISE_90, rotDoors);
            }
            case 9 -> { // 1001 ╗
                int rotDoors = MathStuff.rotateBits(doors, 2);
                yield new ResolvedRoom(cornerDoor(levelId, rotDoors, croomNumber), BlockRotation.CLOCKWISE_180, rotDoors);
            }
            case 6 -> // 0110 ╚
                    new ResolvedRoom(cornerDoor(levelId, doors, croomNumber), BlockRotation.NONE, doors);
            case 5 -> // 0101 ║
                    new ResolvedRoom(hallwayDoor(levelId, doors, droomNumber), BlockRotation.NONE, doors);
            case 3 -> { // 0011 ╝
                int rotDoors = MathStuff.rotateBits(doors, 3);
                yield new ResolvedRoom(cornerDoor(levelId, rotDoors, croomNumber), BlockRotation.COUNTERCLOCKWISE_90, rotDoors);
            }

            case 14 -> { // 1110 ╞
                int rotDoors = MathStuff.rotateBits(doors, 1);
                yield new ResolvedRoom(singleDoor(levelId, rotDoors, eroomNumber), BlockRotation.CLOCKWISE_90, rotDoors);
            }
            case 7 -> // 0111 ╨
                    new ResolvedRoom(singleDoor(levelId, doors, eroomNumber), BlockRotation.NONE, doors);
            case 11 -> { // 1011 ╡
                int rotDoors = MathStuff.rotateBits(doors, 3);
                yield new ResolvedRoom(singleDoor(levelId, rotDoors, eroomNumber), BlockRotation.COUNTERCLOCKWISE_90, rotDoors);
            }
            case 13 -> { // 1101 ╥
                int rotDoors = MathStuff.rotateBits(doors, 2);
                yield new ResolvedRoom(singleDoor(levelId, rotDoors, eroomNumber), BlockRotation.CLOCKWISE_180, rotDoors);
            }

            default -> // 1111 or unexpected
                    new ResolvedRoom(levelId + "/aroom_" + aroomNumber, BlockRotation.NONE, doors);
        };
    }

    public static ResolvedRoom resolveWalls(
            String levelId,
            int walls,
            int aroomNumber,
            int broomNumber,
            int croomNumber,
            int droomNumber,
            int eroomNumber
    ) {
        return switch (walls) {
            case 0 -> new ResolvedRoom(levelId + "/aroom_" + aroomNumber, BlockRotation.NONE, 0);
            case 8 -> new ResolvedRoom(levelId + "/broom_" + broomNumber, BlockRotation.CLOCKWISE_180, 0);
            case 4 -> new ResolvedRoom(levelId + "/broom_" + broomNumber, BlockRotation.CLOCKWISE_90, 0);
            case 2 -> new ResolvedRoom(levelId + "/broom_" + broomNumber, BlockRotation.NONE, 0);
            case 1 -> new ResolvedRoom(levelId + "/broom_" + broomNumber, BlockRotation.COUNTERCLOCKWISE_90, 0);
            case 12 -> new ResolvedRoom(levelId + "/croom_" + croomNumber, BlockRotation.CLOCKWISE_90, 0);
            case 10 -> new ResolvedRoom(levelId + "/droom_" + droomNumber, BlockRotation.CLOCKWISE_90, 0);
            case 9 -> new ResolvedRoom(levelId + "/croom_" + croomNumber, BlockRotation.CLOCKWISE_180, 0);
            case 6 -> new ResolvedRoom(levelId + "/croom_" + croomNumber, BlockRotation.NONE, 0);
            case 5 -> new ResolvedRoom(levelId + "/droom_" + droomNumber, BlockRotation.NONE, 0);
            case 3 -> new ResolvedRoom(levelId + "/croom_" + croomNumber, BlockRotation.COUNTERCLOCKWISE_90, 0);
            case 14 -> new ResolvedRoom(levelId + "/eroom_" + eroomNumber, BlockRotation.CLOCKWISE_90, 0);
            case 7 -> new ResolvedRoom(levelId + "/eroom_" + eroomNumber, BlockRotation.NONE, 0);
            case 11 -> new ResolvedRoom(levelId + "/eroom_" + eroomNumber, BlockRotation.COUNTERCLOCKWISE_90, 0);
            case 13 -> new ResolvedRoom(levelId + "/eroom_" + eroomNumber, BlockRotation.CLOCKWISE_180, 0);
            default -> new ResolvedRoom(levelId + "/aroom_" + aroomNumber, BlockRotation.NONE, 0);
        };
    }

    public static String threeWayDoor(String level, int doors, int broomNumber) {
        return switch (doors) {
            case 0 -> level + "/broom_" + broomNumber;
            case 1 -> level + "/broom_1door_east_" + broomNumber;
            case 4 -> level + "/broom_1door_west_" + broomNumber;
            case 8 -> level + "/broom_1door_north_" + broomNumber;
            case 9 -> level + "/broom_2door_1_" + broomNumber;
            case 12 -> level + "/broom_2door_2_" + broomNumber;
            case 5 -> level + "/broom_2door_" + broomNumber;
            default -> level + "/broom_3door_" + broomNumber;
        };
    }

    public static String cornerDoor(String level, int doors, int croomNumber) {
        return switch (doors) {
            case 0 -> level + "/croom_" + croomNumber;
            case 1 -> level + "/croom_1door_1_" + croomNumber;
            case 8 -> level + "/croom_1door_2_" + croomNumber;
            default -> level + "/croom_2door_" + croomNumber;
        };
    }

    public static String hallwayDoor(String level, int doors, int droomNumber) {
        return switch (doors) {
            case 0 -> level + "/droom_" + droomNumber;
            case 2 -> level + "/droom_1door_1_" + droomNumber;
            case 8 -> level + "/droom_1door_2_" + droomNumber;
            default -> level + "/droom_2door_" + droomNumber;
        };
    }

    public static String singleDoor(String level, int doors, int eroomNumber) {
        if (doors == 8) {
            return level + "/eroom_door_" + eroomNumber;
        }
        return level + "/eroom_" + eroomNumber;
    }

    public int getGridPosX() {
        return this.gridPosX;
    }

    public int getGridPosY() {
        return this.gridPosY;
    }

    public int getCellSize() {
        return this.cellSize;
    }

    public int getWalls() {
        return this.walls;
    }

    public void setWalls(int walls) {
        this.walls = walls & 15;
    }

    public int getDoors() {
        return this.doors;
    }

    public void setDoors(int doors) {
        this.doors = doors & 15;
    }

    public boolean isVisited() {
        return visited;
    }

    public void setVisited(boolean visited) {
        this.visited = visited;
    }

    public int getWorldXPos() {
        return this.worldXPos;
    }

    public int getWorldYPos() {
        return this.worldYPos;
    }

    public void addNorthDoor() {
        this.doors |= NORTH;
    }

    public void addWestDoor() {
        this.doors |= WEST;
    }

    public void addSouthDoor() {
        this.doors |= SOUTH;
    }

    public void addEastDoor() {
        this.doors |= EAST;
    }

    public void removeNorthWall() {
        this.walls &= ~NORTH;
    }

    public void removeWestWall() {
        this.walls &= ~WEST;
    }

    public void removeSouthWall() {
        this.walls &= ~SOUTH;
    }

    public void removeEastWall() {
        this.walls &= ~EAST;
    }
}
