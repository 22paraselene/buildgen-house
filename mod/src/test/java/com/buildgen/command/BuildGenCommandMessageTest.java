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
}
