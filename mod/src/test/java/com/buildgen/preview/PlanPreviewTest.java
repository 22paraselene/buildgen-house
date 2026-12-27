package com.buildgen.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.HousePlan;
import com.buildgen.style.PlainsStyleProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Renders fixed plans to PNG for offline geometry review. This test only reads
 * {@code HouseGenerator}, {@code HousePlan} and {@code BlockIntent}; it never
 * places blocks in a level and never touches production roof, room, 2F, window
 * or command logic.
 */
class PlanPreviewTest {
    private static final long[] SEEDS = {0L, 3L, 12L, -8678329067310088068L,
            -3666926356359618212L, 6284605438433549558L,
            -857647304325170318L, 4665667935005930965L};
    private static final Path PREVIEW_ROOT = Path.of("build", "preview");
    private static final Set<String> VIEW_NAMES = Set.of(
            "top.png",
            "front.png",
            "side.png",
            "iso.png",
            "roof-top.png",
            "roof-iso.png",
            "cutaway.png",
            "cutaway-front.png",
            "cutaway-top.png");

    private static GenerationContext context(long seed) {
        return new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0), Direction.NORTH,
                new PlainsStyleProfile());
    }

    @Test
    void rendersNineViewsForFixtureSeeds() throws IOException {
        for (long seed : SEEDS) {
            var input = context(seed);
            HousePlan plan = HouseGenerator.generate(input);
            PlanPreviewRenderer.PreviewResult result =
                    PlanPreviewRenderer.render(plan, input, PREVIEW_ROOT.resolve("seed-" + seed));

            assertEquals(9, result.images().size(), "seed " + seed + " needs nine views");
            assertEquals(seed, result.seed());
            assertTrue(result.nonAir() > 0, "seed " + seed + " needs non-air blocks");
            if (seed == 0L) {
                assertEquals(1, plan.floors(), "seed0 is the fixed single-storey acceptance seed");
                assertFalse(plan.localIntents().stream()
                                .anyMatch(intent -> intent.owner().startsWith("stair")),
                        "a single-storey plan must not contain stair blocks");
                assertTrue(plan.localIntents().stream()
                                .anyMatch(intent -> intent.owner().startsWith("roof")),
                        "the single-storey plan must have top roof coverage");
            }

            Set<String> names = result.images().stream()
                    .map(PlanPreviewRenderer.PreviewImage::name)
                    .collect(Collectors.toSet());
            assertEquals(VIEW_NAMES, names, "seed " + seed + " view names");

            for (PlanPreviewRenderer.PreviewImage image : result.images()) {
                assertTrue(image.width() > 0, image.name() + " width must be positive");
                assertTrue(image.height() > 0, image.name() + " height must be positive");
                assertTrue(image.paintedPixels() > 0, image.name() + " key pixels must be painted");
                assertTrue(Files.exists(image.path()), image.path() + " must exist");
                assertTrue(Files.size(image.path()) > 0, image.path() + " must not be empty");
                System.out.printf(
                        "seed=%d view=%-15s size=%dx%d file=%s%n",
                        seed, image.name(), image.width(), image.height(), image.path());
            }
            System.out.printf(
                    "seed=%d non-air=%d ids=%s%n",
                    seed, result.nonAir(), result.blockCounts());
        }
    }
}