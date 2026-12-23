package com.buildgen.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.style.PlainsStyleProfile;
import com.buildgen.style.StyleRegistry;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The command names a building config; style is an optional material override. */
class BuildTargetTest {

    @Test
    void aBuildingIdResolvesItsConfigAndDefaultStyle() {
        BuildTarget target = BuildTarget.resolve("house");
        assertEquals("house", target.blueprintId());
        assertEquals("residential", target.categoryId());
        assertEquals("plains", target.styleId());
        assertTrue(target.style() instanceof PlainsStyleProfile);
        assertTrue(BuildingBlueprintRegistry.blueprintIds().contains("house"));
    }

    @Test
    void anExplicitStyleOverridesTheDefaultMaterialPackage() {
        BuildTarget target = BuildTarget.resolve("house", "plains");
        assertEquals("plains", target.styleId());
        assertEquals("house", target.blueprintId());
    }

    @Test
    void completionRegistriesIncludeAllBuildingsAndStyles() {
        assertEquals(Set.of("house", "residence", "blacksmith"),
                BuildingBlueprintRegistry.blueprintIds());
        assertTrue(StyleRegistry.ids().contains("plains"));
        for (String id : BuildingBlueprintRegistry.blueprintIds()) {
            assertEquals(id, BuildTarget.resolve(id).blueprintId());
            assertEquals("plains", BuildTarget.resolve(id).styleId());
        }
    }

    @Test
    void unknownBuildingsAndStylesListTheAvailableIds() {
        IllegalArgumentException building = assertThrows(IllegalArgumentException.class,
                () -> BuildTarget.resolve("smithy"));
        assertTrue(building.getMessage().contains("未知建筑"), building.getMessage());
        assertTrue(building.getMessage().contains("house"), building.getMessage());
        assertTrue(building.getMessage().contains("residence"), building.getMessage());
        assertTrue(building.getMessage().contains("blacksmith"), building.getMessage());

        IllegalArgumentException style = assertThrows(IllegalArgumentException.class,
                () -> BuildTarget.resolve("house", "desert"));
        assertTrue(style.getMessage().contains("未知风格"), style.getMessage());
        assertTrue(style.getMessage().contains("plains"), style.getMessage());
    }

    @Test
    void theContextCarriesTheBlueprintIdAndStillSupportsTheCategoryConstructor() {
        BuildTarget target = BuildTarget.resolve("house");
        GenerationContext explicit = new GenerationContext(
                target.blueprintId(), target.categoryId(), target.styleId(), 0L,
                new GridPos(0, 64, 0), Direction.NORTH, target.style());
        assertEquals("house", explicit.blueprintId());
        assertFalse(HouseGenerator.generate(explicit).localIntents().isEmpty());

        GenerationContext byCategory = new GenerationContext(
                "residential", "plains", 0L, new GridPos(0, 64, 0), Direction.NORTH,
                new PlainsStyleProfile());
        assertEquals("house", byCategory.blueprintId(),
                "the compatibility constructor selects the category's default blueprint");
    }
}
