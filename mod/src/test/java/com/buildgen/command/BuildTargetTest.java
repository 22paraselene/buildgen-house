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
import com.buildgen.config.ConfigLoader;
import java.util.HashSet;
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
        var discovered = new HashSet<String>();
        for (var config : ConfigLoader.loadBundledBuildings()) {
            assertTrue(discovered.add(config.id()), "duplicate building " + config.id());
            BuildTarget target = BuildTarget.resolve(config.id());
            assertEquals(config.id(), target.blueprintId());
            assertEquals(config.category(), target.categoryId(), config.id());
            assertEquals(config.styleId(), target.styleId(), config.id());
            assertTrue(StyleRegistry.ids().contains(target.styleId()), config.id());
        }
        assertFalse(discovered.isEmpty());
        assertEquals(discovered, BuildingBlueprintRegistry.blueprintIds());
    }

    @Test
    void unknownBuildingsAndStylesListTheAvailableIds() {
        IllegalArgumentException building = assertThrows(IllegalArgumentException.class,
                () -> BuildTarget.resolve("!unknown-building!"));
        assertTrue(building.getMessage().contains("未知建筑"), building.getMessage());
        assertTrue(building.getMessage().endsWith(String.join(", ", BuildingBlueprintRegistry.blueprintIds())),
                building.getMessage());

        IllegalArgumentException style = assertThrows(IllegalArgumentException.class,
                () -> BuildTarget.resolve("house", "!unknown-style!"));
        assertTrue(style.getMessage().contains("未知风格"), style.getMessage());
        assertTrue(style.getMessage().endsWith(String.join(", ", StyleRegistry.ids())), style.getMessage());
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
