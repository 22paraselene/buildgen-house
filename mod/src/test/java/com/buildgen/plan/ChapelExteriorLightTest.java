package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.ConfigLoader;
import com.buildgen.style.MaterialResolver;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePackRegistry;
import com.buildgen.style.VanillaMaterialTags;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ChapelExteriorLightTest {
    private static final MaterialSlot STONE_WALL = MaterialSlot.of("STONE_WALL");
    private static final MaterialSlot LANTERN = MaterialSlot.of("LANTERN");
    private static final String CHAPEL_OWNER = "component." + ExteriorWallLightComponent.CHAPEL_ID;

    @Test
    void styleKeepsTheResidentialProfileSeparateFromTheChapelProfile() {
        var style = StylePackRegistry.defaultPack();
        var residential = HouseComponents.find(ExteriorWallLightComponent.ID).orElseThrow();
        var chapel = HouseComponents.find(ExteriorWallLightComponent.CHAPEL_ID).orElseThrow();

        assertEquals(MaterialSlot.FENCE, style.component(residential.id()).actionAt('F').slot());
        assertEquals(STONE_WALL, style.component(chapel.id()).actionAt('F').slot());
        assertEquals(residential.phase(), chapel.phase());
    }

    @Test
    void chapelLanternsHaveAStoneWallBracketAndKeepExteriorClearanceAcrossSeeds() {
        var config = BuildingBlueprintRegistry.configFor("church");
        var style = StylePackRegistry.find(config.styleId()).orElseThrow();
        var runtime = new GenerationRuntime(VanillaMaterialTags.DEFAULT,
                ConfigLoader.loadBundledStateMappings(), ConfigLoader.loadBundledColors());
        Set<Set<LocalPos>> positionsBySeed = new HashSet<>();
        for (long seed : List.of(0L, 1L, 7L, 12L)) {
            var palette = MaterialResolver.resolveStyle(style, runtime.blocks(), seed, config.materialRoles());
            String lanternId = palette.require(LANTERN).id();
            String bracketId = palette.require(STONE_WALL).id();
            var context = new GenerationContext(config.id(), config.category(), style.id(), seed,
                    new GridPos(0, 64, 0), Direction.NORTH, style);
            var house = HouseGenerator.assemble(context,
                    state -> state.id().equals(lanternId) ? 15 : 0, runtime);
            int floorY = house.ground().floor().floorY();
            var cells = ComponentWorld.of(house.plan().localIntents(), floorY);
            var lanterns = cells.values().stream().filter(intent -> CHAPEL_OWNER.equals(intent.owner())
                    && lanternId.equals(intent.state().id())).toList();
            assertFalse(lanterns.isEmpty(), () -> "expected an exterior lantern for seed " + seed
                    + "; configured=" + config.componentIds()
                    + "; owners=" + cells.values().stream().map(BlockIntent::owner).distinct().sorted().toList());
            assertEquals(lanterns.size(), cells.values().stream().filter(intent ->
                    CHAPEL_OWNER.equals(intent.owner()) && bracketId.equals(intent.state().id())).count(),
                    "there must be exactly one bracket per lantern");
            Set<LocalPos> positions = new HashSet<>();
            var doorColumns = cells.doorColumns(floorY, floorY + config.storeyHeight());
            for (var lantern : lanterns) {
                var pos = lantern.pos();
                int x = pos.right();
                int z = pos.forward() - HouseBlockPlanner.FORWARD_OFFSET;
                assertFalse(house.groundShell().structuralCells().contains(x, z));
                assertFalse(house.ground().towers().reserve().contains(x, z));
                for (var door : doorColumns) {
                    assertTrue(Math.max(Math.abs(x - door.x()), Math.abs(z - door.z())) >= 2);
                }
                assertTrue(positions.stream().allMatch(other -> Math.max(
                        Math.abs(x - other.right()), Math.abs(pos.forward() - other.forward())) >= 2));
                positions.add(pos);
                assertEquals("true", lantern.state().properties().get("hanging"));

                var bracket = cells.get(new LocalPos(x, pos.y() + 1, pos.forward()));
                assertNotNull(bracket, "the block immediately above the lantern supports it");
                assertEquals(CHAPEL_OWNER, bracket.owner());
                assertEquals(bracketId, bracket.state().id());
                assertTrue(Direction.Plane.HORIZONTAL.stream().anyMatch(side -> {
                    var mount = cells.get(new LocalPos(x + side.getStepX(),
                            bracket.pos().y(), pos.forward() + side.getStepZ()));
                    return mount != null && !mount.state().equals(BlockSpec.AIR)
                            && (mount.owner().equals("wall") || mount.owner().startsWith("corner.post"));
                }), "the bracket has a built wall beside it");
            }
            positionsBySeed.add(Set.copyOf(positions));
        }
        assertTrue(positionsBySeed.size() > 1, "fixture positions follow generated geometry");
    }
}
