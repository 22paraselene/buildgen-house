package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.StylePack;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** A room-bound nine-grid authors the upper floor opening without a gallery config key. */
class GalleryHallTest {
    private static final long SEED = 12L;
    private static final RectInt HALL = new RectInt(0, 11, 0, 15);
    private static final CellSet HALL_CELLS = CellSet.of(HALL);
    private static final CellSet VOID = CellSet.of(new RectInt(3, 8, 3, 12));
    private static final CellSet RAIL_HALO = CellSet.of(VOID.bounds().orElseThrow().expand(1));
    private static final CellSet RAIL = RAIL_HALO.difference(VOID);
    private static final String BUILDING = """
            {"id":"reading_hall","category":"residential","style":"plains","content":"house_content",
             "rules":{"layout":{"mode":"%s"}},
             "roof":{"kind":"default"},
             "roomStructure":{"kind":"rectangle","profile":"gallery_hall"},
             "floors":[{"floors":2,"weight":100}],
             "specialRooms":{
               "stair_straight":{"template":"stair_room","chance":100,"count":1},
               "stair_spiral":{"template":"stair_room_spiral","chance":100,"count":1}},
             "doors":{"entry":[{"profile":"entry_door_double","weight":100}],
                      "room":[{"profile":"room_door_single","weight":100}]},
             "rooms":{"required":[
               {"id":"reading_room","type":"LIVING","dimensions":[{"width":11,"depth":15}]}]},
             "components":{"doors":{"count":1},"stair_rooms":{"count":1}}}
            """;

    @Test
    void templateAirDerivesTheGalleryAndLeavesATwoWideStairSafeLoop() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        for (String mode : List.of("ALIGNED", "AXIAL")) {
            var assembly = assemble(style, mode, Direction.NORTH);
            GroundFloorPlan ground = assembly.ground();
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            RoomPlan living = ground.floor().roomById("living").orElseThrow();
            RoomPlan gallery = upper.rooms().roomById("upper_living").orElseThrow();

            assertEquals(HALL, living.bounds().orElseThrow(), mode);
            assertEquals(HALL_CELLS, living.cells(), mode + ": the hall stays intact on the ground floor");
            assertEquals(VOID, living.openAirCells(), mode + ": AIR in the upper floor slice derives the void");
            assertTrue(VOID.intersection(ground.floor().roomById("stair_room")
                    .orElseGet(() -> ground.floor().roomById("stair_spiral_room").orElseThrow())
                    .cells()).isEmpty(), mode + ": the stair is a separate room");

            CellSet ring = HALL_CELLS.difference(VOID);
            assertEquals(120, ring.size(), mode);
            assertEquals(ring, gallery.cells(), mode + ": the upper gallery keeps the complete ring");
            assertEquals(VOID, gallery.openAirCells(), mode);
            assertEquals(VOID, upper.openAirCells(), mode);
            assertTrue(upper.stairCoreCells().intersection(ring).isEmpty(),
                    mode + ": stair carving must not remove gallery cells");
            assertEquals(ring.union(upper.exitLanding()).union(upper.exitApproach()),
                    upper.floorCells(), mode);

            BuildingShell shell = assembly.upperShell().orElseThrow();
            assertEquals(upper.floorCells(), shell.floorCells(), mode);
            assertEquals(VOID, shell.openAirCells(), mode);
            assertTrue(shell.wallCells().intersection(ring).isEmpty(), mode);
            assertTrue(ring.intersection(shell.floorCells()).equals(ring), mode);

            int upperLocalY = upper.floorY() - ground.floor().floorY();
            List<BlockIntent> intents = assembly.plan().localIntents();
            MaterialPalette palette = MaterialResolver.resolve(style, SEED);
            String fenceId = palette.fence().id();
            CellSet fenceCells = CellSet.builder().build();
            int fences = 0;
            for (BlockIntent intent : intents) {
                int x = intent.pos().right();
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                assertFalse(intent.pos().y() == upperLocalY && VOID.contains(x, z),
                        mode + ": no slab may cover the template void at " + x + "," + z);
                if (intent.pos().y() == upperLocalY + 1 && intent.state().id().equals(fenceId)) {
                    fences++;
                    fenceCells = fenceCells.union(CellSet.of(new RectInt(x, x + 1, z, z + 1)));
                }
            }

            CellSet rail = RAIL;
            assertEquals(32, rail.size(), mode);
            assertEquals(rail, fenceCells, mode + ": the nine-grid draws the complete inner rail ring");
            assertEquals(32, fences, mode);
            Orientation orientation = Orientation.of(Direction.NORTH);
            for (BlockIntent intent : intents) {
                if (intent.pos().y() != upperLocalY + 1 || !intent.state().id().equals(fenceId)) {
                    continue;
                }
                int x = intent.pos().right();
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                assertEquals("false", intent.state().properties().get("waterlogged"), mode);
                for (Side side : Side.values()) {
                    Direction world = orientation.toWorldDirection(Orientation.directionOf(side));
                    assertEquals(rail.contains(x + side.dx(), z + side.dz()) ? "true" : "false",
                            intent.state().properties().get(world.getSerializedName()),
                            mode + ": fence connection at " + x + "," + z + " " + side);
                }
            }

            CellSet walkable = ring.difference(fenceCells);
            assertEquals(HALL_CELLS.difference(RAIL_HALO), walkable, mode);
            assertEquals(88, walkable.size(), mode);
            assertTrue(walkable.isConnected(), mode + ": the two-cell-wide loop is continuous");
        }
    }

    @Test
    void galleryRingAndCompiledRailFollowTheHouseOrientation() {
        StylePack style = ConfigLoader.loadBundledStylePack("plains");
        String fenceId = MaterialResolver.resolve(style, SEED).fence().id();
        CellSet rail = RAIL;
        GenerationContext north = context(style, Direction.NORTH);
        GridPos origin = new GridPos(0, 64, 0);
        for (Direction facing : new Direction[]{
                Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            var assembly = assemble(style, "ALIGNED", facing);
            UpperFloorPlan upper = assembly.upper().orElseThrow();
            RoomPlan gallery = upper.rooms().roomById("upper_living").orElseThrow();
            assertEquals(HALL_CELLS.difference(VOID), gallery.cells(), facing.toString());
            assertEquals(VOID, gallery.openAirCells(), facing.toString());
            List<WorldIntent> compiled = BlockIntentCompiler.compile(
                    assembly.plan(), context(style, facing));
            Orientation orientation = Orientation.of(facing);
            CellSet worldRail = CellSet.builder().build();
            for (WorldIntent intent : compiled) {
                if (intent.state().id().equals(fenceId)
                        && intent.pos().y() == origin.y() + upper.floorY() - north.origin().y() + 1) {
                    worldRail = worldRail.union(CellSet.of(new RectInt(
                            intent.pos().x(), intent.pos().x() + 1,
                            intent.pos().z(), intent.pos().z() + 1)));
                }
            }
            assertEquals(rail.size(), worldRail.size(), facing.toString());
            for (CellSet.Cell cell : rail) {
                GridPos local = new GridPos(cell.x(), upper.floorY(), cell.z());
                GridPos expected = orientation.toWorld(origin, new LocalPos(
                        local.x(), 0, local.z() + HouseBlockPlanner.FORWARD_OFFSET));
                assertTrue(worldRail.contains(expected.x(), expected.z()),
                        facing + ": expected rail at " + expected);
            }
        }
    }

    private static HouseGenerator.HouseAssembly assemble(
            StylePack style, String mode, Direction facing) {
        BuildingConfig config = ConfigLoader.parseBuilding(BUILDING.formatted(mode));
        return HouseGenerator.assemble(context(style, facing), LightEmissionResolver.NONE,
                GenerationRuntime.defaults(), config);
    }

    private static GenerationContext context(StylePack style, Direction facing) {
        return new GenerationContext("reading_hall", "residential", "plains",
                SEED, new GridPos(0, 64, 0), facing, style);
    }
}
