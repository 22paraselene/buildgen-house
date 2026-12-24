package com.buildgen.plan;

import com.buildgen.config.BuildingRules;
import com.buildgen.config.ConfigException;
import com.buildgen.config.ConfigLoader;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShackWorkDoorTest {
    @Test
    void rulesOptInIndependentlyOfShackPresence() {
        var house = BuildingBlueprintRegistry.configFor("house");
        var smith = BuildingBlueprintRegistry.configFor("blacksmith");
        assertEquals(BuildingRules.ShackMode.ADAPTIVE, house.rules().shackMode());
        assertFalse(house.rules().workDoor());
        assertEquals(BuildingRules.ShackMode.CORE, smith.rules().shackMode());
        assertTrue(smith.rules().workDoor());
        var json = """
                {"id":"sample","category":"residential","style":"plains","content":"house_content",
                 "roof":{"kind":"default"},"floors":[{"floors":1,"weight":100}],
                 "rooms":{"required":[{"id":"living","type":"LIVING","dimensions":[{"width":9,"depth":9}]}]},
                 "rules":{"shack":{"mode":"CORE","workDoor":false}},"components":{}}
                """;
        assertFalse(AnnexPlanner.coreShackSelected(ConfigLoader.parseBuilding(json), 4L));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(json.replace("CORE", "oops")));
        assertThrows(ConfigException.class, () -> ConfigLoader.parseBuilding(json.replace("workDoor", "typo")));
    }

    @Test
    void disablingWorkDoorPreservesTheSelectedSiteAndFurniture() throws java.io.IOException {
        var config = BuildingBlueprintRegistry.configFor("blacksmith");
        String json;
        try (var input = getClass().getResourceAsStream("/buildgen/configs/building/blacksmith/blacksmith.json")) {
            json = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        root.getAsJsonObject("rules").getAsJsonObject("shack").addProperty("workDoor", false);
        var disabled = ConfigLoader.parseBuilding(root.toString());
        var context = new GenerationContext(config.id(), config.category(), config.styleId(), 4L,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
        var on = HouseGenerator.assemble(context);
        var off = HouseGenerator.assemble(context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), disabled);
        var withDoor = on.ground().floor().annexPlans().getFirst();
        var without = off.ground().floor().annexPlans().getFirst();
        assertTrue(withDoor.workDoor().isPresent());
        assertTrue(without.workDoor().isEmpty());
        assertEquals(withDoor.shack(), without.shack());
        assertEquals(on.doors(), off.doors());
        assertTrue(off.plan().localIntents().stream().noneMatch(i -> i.owner().equals("door.shack_work")));
        var site = new ShackFurniturePacker.Site(off.ground(), off.groundShell(), off.upper(),
                off.ground().floor().floorY(), true);
        var world = ComponentWorld.of(off.plan().localIntents(), site.floorY());
        assertTrue(AnnexPlanner.workDoor(site, world, without.shack(), without.shack().floor(),
                DoorVariantPlanner.Catalog.DEFAULT).isEmpty(), "no free exterior landing: omit only the door");
    }

    @Test
    void actualLeavesUseRoomTemplatesAndBothApproachesStayClear() {
        var config = BuildingBlueprintRegistry.configFor("blacksmith");
        Set<Integer> widths = new HashSet<>();
        Set<Integer> storeys = new HashSet<>();
        for (int seed = 0; seed < 16; seed++) {
            var ctx = new GenerationContext(config.id(), config.category(), config.styleId(), seed,
                    new GridPos(13, 71, -8), Direction.from2DDataValue(seed % 4), new PlainsStyleProfile());
            var house = HouseGenerator.assemble(ctx);
            var annex = house.ground().floor().annexPlans().getFirst();
            var compiled = BlockIntentCompiler.compile(house.plan(), ctx);
            var blocks = new java.util.HashMap<GridPos, WorldIntent>();
            for (var block : compiled) blocks.put(block.pos(), block);
            var count = compiled.stream().filter(w -> w.owner().equals("door.shack_work")
                    && w.state().property("hinge").isPresent()).count();
            if (annex.workDoor().isEmpty()) {
                assertEquals(0, count);
                continue;
            }
            var door = annex.workDoor().get();
            assertEquals(DoorKind.ROOM, door.layout().profile().use());
            assertEquals(2L * door.layout().leaves().size(), count);
            widths.add(door.layout().leaves().size());
            storeys.add(house.plan().floors());
            int dx = door.facing().getStepX(), dz = door.facing().getStepZ();
            var clear = CellSet.builder();
            var inside = house.ground().floor().floorCells();
            for (var c : inside.union(annex.shack().floor())) {
                boolean free = true;
                for (int h = 1; h <= 2; h++) {
                    var p = ctx.orientation().toWorld(ctx.origin(), new LocalPos(c.x(), h, c.z() + HouseBlockPlanner.FORWARD_OFFSET));
                    var block = blocks.get(p);
                    if (block != null && !block.state().id().equals("minecraft:air")) free = false;
                }
                if (free) clear.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
            }
            var walk = clear.build();
            var entrance = house.ground().entranceAnchor();
            var indoor = RoomInteriorSupport.flood4(walk.intersection(inside),
                    java.util.List.of(new CellSet.Cell(entrance.x(), entrance.z())));
            var work = RoomInteriorSupport.flood4(walk.intersection(annex.shack().floor()), annex.shack().clearances());
            for (var leaf : door.layout().leaves()) {
                int x = leaf.cell().x(), z = leaf.cell().z();
                assertTrue(door.room().cells().contains(x - dx, z - dz));
                assertTrue(annex.shack().floor().contains(x + dx, z + dz));
                assertFalse(annex.shack().reserved().contains(x + dx, z + dz));
                assertTrue(indoor.contains(CellSet.columnKey(x - dx, z - dz)), "interior path seed=" + seed);
                assertTrue(work.contains(CellSet.columnKey(x + dx, z + dz)), "work path seed=" + seed);
                for (int h = 1; h <= 2; h++) {
                    var pos = ctx.orientation().toWorld(ctx.origin(), new LocalPos(x, h, z + HouseBlockPlanner.FORWARD_OFFSET));
                    var block = blocks.get(pos);
                    assertEquals("door.shack_work", block.owner());
                    assertEquals(h == 1 ? "lower" : "upper", block.state().property("half").orElseThrow());
                    assertEquals(ctx.orientation().toWorldDirection(door.facing()).getName(),
                            block.state().property("facing").orElseThrow());
                    assertEquals(leaf.rightHinge() ? "right" : "left", block.state().property("hinge").orElseThrow());
                    for (int side : new int[]{-1, 1}) {
                        var spot = ctx.orientation().toWorld(ctx.origin(), new LocalPos(x + side * dx, h,
                                z + side * dz + HouseBlockPlanner.FORWARD_OFFSET));
                        assertEquals("minecraft:air", blocks.get(spot).state().id());
                    }
                }
            }
        }
        assertEquals(Set.of(1, 2), widths);
        assertEquals(Set.of(1, 2), storeys);
    }
}
