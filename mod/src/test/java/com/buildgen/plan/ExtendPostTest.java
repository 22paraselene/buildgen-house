package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.*;

import com.buildgen.seed.SeedResolver;
import com.buildgen.style.PlainsStyleProfile;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ExtendPostTest {
    @Test void bundledTemplatesChooseTheirActualSupportSymbols() {
        var style = new PlainsStyleProfile();
        assertTrue(style.roomStructures().get("default").extendDown());
        assertEquals(java.util.Set.of('F'), style.component("support_posts").extendDownTokens());
        assertEquals(java.util.Set.of('#'), style.component("chimney").extendDownTokens());
        assertTrue(style.component("support_posts").extendDown());
        assertTrue(style.component("chimney").extendDown());
        assertFalse(new com.buildgen.config.RoomStructureProfile("plain").extendDown());
    }

    @Test void compilationKeepsFootMetadataOnlyOnTheWinningBlock() {
        var foot = new LocalPos(-1, -1, 2);
        var overwritten = new LocalPos(1, 0, 4);
        var chest = new LocalPos(0, 0, 0);
        var stone = BlockSpec.of("minecraft:stone");
        var loot = "minecraft:chests/village/village_plains_house";
        long seed = 3;
        var style = new PlainsStyleProfile();
        for (var direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            var context = new GenerationContext("house", "residential", "plains", seed,
                    new GridPos(11, 75, -18), direction, style);
            var plan = new HousePlan("residential", "plains", seed, HouseGenerator.GENERATOR_VERSION,
                    Direction.NORTH, 1, List.of(), List.of(
                    new BlockIntent(foot, stone, "foot", 1, false, "", true),
                    new BlockIntent(overwritten, stone, "loser", 1, false, "", true),
                    new BlockIntent(overwritten, BlockSpec.of("minecraft:granite"), "winner", 2),
                    new BlockIntent(chest, BlockSpec.of("minecraft:chest"), "chest", 1, false, loot)));
            var output = BlockIntentCompiler.compile(plan, context);
            var flagged = output.stream().filter(WorldIntent::extendDown).toList();
            assertEquals(1, flagged.size());
            assertEquals(context.orientation().toWorld(context.origin(), foot), flagged.getFirst().pos());
            var container = output.stream().filter(WorldIntent::hasLootTable).findFirst().orElseThrow();
            assertEquals(loot, container.lootTable());
            assertEquals(SeedResolver.lootSeed(seed, container.pos().x(), container.pos().y(), container.pos().z()),
                    container.lootSeed());
        }
    }
}
