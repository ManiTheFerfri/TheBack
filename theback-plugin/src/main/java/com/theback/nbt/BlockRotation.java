package com.theback.nbt;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Exact vanilla {@code StructureTemplate.transform} rotation math around local origin {@code (0, 0, 0)}.
 */
public enum BlockRotation {
    NONE,
    CLOCKWISE_90,
    CLOCKWISE_180,
    COUNTERCLOCKWISE_90;

    private static final String[] CARDINAL_FACINGS = {"north", "east", "south", "west"};

    public int rotateX(int lx, int ly, int lz) {
        return switch (this) {
            case NONE -> lx;
            case CLOCKWISE_90 -> -lz;
            case CLOCKWISE_180 -> -lx;
            case COUNTERCLOCKWISE_90 -> lz;
        };
    }

    public int rotateY(int lx, int ly, int lz) {
        return ly;
    }

    public int rotateZ(int lx, int ly, int lz) {
        return switch (this) {
            case NONE -> lz;
            case CLOCKWISE_90 -> lx;
            case CLOCKWISE_180 -> -lz;
            case COUNTERCLOCKWISE_90 -> -lx;
        };
    }

    public int[] rotatePos(int lx, int ly, int lz) {
        return new int[]{rotateX(lx, ly, lz), ly, rotateZ(lx, ly, lz)};
    }

    public String rotateFacing(String facing) {
        Objects.requireNonNull(facing, "facing");
        return switch (facing) {
            case "up", "down" -> facing;
            case "north" -> CARDINAL_FACINGS[ordinal() & 3];
            case "east" -> CARDINAL_FACINGS[(1 + ordinal()) & 3];
            case "south" -> CARDINAL_FACINGS[(2 + ordinal()) & 3];
            case "west" -> CARDINAL_FACINGS[(3 + ordinal()) & 3];
            default -> throw new IllegalArgumentException("Unknown facing value: " + facing);
        };
    }

    public String rotateAxis(String axis) {
        Objects.requireNonNull(axis, "axis");
        return switch (axis) {
            case "y" -> "y";
            case "x" -> (this == CLOCKWISE_90 || this == COUNTERCLOCKWISE_90) ? "z" : "x";
            case "z" -> (this == CLOCKWISE_90 || this == COUNTERCLOCKWISE_90) ? "x" : "z";
            default -> throw new IllegalArgumentException("Unknown axis value: " + axis);
        };
    }

    public int rotateRotation(int rotation) {
        if (rotation < 0 || rotation > 15) {
            throw new IllegalArgumentException("Rotation property must be in 0..15, got: " + rotation);
        }
        return (rotation + ordinal() * 4) & 15;
    }

    public Map<String, String> rotateProps(Map<String, String> props) {
        if (props == null || props.isEmpty()) {
            return Map.of();
        }
        if (this == NONE) {
            return Collections.unmodifiableMap(new TreeMap<>(props));
        }
        Map<String, String> rotated = new TreeMap<>();
        for (Map.Entry<String, String> e : props.entrySet()) {
            String key = e.getKey();
            String val = e.getValue();
            String newVal = switch (key) {
                case "facing" -> rotateFacing(val);
                case "axis" -> rotateAxis(val);
                case "rotation" -> {
                    int parsed;
                    try {
                        parsed = Integer.parseInt(val);
                    } catch (NumberFormatException ex) {
                        throw new IllegalArgumentException("Invalid integer rotation property: " + val, ex);
                    }
                    yield Integer.toString(rotateRotation(parsed));
                }
                default -> val;
            };
            rotated.put(key, newVal);
        }
        return Collections.unmodifiableMap(rotated);
    }
}
