package com.buildgen.plan;

import com.buildgen.config.SpecialRoomTemplate;
import com.buildgen.geom.BoundaryEdge;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialSlot;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Runtime form of one selected special-room template: the fixed template, the
 * stair variant it serves (when {@code kind} is {@code stair}), the runtime
 * annex room id and the requested copy count.
 *
 * <p>Geometry is template-driven: the template's fixed {@code width x depth}
 * plane is rotated so its {@code BOTTOM} row faces the host room. The handler
 * must still prove the resulting rectangle against the real
 * {@link StairReservation} size, so a template that does not fit the current
 * stair shape is rejected instead of trusted from an old comment.</p>
 */
public record SpecialRoomPlan(
        String ruleId,
        SpecialRoomTemplate template,
        StairKind stairKind,
        String roomId,
        int count) {

    /** Registered handler kind for stair rooms. */
    public static final String KIND_STAIR = "stair";
    /** Stable runtime annex id shared by every stair template variant. */
    public static final String STAIR_ROOM_ID = "stair_room";
    /** One straight block per storey row; RoomProgram pins the storey to five. */
    public static final int STRAIGHT_TREADS = 5;
    /** Eight half treads around the well plus two on the upper slab row. */
    public static final int SPIRAL_TREADS = 10;

    public SpecialRoomPlan {
        if (ruleId == null || ruleId.isBlank()) {
            throw new IllegalArgumentException("ruleId must not be blank");
        }
        Objects.requireNonNull(template, "template");
        if (roomId == null || roomId.isBlank()) {
            throw new IllegalArgumentException("roomId must not be blank");
        }
        if (count < 1) {
            throw new IllegalArgumentException("count must be >= 1");
        }
        if (KIND_STAIR.equals(template.kind()) && stairKind == null) {
            throw new IllegalArgumentException("stair special room needs a stair kind");
        }
        if (!KIND_STAIR.equals(template.kind()) && stairKind != null) {
            throw new IllegalArgumentException("non-stair special room must not carry a stair kind");
        }
    }

    /** Runtime annex id convention: the handler kind plus {@code _room}. */
    public static String roomIdFor(String kind) {
        return kind + "_room";
    }

    public boolean isStair() {
        return KIND_STAIR.equals(template.kind());
    }

    /** True when this plan can be joined to a host at all. */
    public boolean canJoin() {
        return template.joinable() && template.mergeIntoHost() && template.joinSide() != null;
    }

    /**
     * The world face the template's BOTTOM row faces when the annex sits on
     * {@code placementSide} of the host: always the host-facing side.
     */
    public Side joinWorldSide(Side placementSide) {
        return placementSide.opposite();
    }

    private boolean horizontalJoin(Side placementSide) {
        Side join = joinWorldSide(placementSide);
        return join == Side.NORTH || join == Side.SOUTH;
    }

    /** World X extent of the rotated template rectangle. */
    public int worldWidth(Side placementSide) {
        return horizontalJoin(placementSide) ? template.width() : template.depth();
    }

    /** World Z extent of the rotated template rectangle. */
    public int worldDepth(Side placementSide) {
        return horizontalJoin(placementSide) ? template.depth() : template.width();
    }

    /**
     * Run length of the host side the BOTTOM row must cover; the join edge is
     * the template width, parallel to the host side.
     */
    public int joinRunLength() {
        return template.width();
    }

    /** Candidate world rectangle for one host side and slide offset. */
    public RectInt worldRect(RectInt hostBounds, Side placementSide, int offset) {
        int width = worldWidth(placementSide);
        int depth = worldDepth(placementSide);
        if (offset < 0 || offset + joinRunLength() > hostRunLength(hostBounds, placementSide)) {
            throw new IllegalArgumentException("special room offset leaves the host side: " + offset);
        }
        return switch (placementSide) {
            case NORTH -> new RectInt(hostBounds.x0() + offset, hostBounds.x0() + offset + width,
                    hostBounds.z0() - depth, hostBounds.z0());
            case SOUTH -> new RectInt(hostBounds.x0() + offset, hostBounds.x0() + offset + width,
                    hostBounds.z1(), hostBounds.z1() + depth);
            case WEST -> new RectInt(hostBounds.x0() - depth, hostBounds.x0(),
                    hostBounds.z0() + offset, hostBounds.z0() + offset + joinRunLength());
            case EAST -> new RectInt(hostBounds.x1(), hostBounds.x1() + depth,
                    hostBounds.z0() + offset, hostBounds.z0() + offset + joinRunLength());
        };
    }

    private static int hostRunLength(RectInt hostBounds, Side placementSide) {
        return placementSide == Side.NORTH || placementSide == Side.SOUTH
                ? hostBounds.width()
                : hostBounds.height();
    }

    /** The annex clear cells for one world rectangle; straight is the full rect. */
    public CellSet roomCells(RectInt rect, Side placementSide) {
        if (stairKind != StairKind.SPIRAL) {
            return CellSet.of(rect);
        }
        return spiralCells(rect, placementSide);
    }

    /**
     * Spiral room cells: the eight-cell 3x3 well ring plus the two-row landing
     * strip on the host side. The well centre is the newel column and is never a
     * clear cell.
     */
    public CellSet spiralCells(RectInt rect, Side placementSide) {
        Side join = joinWorldSide(placementSide);
        int width = template.width();
        int depth = template.depth();
        CellSet.Builder builder = CellSet.builder();
        for (int v = 0; v < depth; v++) {
            for (int u = 0; u < width; u++) {
                if (v < 3) {
                    boolean ring = v == 0 || v == 2 || u == 0 || u == width - 1;
                    if (!ring) {
                        continue;
                    }
                }
                int[] world = planeToWorld(rect, join, u, v);
                builder.add(new RectInt(world[0], world[0] + 1, world[1], world[1] + 1));
            }
        }
        return builder.build();
    }

    /**
     * BOTTOM-row cells that face a host clear cell. Only this contact segment is
     * open; an unjoined bottom row keeps the normal wall band.
     */
    public CellSet contactCells(CellSet roomCells, CellSet hostCells, Side placementSide) {
        Side join = joinWorldSide(placementSide);
        CellSet.Builder builder = CellSet.builder();
        int depth = template.depth();
        for (int u = 0; u < template.width(); u++) {
            int[] world = planeToWorld(roomCells.bounds().orElseThrow(), join, u, depth - 1);
            if (!roomCells.contains(world[0], world[1])) {
                continue;
            }
            if (hostCells.contains(world[0] + join.dx(), world[1] + join.dz())) {
                builder.add(new RectInt(world[0], world[0] + 1, world[1], world[1] + 1));
            }
        }
        return builder.build();
    }

    /**
     * Wall material overrides for the annex wall band, expressed at the plan
     * stage. The template's {@code defaultSlot} replaces the Shell default wall
     * on every wall cell touching the annex; non-NONE section tokens replace the
     * default slot on their cell and row. NONE token cells stay at the template
     * default wall.
     */
    public Map<GridPos, MaterialSlot> wallSlots(
            CellSet roomCells, CellSet wallCells, Side placementSide,
            int floorY, int storeyHeight) {
        Objects.requireNonNull(roomCells, "roomCells");
        Objects.requireNonNull(wallCells, "wallCells");
        Map<GridPos, MaterialSlot> out = new LinkedHashMap<>();
        // Baseline: the template's own wall slot for its whole wall band.
        CellSet band = annexWallBand(roomCells, wallCells);
        if (template.defaultWallSlot() != MaterialSlot.WALL) {
            for (CellSet.Cell cell : band) {
                for (int row = 0; row < storeyHeight; row++) {
                    out.put(new GridPos(cell.x(), floorY + row, cell.z()),
                            template.defaultWallSlot());
                }
            }
        }
        Side join = joinWorldSide(placementSide);
        RectInt bounds = roomCells.bounds().orElseThrow();
        for (SpecialRoomTemplate.WallSection section : template.sections()) {
            Side worldSide = worldSide(section.side(), join);
            int width = template.width();
            int depth = template.depth();
            for (int column = 0; column < section.side().runLength(width, depth); column++) {
                int[] plane = sectionPlaneCell(section.side(), column, width, depth);
                int[] world = planeToWorld(bounds, join, plane[0], plane[1]);
                if (!roomCells.contains(world[0], world[1])) {
                    continue;
                }
                int wallX = world[0] + worldSide.dx();
                int wallZ = world[1] + worldSide.dz();
                if (!wallCells.contains(wallX, wallZ)) {
                    continue;
                }
                for (int row = 0; row < storeyHeight; row++) {
                    Optional<MaterialSlot> slot = section.slotAt(row, column);
                    if (slot.isPresent()) {
                        out.put(new GridPos(wallX, floorY + row, wallZ), slot.get());
                    }
                }
            }
        }
        return out;
    }

    private static CellSet annexWallBand(CellSet roomCells, CellSet wallCells) {
        CellSet.Builder builder = CellSet.builder();
        for (CellSet.Cell cell : roomCells) {
            for (Side side : Side.values()) {
                int x = cell.x() + side.dx();
                int z = cell.z() + side.dz();
                if (wallCells.contains(x, z) && !roomCells.contains(x, z)) {
                    builder.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        return builder.build();
    }

    /** Plane cell of one template side at {@code column} of that side's run. */
    private static int[] sectionPlaneCell(
            SpecialRoomTemplate.PlaneSide side, int column, int width, int depth) {
        return switch (side) {
            case TOP -> new int[] {column, 0};
            case BOTTOM -> new int[] {column, depth - 1};
            case LEFT -> new int[] {0, column};
            case RIGHT -> new int[] {width - 1, column};
        };
    }

    /** Maps a plane grid cell to a world cell for the rotated placement. */
    static int[] planeToWorld(RectInt rect, Side join, int u, int v) {
        return switch (join) {
            case SOUTH -> new int[] {rect.x0() + u, rect.z0() + v};
            case NORTH -> new int[] {rect.x1() - 1 - u, rect.z1() - 1 - v};
            case EAST -> new int[] {rect.x0() + v, rect.z0() + u};
            case WEST -> new int[] {rect.x1() - 1 - v, rect.z0() + u};
        };
    }

    /** Maps a plane-local template side to the world side after rotation. */
    static Side worldSide(SpecialRoomTemplate.PlaneSide plane, Side join) {
        return switch (join) {
            case SOUTH -> switch (plane) {
                case TOP -> Side.NORTH;
                case BOTTOM -> Side.SOUTH;
                case LEFT -> Side.WEST;
                case RIGHT -> Side.EAST;
            };
            case NORTH -> switch (plane) {
                case TOP -> Side.SOUTH;
                case BOTTOM -> Side.NORTH;
                case LEFT -> Side.EAST;
                case RIGHT -> Side.WEST;
            };
            case EAST -> switch (plane) {
                case TOP -> Side.WEST;
                case BOTTOM -> Side.EAST;
                case LEFT -> Side.NORTH;
                case RIGHT -> Side.SOUTH;
            };
            case WEST -> switch (plane) {
                case TOP -> Side.EAST;
                case BOTTOM -> Side.WEST;
                case LEFT -> Side.NORTH;
                case RIGHT -> Side.SOUTH;
            };
        };
    }
}