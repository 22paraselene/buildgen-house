package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.config.BuildingConfig;
import com.buildgen.config.ConfigLoader;
import com.buildgen.style.PlainsStyleProfile;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@code village_mobs} house component: opt-in/opt-out
 * config semantics, explicit count override, and invariance of block output.
 */
class VillageMobComponentTest {
    private static final GridPos ORIGIN = new GridPos(0, 64, 0);
    private static final String BASE_CABIN = """
            {
              "id": "mob_test_cabin",
              "category": "residential",
              "style": "plains",
              "content": "house_content",
              "roof": {"kind": "default"},
              "floors": [{"floors": 1, "weight": 100}],
              "rooms": {
                "required": [
                  {
                    "id": "living",
                    "type": "LIVING",
                    "dimensions": [{"width": 8, "depth": 8}]
                  },
                  {"id": "bedroom", "preset": "bedroom"}
                ]
              },
              "components": {
                "doors": {"count": 1}%s
              }
            }
            """;

    private static HousePlan assemble(BuildingConfig config, long seed) {
        GenerationContext ctx = new GenerationContext(config.id(), config.category(), config.styleId(),
                seed, ORIGIN, Direction.NORTH, new PlainsStyleProfile());
        return HouseGenerator.assemble(ctx, LightEmissionResolver.NONE, GenerationRuntime.defaults(), config).plan();
    }

    @Test
    void omittingOrDisablingComponentPlansNoEntitiesAndLeavesBlocksUnchanged() {
        BuildingConfig omitted = ConfigLoader.parseBuilding(BASE_CABIN.formatted(""));
        BuildingConfig disabled = ConfigLoader.parseBuilding(
                BASE_CABIN.formatted(", \"village_mobs\": {\"enabled\": false}"));
        BuildingConfig enabled = ConfigLoader.parseBuilding(
                BASE_CABIN.formatted(", \"village_mobs\": {\"enabled\": true}"));

        HousePlan planOmitted = assemble(omitted, 11L);
        HousePlan planDisabled = assemble(disabled, 11L);
        HousePlan planEnabled = assemble(enabled, 11L);

        assertTrue(planOmitted.localEntities().isEmpty());
        assertTrue(planDisabled.localEntities().isEmpty());
        assertFalse(planEnabled.localEntities().isEmpty());
        assertTrue(planEnabled.localEntities().stream()
                .anyMatch(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER)));

        // Enabling village_mobs must never alter planned block output for the same seed.
        assertEquals(planOmitted.localIntents(), planEnabled.localIntents());
        assertEquals(planDisabled.localIntents(), planEnabled.localIntents());
    }

    @Test
    void explicitCountRuleOverridesVillagerCount() {
        BuildingConfig twoVillagers = ConfigLoader.parseBuilding(
                BASE_CABIN.formatted(", \"village_mobs\": {\"enabled\": true, \"count\": 2}"));
        HousePlan plan = assemble(twoVillagers, 19L);
        long villagers = plan.localEntities().stream()
                .filter(e -> e.entityId().equals(VillageMobComponent.ENTITY_VILLAGER))
                .count();
        assertEquals(2L, villagers);
    }

    @Test
    void registeredInHouseComponentsAndCatalog() {
        assertTrue(HouseComponents.supportedIds().contains(VillageMobComponent.ID));
        assertTrue(com.buildgen.config.ComponentCatalog.supportsComponent(VillageMobComponent.ID));
    }
}
