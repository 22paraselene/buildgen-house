package com.buildgen.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.HousePlan;
import com.buildgen.style.PlainsStyleProfile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The success feedback must expose the resolved seed so a random build is reproducible. */
class BuildGenCommandMessageTest {
    private static final Pattern SUCCESS = Pattern.compile(
            "^已生成 (\\S+)（(\\S+)/(\\S+)），种子=(-?\\d+)，方块=(\\d+)，"
                    + "原点=(-?\\d+),(-?\\d+),(-?\\d+)，层数=(\\d+)(（.*）)?$");

    @Test
    void successMessageExposesBuildingSeedBlocksOriginAndFloors() {
        HousePlan plan = HouseGenerator.generate(new GenerationContext(
                "residential", "plains", 4L, new GridPos(10, 64, 10), Direction.NORTH,
                new PlainsStyleProfile()));
        assertEquals(2, plan.floors());

        String message = BuildGenCommand.successMessage(
                "house", "residential", "plains", 4L, 1234, new GridPos(10, 64, 10), plan);
        Matcher matcher = SUCCESS.matcher(message);
        assertTrue(matcher.matches(), "feedback must stay parseable: " + message);
        assertEquals("house", matcher.group(1));
        assertEquals("residential", matcher.group(2));
        assertEquals("plains", matcher.group(3));
        assertEquals("4", matcher.group(4));
        assertEquals("1234", matcher.group(5));
        assertEquals("10", matcher.group(6));
        assertEquals("64", matcher.group(7));
        assertEquals("10", matcher.group(8));
        assertEquals("2", matcher.group(9));
        assertEquals(-1, message.indexOf("（三层"), "no notes for a two-storey target");
    }

    @Test
    void multiStoreySuccessHasNoDowngradeNote() {
        HousePlan plan = HouseGenerator.generate(new GenerationContext(
                "residential", "plains", 11L, new GridPos(0, 64, 0), Direction.NORTH,
                new PlainsStyleProfile()));
        assertEquals(2, plan.floors());
        String message = BuildGenCommand.successMessage(
                "house", "residential", "plains", 11L, plan.localIntents().size(),
                new GridPos(0, 64, 0), plan);
        assertTrue(message.contains("层数=2"), message);
        assertFalse(message.contains("尚未实现"), message);
        assertFalse(message.contains("未能生成"), message);
    }

    /** The floor replaces the terrain surface block, not the air row at the player's feet. */
    @Test
    void originIsTheSurfaceBlockUnderThePlayer() {
        assertEquals(new GridPos(12, 69, -4), BuildGenCommand.originFor(new BlockPos(12, 70, -4)));
        assertEquals(new GridPos(0, 63, 0), BuildGenCommand.originFor(new BlockPos(0, 64, 0)));
    }

    @Test
    void successMessageWithEntitiesRemainsParseable() {
        HousePlan plan = HouseGenerator.generate(new GenerationContext(
                "residential", "plains", 4L, new GridPos(10, 64, 10), Direction.NORTH,
                new PlainsStyleProfile()));
        String message = BuildGenCommand.successMessage(
                "house", "residential", "plains", 4L, 1234, new GridPos(10, 64, 10), plan, 2);
        assertTrue(SUCCESS.matcher(message).matches(), "feedback with mobs must stay parseable: " + message);
        assertTrue(message.contains("生物=2"), message);
    }

    @Test
    void commandDispatcherParsesBlockOnlyAndMobSpawningModes() {
        var dispatcher = new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();
        BuildGenCommand.register(dispatcher);
        var source = new net.minecraft.commands.CommandSourceStack(
                net.minecraft.commands.CommandSource.NULL,
                net.minecraft.world.phys.Vec3.ZERO,
                net.minecraft.world.phys.Vec2.ZERO,
                null,
                2,
                "test",
                net.minecraft.network.chat.Component.literal("test"),
                null,
                null);
        for (String command : java.util.List.of(
                "buildgen generate small_house",
                "buildgen generate small_house true",
                "buildgen generate small_house false",
                "buildgen generate small_house 42",
                "buildgen generate small_house 42 true",
                "buildgen generate small_house 42 false",
                "buildgen generate small_house plains",
                "buildgen generate small_house plains true",
                "buildgen generate small_house plains false",
                "buildgen generate small_house plains 42",
                "buildgen generate small_house plains 42 true",
                "buildgen generate small_house plains 42 false")) {
            var parse = dispatcher.parse(command, source);
            assertTrue(parse.getExceptions().isEmpty(), () -> command + ": " + parse.getExceptions());
            assertTrue(parse.getContext().getCommand() != null, () -> "no executable command for: " + command);
        }

        // Omitting style with a numeric seed resolves style=null and seed=<number>.
        var numSeed = BuildGenCommand.resolveStyleAndSeed("42", java.util.OptionalLong.empty());
        assertEquals(null, numSeed.styleId());
        assertEquals(java.util.OptionalLong.of(42L), numSeed.seed());

        var negSeed = BuildGenCommand.resolveStyleAndSeed("-99", java.util.OptionalLong.empty());
        assertEquals(null, negSeed.styleId());
        assertEquals(java.util.OptionalLong.of(-99L), negSeed.seed());

        var knownStyle = BuildGenCommand.resolveStyleAndSeed("plains", java.util.OptionalLong.empty());
        assertEquals("plains", knownStyle.styleId());
        assertEquals(java.util.OptionalLong.empty(), knownStyle.seed());

        var unknownStyle = BuildGenCommand.resolveStyleAndSeed("desert_missing", java.util.OptionalLong.empty());
        assertEquals("desert_missing", unknownStyle.styleId());
        assertEquals(java.util.OptionalLong.empty(), unknownStyle.seed());

        // Tab completion filters by prefix.
        var buildingSuggestions = dispatcher.getCompletionSuggestions(
                dispatcher.parse("buildgen generate small_", source)).join().getList();
        assertFalse(buildingSuggestions.isEmpty());
        assertTrue(buildingSuggestions.stream().allMatch(s -> s.getText().startsWith("small_")),
                () -> "unexpected suggestions: " + buildingSuggestions);
    }
}
