package com.buildgen.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.HousePlan;
import com.buildgen.style.PlainsStyleProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * Renders fixed plans to PNG for offline geometry review. This test only reads
 * {@code HouseGenerator}, {@code HousePlan} and {@code BlockIntent}; it never
 * places blocks in a level and never touches production roof, room, 2F, window
 * or command logic.
 */
class PlanPreviewTest {
    private static final long[] SEEDS = {3L, 12L};
    private static final Path PREVIEW_ROOT = Path.of("build", "preview");

    private static GenerationContext context(long seed) {
        return new GenerationContext(
                "residential", "plains", seed, new GridPos(0, 64, 0), Direction.NORTH,
                new PlainsStyleProfile());
    }

    @Test
    void rendersTopFrontSideAndIsometricForSeeds3And12() throws IOException {
        for (long seed : SEEDS) {
            HousePlan plan = HouseGenerator.generate(context(seed));
            PlanPreviewRenderer.PreviewResult result =
                    PlanPreviewRenderer.render(plan, PREVIEW_ROOT.resolve("seed-" + seed));

            assertEquals(4, result.images().size(), "seed " + seed + " needs four views");
            assertEquals(seed, result.seed());
            assertTrue(result.nonAir() > 0, "seed " + seed + " needs non-air blocks");

            for (PlanPreviewRenderer.PreviewImage image : result.images()) {
                assertTrue(image.width() > 0, image.name() + " width must be positive");
                assertTrue(image.height() > 0, image.name() + " height must be positive");
                assertTrue(Files.exists(image.path()), image.path() + " must exist");
                assertTrue(Files.size(image.path()) > 0, image.path() + " must not be empty");
                System.out.printf(
                        "seed=%d view=%-10s size=%dx%d file=%s%n",
                        seed, image.name(), image.width(), image.height(), image.path());
            }
            System.out.printf(
                    "seed=%d non-air=%d ids=%s%n", seed, result.nonAir(), result.blockCounts());
        }
    }
}