package com.buildgen.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.style.PlainsStyleProfile;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Log glyphs in generated houses keep their frame-local semantics in world
 * states: {@code ●} is always a Y-axis log, horizontal {@code ━/┃} stay on X/Z
 * (rotated by the placement frame), and each glyph reads the material slot of
 * its profile's glyphSlots.LOG:
 *
 * <ul>
 *   <li>support_posts / stair_rooms → CORNER_POST (spruce_log, axis=y);</li>
 *   <li>door lintels → STRIPPEDA (stripped_birch_log, axis x/z);</li>
 *   <li>room structure ceiling.beam / corner.post → CORNER_POST
 *       (spruce_log, axis x/z/y);</li>
 *   <li>attic_ladder ● → STRIPPEDA (stripped_birch_log, axis=y), while its
 *       explicit ━ token remains a horizontal CORNER_POST log.</li>
 * </ul>
 */
class LogGlyphGenerationTest {
    @Test
    void generatedHousesWriteLogGlyphStatesForComponentsDoorsAndRoomStructure() {
        int totalSupportY = 0;
        int totalStairY = 0;
        int totalAtticY = 0;
        int totalAtticSide = 0;
        int totalCornerSide = 0;
        boolean sawSupport = false;
        boolean sawStair = false;

        // Seeds 0..6 cover one-storey and two-storey houses, straight and spiral
        // stair rooms, support posts, and attic ladders with and without dormers.
        for (long seed = 0; seed <= 6; seed++) {
            String label = "seed=" + seed;
            GenerationContext context = new GenerationContext("residential", "plains", seed,
                    new GridPos(0, 64, 0), Direction.NORTH, new PlainsStyleProfile());
            Map<String, WorldIntent> world = new LinkedHashMap<>();
            for (WorldIntent in : BlockIntentCompiler.compile(
                    HouseGenerator.assemble(context, LightEmissionResolver.NONE,
                            GenerationRuntime.defaults()).plan(), context)) {
                world.put(in.pos().x() + "," + in.pos().y() + "," + in.pos().z(), in);
            }

            int doorLintels = 0;
            int entryLintels = 0;
            int roomLintels = 0;
            int ceilingBeams = 0;
            int cornerY = 0;
            int cornerSide = 0;
            int supportY = 0;
            int stairY = 0;
            int atticY = 0;
            int atticSide = 0;
            boolean hasAttic = false;
            boolean hasSupport = false;

            for (WorldIntent in : world.values()) {
                String owner = in.owner();
                String id = in.state().id();
                String axis = in.state().property("axis").orElse(null);

                if (owner.startsWith("door.")) {
                    if (id.equals("minecraft:stripped_birch_log")) {
                        assertTrue("x".equals(axis) || "z".equals(axis),
                                label + " door lintel " + owner + " at " + in.pos()
                                        + " must be a horizontal log (x/z), axis=" + axis);
                        doorLintels++;
                        if (owner.equals("door.entry")) {
                            entryLintels++;
                        } else if (owner.equals("door.room")) {
                            roomLintels++;
                        }
                    }
                    continue;
                }
                if (owner.equals("component.support_posts")) {
                    hasSupport = true;
                    if (id.equals("minecraft:spruce_log")) {
                        assertEquals("y", axis, label + " support_posts ● log at " + in.pos());
                        supportY++;
                    }
                } else if (owner.equals("component.stair_rooms")) {
                    if (id.equals("minecraft:spruce_log")) {
                        assertEquals("y", axis, label + " stair_rooms ● log at " + in.pos());
                        stairY++;
                    }
                } else if (owner.equals("component.attic_ladder")) {
                    hasAttic = true;
                    if (id.equals("minecraft:stripped_birch_log")) {
                        assertEquals("y", axis,
                                label + " attic_ladder ● post at " + in.pos()
                                        + " must be a Y-axis stripped log");
                        atticY++;
                    } else if (id.equals("minecraft:spruce_log")) {
                        assertTrue("x".equals(axis) || "z".equals(axis),
                                label + " attic_ladder explicit ━ trim at " + in.pos()
                                        + " must be a horizontal spruce log, axis=" + axis);
                        atticSide++;
                    }
                } else if (owner.equals("ceiling.beam")) {
                    if (id.equals("minecraft:spruce_log")) {
                        assertTrue("x".equals(axis) || "z".equals(axis),
                                label + " ceiling.beam at " + in.pos()
                                        + " must be horizontal (x/z), axis=" + axis);
                        ceilingBeams++;
                    }
                } else if (owner.equals("corner.post") || owner.equals("corner.post.upper")) {
                    if (id.equals("minecraft:spruce_log")) {
                        // A corner.post without axis is HouseBlockPlanner.addPostColumns'
                        // fallback column (palette.cornerPost(), vanilla default axis=y),
                        // not a glyph output. Only the axis-bearing glyph/beam logs are
                        // constrained here.
                        if (axis != null) {
                            assertTrue("x".equals(axis) || "y".equals(axis) || "z".equals(axis),
                                    label + " " + owner + " log has bad axis " + axis);
                            if ("y".equals(axis)) {
                                cornerY++;
                            } else {
                                cornerSide++;
                            }
                        }
                    }
                }
            }

            assertTrue(doorLintels > 0, label + " needs door lintel logs");
            assertTrue(entryLintels > 0, label + " needs entry door lintels");
            assertTrue(roomLintels > 0, label + " needs room door lintels");
            assertTrue(ceilingBeams > 0, label + " needs ceiling.beam X/Z logs");
            assertTrue(cornerY > 0, label + " needs corner.post Y logs");
            if (hasAttic) {
                assertTrue(atticY > 0, label + " has component.attic_ladder and needs ● Y logs");
            }
            if (hasSupport) {
                sawSupport = true;
                assertTrue(supportY > 0,
                        label + " has component.support_posts and needs ● Y logs");
            }
            totalSupportY += supportY;
            totalStairY += stairY;
            totalAtticY += atticY;
            totalAtticSide += atticSide;
            totalCornerSide += cornerSide;
            if (stairY > 0) {
                sawStair = true;
            }
        }

        assertTrue(sawSupport, "seeds 0..6 must include a house with support_posts");
        assertTrue(totalSupportY > 0, "support_posts ● must write spruce_log axis=y");
        assertTrue(sawStair, "seeds 0..6 must include a spiral stair_rooms ● table");
        assertTrue(totalStairY > 0, "stair_rooms ● must write spruce_log axis=y");
        assertTrue(totalAtticY > 0, "attic_ladder ● must write stripped_birch_log axis=y");
        assertTrue(totalAtticSide > 0,
                "attic_ladder explicit ━ trim stays a horizontal spruce log");
        assertTrue(totalCornerSide > 0,
                "corner.post ━/┃ rows stay horizontal spruce logs beside the ● posts");
    }
}
