package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.BuildingRules;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class AnnexContentTest {
    private static final Map<String, String> PROFESSION_WORKSTATIONS = Map.of(
            "armorer", "minecraft:blast_furnace",
            "toolsmith", "minecraft:smithing_table",
            "weaponsmith", "minecraft:grindstone");
    private static final Map<String, String> PROFESSION_FIXTURES = Map.of(
            "armorer", "armor_workbench",
            "toolsmith", "repair_tool_bench",
            "weaponsmith", "repair_blade_bench");

    private static GenerationContext context(BuildingConfig config, long seed) {
        return new GenerationContext(config.id(), config.category(), config.styleId(), seed,
                new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
    }

    @Test
    void compactSmithiesKeepTheirOwnFurnitureAndExteriorDoor() {
        for (String id : PROFESSION_WORKSTATIONS.keySet()) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(id);
            for (long seed = 0; seed < 16; seed++) {
                String label = id + " seed=" + seed;
                HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(config, seed));
                assertEquals(1, assembly.ground().floor().annexPlans().size(), label + " annex count");
                AnnexPlan annex = assembly.ground().floor().annexPlans().getFirst();
                assertEquals(BuildingRules.ShackSize.COMPACT, config.rules().shackSize(), label);
                assertTrue(annex.rectangle().width() >= 7 && annex.rectangle().width() <= 11,
                        label + " compact width " + annex.rectangle().width());
                assertTrue(annex.rectangle().height() >= 7 && annex.rectangle().height() <= 11,
                        label + " compact depth " + annex.rectangle().height());
                assertEquals("smithy", annex.room().roomStructure().profile(), label + " structure");
                assertTrue(annex.exteriorDoor().isPresent(), label + " exterior door");
                Set<String> expected = Set.copyOf(config.rules().shackFurniture());
                Set<String> actual = annex.shack().placements().stream()
                        .map(placement -> placement.piece().id()).collect(Collectors.toSet());
                assertEquals(expected, actual, label + " furniture group; no whole-pack fallback");
                for (String fixture : expected) {
                    assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                                    intent.owner().equals(ShackComponent.FURNITURE_OWNER + fixture)
                                            && !"minecraft:air".equals(intent.state().id())),
                            label + " missing fixture " + fixture);
                }
                String workstationOwner = ShackComponent.FURNITURE_OWNER + PROFESSION_FIXTURES.get(id);
                assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                                intent.owner().equals(workstationOwner)
                                        && intent.state().id().equals(PROFESSION_WORKSTATIONS.get(id))),
                        label + " missing profession workstation");
                assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                                intent.owner().equals("door.smithy_external")
                                        && intent.state().property("half").isPresent()),
                        label + " missing rendered exterior door");
                assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                                intent.owner().equals("component.smithy.structure")),
                        label + " missing smithy walls");
                assertTrue(assembly.plan().localIntents().stream().anyMatch(intent ->
                                intent.owner().equals("component.smithy.roof")),
                        label + " missing smithy roof");
            }
        }
    }

    @Test
    void agriculturalHayDoesNotShareItsColumnWithAnnexWalls() {
        for (String id : List.of("stable", "animal_pen")) {
            BuildingConfig config = BuildingBlueprintRegistry.configFor(id);
            String fixture = id.equals("stable") ? "hay_store" : "hay_bedding";
            String hayOwner = ShackComponent.FURNITURE_OWNER + fixture;
            String structureOwner = "component." + id + ".structure";
            for (long seed = 0; seed < 16; seed++) {
                String label = id + " seed=" + seed;
                HouseGenerator.HouseAssembly assembly = HouseGenerator.assemble(context(config, seed));
                List<BlockIntent> hay = assembly.plan().localIntents().stream()
                        .filter(intent -> intent.owner().equals(hayOwner)
                                && intent.state().id().equals("minecraft:hay_block"))
                        .toList();
                assertFalse(hay.isEmpty(), label + " missing hay");
                assertTrue(assembly.plan().localIntents().stream().noneMatch(intent ->
                                intent.owner().equals(hayOwner)
                                        && "minecraft:air".equals(intent.state().id())),
                        label + " NONE margins must not emit AIR");
                for (BlockIntent bale : hay) {
                    assertTrue(assembly.plan().localIntents().stream().noneMatch(other ->
                                    other.owner().equals(structureOwner)
                                            && !"minecraft:air".equals(other.state().id())
                                            && other.pos().right() == bale.pos().right()
                                            && other.pos().forward() == bale.pos().forward()
                                            && other.pos().y() >= bale.pos().y()
                                            && other.pos().y() <= bale.pos().y() + 2),
                            label + " wall or fence occupies hay column at " + bale.pos());
                }
            }
        }
    }
}
