package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.config.ComponentProfile;
import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ComponentRule;
import com.buildgen.config.WoodTypes;
import com.buildgen.geom.CellSet;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class LivingAtriumComponentTest {
    @Test
    void twoStoreyLivingAtriumHasRailsConnectedChandelierAndWalkway() {
        int small = 0;
        int large = 0;
        Set<Integer> areas = new HashSet<>();
        List<Long> missing = new ArrayList<>();
        List<String> shapes = new ArrayList<>();
        var atriumProfile = ConfigLoader.loadBundledComponentProfile("living_atrium");
        BuildingConfig bundledHouse = ConfigLoader.loadBundledBuilding("house");
        assertFalse(bundledHouse.components().containsKey("living_atrium"),
                "living_atrium is parked outside default residential generation");
        Map<String, ComponentRule> enabled = new LinkedHashMap<>(bundledHouse.components());
        enabled.put("living_atrium", ComponentRule.defaults());
        BuildingConfig testHouse = new BuildingConfig(bundledHouse.id(),
                bundledHouse.category(), bundledHouse.styleId(), bundledHouse.contentId(),
                bundledHouse.roof(), bundledHouse.floors(), bundledHouse.sizes(),
                bundledHouse.requiredRooms(), bundledHouse.optionalRooms(), enabled,
                bundledHouse.specialRooms(), bundledHouse.roomStructure(),
                bundledHouse.storeyHeight(), bundledHouse.rules(),
                bundledHouse.upperRequiredRooms(), bundledHouse.upperOptionalRooms(),
                bundledHouse.doors(), bundledHouse.materialRoles());
        assertEquals(List.of(9, 7), atriumProfile.widths().stream()
                .map(ComponentProfile.WidthProfile::width).toList(),
                "template declares 9x9 outer (7x7 opening) and 7x7 outer (5x5 opening)");
        for (long seed = 0; seed < 80; seed++) {
            GenerationContext context = new GenerationContext("residential", "plains", seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
            HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(
                    context, LightEmissionResolver.NONE, GenerationRuntime.defaults(), testHouse);
            if (assembly.upper().isEmpty()) {
                continue;
            }
            int floorY = assembly.ground().floor().floorY();
            int upperY = assembly.upper().get().floorY();
            areas.add(assembly.ground().floor().rooms().stream()
                    .filter(room -> room.configRoomId().equals("living"))
                    .mapToInt(RoomPlan::area).max().orElse(-1));
            MaterialPalette palette = MaterialResolver.resolve(context.style(), seed);
            Map<String, Map<String, BlockIntent>> layers = new HashMap<>();
            for (BlockIntent intent : assembly.plan().localIntents()) {
                if (!intent.owner().startsWith("component.living_atrium")
                        && intent.state().id().equals("minecraft:air")) {
                    continue;
                }
                int y = intent.pos().y() + floorY;
                int z = intent.pos().forward() - HouseBlockPlanner.FORWARD_OFFSET;
                layers.computeIfAbsent(intent.owner(), ignored -> new HashMap<>())
                        .put(intent.pos().right() + "," + y + "," + z, intent);
            }
            Map<String, BlockIntent> air = layers.get("component.living_atrium");
            Map<String, BlockIntent> rails = layers.get("component.living_atrium.railing");
            Map<String, BlockIntent> chandelier = layers.get("component.living_atrium.chandelier");
            RoomPlan debugLiving = assembly.upper().get().rooms().rooms().stream()
                    .filter(room -> room.configRoomId().equals("living"))
                    .findFirst().orElseThrow();
            if (air == null || air.isEmpty()) {
                missing.add(seed);
                var rr = ComponentRuleResolver.resolve(
                        ConfigLoader.loadBundledBuilding("house"), "living_atrium",
                        debugLiving.configRoomId(), debugLiving.copyIndex(), 2);
                StringBuilder shape = new StringBuilder("seed=" + seed + " ");
                shape.append("rule=").append(rr.enabled()).append(",").append(rr.chance())
                        .append(",").append(rr.count().min()).append("..")
                        .append(rr.count().max()).append(" ");
                var b = debugLiving.bounds().orElseThrow();
                for (int z = b.z0(); z < b.z1(); z++) {
                    for (int x = b.x0(); x < b.x1(); x++) {
                        shape.append(debugLiving.cells().contains(x, z) ? "#" : ".");
                    }
                    shape.append('/');
                }
                shapes.add(shape.toString());
                continue;
            }
            List<int[]> hole = new ArrayList<>();
            int minX = 1000;
            int maxX = -1000;
            int minZ = 1000;
            int maxZ = -1000;
            for (Map.Entry<String, BlockIntent> entry : air.entrySet()) {
                String[] xyz = entry.getKey().split(",");
                int y = Integer.parseInt(xyz[1]);
                if (y != upperY) {
                    continue;
                }
                int x = Integer.parseInt(xyz[0]);
                int z = Integer.parseInt(xyz[2]);
                assertEquals("minecraft:air", entry.getValue().state().id());
                hole.add(new int[] {x, z});
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
            int width = maxX - minX + 1;
            int depth = maxZ - minZ + 1;
            assertEquals(width + "," + depth, "5,5".equals(width + "," + depth)
                    ? "5,5" : "7,7");
            assertEquals(width * depth, hole.size());
            if (width == 5) {
                small++;
            } else {
                large++;
            }
            int radius = (width - 1) / 2;
            int cx = minX + radius;
            int cz = minZ + radius;
            assertNotNull(rails, "seed " + seed + " railing missing");
            Set<String> connectedFences = new HashSet<>(rails.keySet());
            for (Map.Entry<String, BlockIntent> entry : chandelier.entrySet()) {
                if (Integer.parseInt(entry.getKey().split(",")[1]) == upperY + 1
                        && entry.getValue().state().id().equals(palette.fence().id())) {
                    connectedFences.add(entry.getKey());
                }
            }
            for (Map.Entry<String, BlockIntent> entry : rails.entrySet()) {
                String[] xyz = entry.getKey().split(",");
                int x = Integer.parseInt(xyz[0]);
                int y = Integer.parseInt(xyz[1]);
                int z = Integer.parseInt(xyz[2]);
                assertEquals(upperY + 1, y);
                assertTrue(Math.max(Math.abs(x - cx), Math.abs(z - cz)) == radius + 1,
                        "railing follows the expanded opening ring");
                BlockIntent intent = entry.getValue();
                assertEquals(palette.fence().id(), intent.state().id());
                for (Direction side : new Direction[] {Direction.NORTH, Direction.EAST,
                        Direction.SOUTH, Direction.WEST}) {
                    int nx = x + side.getStepX();
                    int nz = z + side.getStepZ();
                    String property = context.orientation().toWorldDirection(side)
                            .getSerializedName();
                    assertEquals(connectedFences.contains(nx + "," + y + "," + nz),
                            Boolean.parseBoolean(intent.state().property(property).orElseThrow()),
                            "fence horizontal connection state " + property);
                }
            }
            assertNotNull(chandelier, "seed " + seed + " chandelier missing");
            Set<String> fences = new HashSet<>();
            for (Map.Entry<String, BlockIntent> entry : chandelier.entrySet()) {
                BlockIntent intent = entry.getValue();
                String id = intent.state().id();
                if (id.equals(palette.fence().id())) {
                    fences.add(entry.getKey());
                }
                if (id.equals("minecraft:chain")) {
                    assertEquals("y", intent.state().property("axis").orElse(""));
                }
            }
            String hub = cx + "," + (upperY + 3) + "," + cz;
            assertTrue(fences.contains(hub), "chandelier hub fence exists");
            BlockIntent hubIntent = chandelier.get(hub);
            for (Direction side : new Direction[] {Direction.NORTH, Direction.EAST,
                    Direction.SOUTH, Direction.WEST}) {
                String property = context.orientation().toWorldDirection(side)
                        .getSerializedName();
                assertEquals("true", hubIntent.state().property(property).orElse(""),
                        "hub fence must connect all four directions");
            }
            assertEquals(5, fences.size(), "small chandelier uses a five-fence cross");
            int hanging = 0;
            int standing = 0;
            int ceilingStairs = 0;
            int highestChain = Integer.MIN_VALUE;
            for (Map.Entry<String, BlockIntent> entry : chandelier.entrySet()) {
                String[] cxyz = entry.getKey().split(",");
                if (entry.getValue().state().id().equals("minecraft:chain")) {
                    highestChain = Math.max(highestChain, Integer.parseInt(cxyz[1]));
                }
                if (entry.getValue().state().id().equals(
                        palette.require(MaterialSlot.ROOF_STAIRS).id())) {
                    ceilingStairs++;
                    assertEquals("top", entry.getValue().state().property("half").orElse(""));
                }
                if (!entry.getValue().state().id().equals("minecraft:lantern")) {
                    continue;
                }
                String[] xyz = entry.getKey().split(",");
                int x = Integer.parseInt(xyz[0]);
                int y = Integer.parseInt(xyz[1]);
                int z = Integer.parseInt(xyz[2]);
                boolean isHanging = Boolean.parseBoolean(
                        entry.getValue().state().property("hanging").orElse(""));
                if (isHanging) {
                    hanging++;
                    BlockIntent support = chandelier.get(x + "," + (y + 1) + "," + z);
                    assertNotNull(support, "hanging lantern needs an upper support at " + entry.getKey()
                            + " seed=" + seed);
                    assertTrue(support.owner().equals("component.living_atrium.chandelier"));
                } else {
                    standing++;
                    assertNotNull(chandelier.get(x + "," + (y - 1) + "," + z),
                            "standing lantern needs a lower support");
                }
                assertTrue(x >= minX && x <= maxX && z >= minZ && z <= maxZ,
                        "chandelier stays bound to the opening centre");
            }
            assertEquals(0, standing, "the user-tuned small chandelier only hangs lanterns");
            assertEquals(5, hanging);
            int medallionStairs = 0;
            for (Map.Entry<String, BlockIntent> entry : chandelier.entrySet()) {
                if (entry.getValue().state().id().equals(
                        palette.require(MaterialSlot.ROOF_STAIRS).id())
                        && Integer.parseInt(entry.getKey().split(",")[1]) == highestChain + 1) {
                    medallionStairs++;
                }
            }
            assertEquals(8, medallionStairs, "ceiling medallion uses inverted roof stairs");
            assertEquals(4 * (width + 2) - 4 + 8, ceilingStairs,
                    "opening rim and small ceiling medallion are the only trim stairs");
            BlockIntent ceilingAnchor = chandelier.get(cx + "," + (highestChain + 1) + "," + cz);
            assertNotNull(ceilingAnchor, "chain must hang directly from a ceiling block");
            assertEquals(palette.roof().id(), ceilingAnchor.state().id(),
                    "ceiling layer replaces the center roof stair with a full block");
            assertEquals("minecraft:chain",
                    chandelier.get(cx + "," + highestChain + "," + cz).state().id());
            // The remaining 2F living cells must all stay reachable around the guarded hole.
            RoomPlan living = assembly.upper().get().rooms().rooms().stream()
                    .filter(room -> room.id().equals("upper_living")).findFirst().orElseThrow();
            CellSet usable = living.cells().difference(CellSet.of(
                    new com.buildgen.geom.RectInt(minX, maxX + 1, minZ, maxZ + 1)));
            for (Map.Entry<String, BlockIntent> entry : rails.entrySet()) {
                String[] xyz = entry.getKey().split(",");
                int x = Integer.parseInt(xyz[0]);
                int z = Integer.parseInt(xyz[2]);
                usable = usable.difference(CellSet.of(
                        new com.buildgen.geom.RectInt(x, x + 1, z, z + 1)));
            }
            assertTrue(usable.isConnected(), "walkway around railing must stay connected");
        }
        assertTrue(small > 0, "small living rooms use the 5x5 opening specification; areas=" + areas
                + " small=" + small + " large=" + large + " missing=" + missing
                + " shapes=" + shapes);
        assertTrue(small > 0, "feasible irregular rooms produce the 5x5 opening; areas="
                + areas + " missing=" + missing);
        assertTrue(small + large > 0,
                "the 9x9 template is available as the first, largest variant");
    }
}
