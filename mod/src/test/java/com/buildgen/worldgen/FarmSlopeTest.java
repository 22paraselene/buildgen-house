package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.geom.Side;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.WorldIntent;
import com.buildgen.preview.PreviewPaths;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import javax.imageio.ImageIO;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FarmSlopeTest {
    @Test void terrainCutAndTaperAcrossChunkBoundary() throws IOException {
        var pad=CellSet.of(new RectInt(-10,11,-10,11));
        var notch=pad.difference(CellSet.of(new RectInt(-1,2,-10,-4)));
        var rings=FoundationTaper.rings(notch);
        assertEquals(0,FoundationTaper.depthLimit(rings.get(CellSet.columnKey(0,-6))));
        assertEquals(FoundationTaper.depthLimit(rings.get(CellSet.columnKey(-10,0))),
                FoundationTaper.depthLimit(rings.get(CellSet.columnKey(0,-4))));
        var plan = terrainFixture(0, 0);
        var old = plan.compile(24, 26, false, true);
        var capped = plan.compile(24,128,false,true);
        var field = plan.compile();
        assertEquals(old.keySet(),field.keySet());
        for (int z:new int[]{0,20,30,41}) {
            var key=new ChunkPos(0,z>>4);
            assertTrue(old.get(key).blend(0,120,z,.6)>0);
            assertEquals(.6,capped.get(key).blend(0,210,z,.6));
            for (int y=95;y<=319;y++) assertTrue(field.get(key).blend(0,y,z,.6)<0);
            assertEquals(.6,density(field,-36,319,z,.6));
        }
        var mid=field.get(new ChunkPos(0,0));
        assertTrue(mid.blend(0,54,0,-.5)>0);
        assertTrue(mid.blend(10,54,0,-.5)<0);
        assertEquals(-.5,mid.blend(0,30,0,-.5));
        assertEquals(-.5,field.get(new ChunkPos(0,1)).blend(0,54,30,-.5));
        int previous=100;
        for (int depth:new int[]{4,12,20,28,36,48}) {
            int width=0;
            for (int x=-10;x<=10;x++) if (field.get(new ChunkPos(x>>4,0)).blend(x,80-depth,0,-.5)>0) width++;
            assertTrue(width<=previous); previous=width;
            System.out.printf("TAPER depth=%d width=%d%n",depth,width);
        }
        assertEquals(0,previous);

        int oldResidue = 0, newResidue = 0;
        for (int x = 11; x < 35; x++) for (int y = 95; y <= ridgeTop(x); y++) {
            double natural = ridge(x, y);
            if (density(old, x, y, 0, natural) > 0) oldResidue++;
            if (density(field, x, y, 0, natural) > 0) newResidue++;
        }
        assertTrue(oldResidue > 0);
        assertEquals(0, newResidue, "Retained rock over the saddle between buildings");

        var shifted = terrainFixture(-63, -29).compile();
        int seamSamples = 0;
        for (int x = -18; x <= 60; x++) for (int z : new int[]{-4, -3, 0, 12, 13, 28, 29, 41}) {
            for (int y : new int[]{40, 54, 67, 80, 95, 120, 160, 180, 195, 210}) {
                double natural = y > 80 ? .6 : -.5;
                assertEquals(density(field, x, y, z, natural), density(shifted, x - 63, y, z - 29, natural),
                        1e-12, () -> "Translated sample differs at " + (z - 29) + ", Y=" + y);
                seamSamples++;
            }
        }

        int connected = 0;
        for (int x = -10; x <= 10; x++) {
            boolean reached = true;
            for (int y = 79; y >= shoreTop(x); y--) {
                if (density(field, x, y, 0, shore(x, y)) <= 0) reached = false;
            }
            if (reached) connected++;
        }
        assertTrue(connected > 10, "Most structural columns should join the shore or fill its shallow cavity");
        assertEquals(.6, density(field, -36, 120, 0, .6), "Outlying mountain stays untouched");
        System.out.printf("GRADE_CHECK saddleRock old=%d new=%d seamSamples=%d shoreConnected=%d/%d%n",
                oldResidue, newResidue, seamSamples, connected, pad.bounds().orElseThrow().width());
        if ("true".equals(System.getenv("BUILDGEN_JOINT"))) terrainSections(old, field);
    }

    @Test void diagonalShoulderDoesNotCreateAnIsolatedSurfaceCell(){
        var grade=new TerrainGrade(new ChunkPos(0,0),12,TerrainGrade.OPEN_SKY,.2,true);
        double distance=Math.sqrt(8);
        grade.set(0,0,72.719,TerrainGrade.fade(distance/25));
        grade.support(0,0,0,.5-distance);
        assertTrue(grade.blend(0,70,0,-.08750)<0);
        assertTrue(grade.blend(0,71,0,-.11230)<0);
        assertTrue(grade.blend(0,72,0,-.13697)<0);
        assertEquals(.1,grade.blend(0,71,0,.1));
        assertEquals(0,FoundationTaper.fillWeight(-2.5,.5));
        assertTrue(FoundationTaper.fillWeight(-1.5,.5)>0);
    }

    @Test void cliffFillRetreatsAtTheFaceAndSurvivesRoadJoin() {
        var plan = terrainFixture(0, 0);
        var plain = plan.compile(24, 128, false, true);
        var field = plan.compile();
        assertTrue(fillEdge(plain, 8) - fillEdge(plain, 4) > 0, "Unprofiled fill bulges below the lip");
        assertTrue(fillEdge(plain, 8) - fillEdge(field, 8) >= 4, "Remove the unsupported outer bulge");
        int previous = fillEdge(field, 1);
        for (int depth : new int[]{4, 8, 12, 16, 20}) {
            int edge = fillEdge(field, depth);
            assertTrue(previous - edge >= 0 && previous - edge <= 2, "Retreat in small steps at depth " + depth);
            previous = edge;
        }
        assertTrue(fillEdge(field, 1) > 10 && previous < 10, "Upper lip overhangs the lower face");
        for (int depth : new int[]{1, 4, 8, 12, 16}) {
            for (int z : new int[]{30, 31, 40, 41}) {
                assertEquals(density(plain, 0, 80 - depth, z, -.5), density(field, 0, 80 - depth, z, -.5));
            }
            assertTrue(density(field, 11, 80 - depth, 0, .6) > 0, "The taper must not carve rock");
        }
        var pos = new ChunkPos(0, 0);
        var village = field.get(pos);
        var road = new TerrainGrade(pos, 12, TerrainGrade.OPEN_SKY, .2, true);
        road.set(15, 0, 76, 1);
        var joined = TerrainGrade.join(pos, village, road, Set.of(new Cell(14, 0)));
        assertEquals(village.blend(11, 72, 0, -.5), joined.blend(11, 72, 0, -.5));
        assertEquals(village.blend(10, 72, 0, -.5), joined.blend(10, 72, 0, -.5));
        assertEquals(village.blend(0, 54, 0, -.5), joined.blend(0, 54, 0, -.5));
        assertEquals(road.blend(15, 75, 0, -.5), joined.blend(15, 75, 0, -.5));
        assertEquals(-.5, joined.blend(14, 72, 0, -.5));
        assertEquals(.6, joined.blend(14,319,0,.6));
        assertTrue(joined.blend(15,319,0,.6)<0);
    }

    private static int fillEdge(Map<ChunkPos,TerrainGrade> field, int depth) {
        for (int x = 21; x >= 0; x--) if (density(field, x, 80 - depth, 0, -.5) > 0) return x;
        throw new AssertionError("Missing fill at depth " + depth);
    }

    @Test void cliffShoulderSoftensAndDeepToeRetainsWidth() {
        var field = terrainFixture(0, 0).compile();
        int lip = fillEdge(field, 1), shoulder = fillEdge(field, 8), toe = fillEdge(field, 36);
        assertTrue(lip >= 12 && lip - shoulder == 1, "A short shoulder, not a vertical face or wide bulge");
        assertTrue(toe >= 2, "Deep fill retains at least a five-column span instead of a pinched tip");
        for (int x = -toe; x <= toe; x++) assertTrue(density(field, x, 44, 0, -.5) > 0);
        // Density is evaluated at the cell centre: y=32 is 47.5 below the surface, y=31 is outside.
        for (int x = -10; x <= 10; x++) {
            assertTrue(density(field, x, 32, 0, -.5)<0);
            assertEquals(-.5, density(field, x, 31, 0, -.5));
        }
        assertEquals(.42, density(field, 11, 72, 0, .42), "Positive natural density is not softened");
        System.out.printf("CLIFF_PROFILE lip=%d shoulder=%d toe=%d%n", lip, shoulder, toe);
    }

    private static VillageGradePlan terrainFixture(int dx, int dz) {
        var road = new RoadNetwork.Result(Map.of(new Cell(dx, dz + 30),
                new RoadProfile.Tile(79, RoadProfile.Surface.FULL, null)), List.of());
        return VillageGradePlan.works(road, List.of(building(dx, dz), building(dx + 45, dz)),
                Map.of(new Cell(dx, dz + 41), 80));
    }

    private static BuildingSite building(int x, int z) {
        var pad = CellSet.of(new RectInt(x - 10, x + 11, z - 10, z + 11));
        var block = new WorldIntent(new GridPos(x, 92, z), BlockSpec.of("minecraft:stone"), "test", 0);
        return new BuildingSite(null, List.of(block), pad, pad, 80, Direction.SOUTH, pad,
                CellSet.of(), CellSet.of(), List.of());
    }

    private static double density(Map<ChunkPos,TerrainGrade> field, int x, int y, int z, double natural) {
        var grade = field.get(new ChunkPos(x >> 4, z >> 4));
        return grade == null ? natural : grade.blend(x, y, z, natural);
    }

    private static int ridgeTop(int x) {
        return 133 + Math.max(0, 18 - Math.min(Math.abs(x - 3), Math.abs(x - 42)));
    }

    private static double ridge(int x, int y) { return y <= ridgeTop(x) ? .6 : -.5; }

    private static int shoreTop(int x) { return x <= 0 ? 68 : 58 - x; }

    private static double shore(int x, int y) {
        if (x >= -4 && x <= -2 && y >= 64 && y <= 68) return -.5;
        return y <= shoreTop(x) ? .6 : -.5;
    }

    private static void terrainSections(Map<ChunkPos,TerrainGrade> old, Map<ChunkPos,TerrainGrade> field) throws IOException {
        var image = new BufferedImage(1020, 680, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new Color(0xf2f5f6));
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.setColor(new Color(0x182332));
        g.drawString("Synthetic density sections at Z=0  |  same input, before / after", 40, 26);
        g.drawString("Gray: retained rock   Orange: removed rock   Green: added rock   Dashed: chunk seam", 40, 46);
        for (int i = 0; i < 2; i++) {
            var variant = i == 0 ? old : field;
            int left = 40 + i * 500;
            g.setColor(new Color(0x182332));
            g.drawString(i == 0 ? "BEFORE - bounded clearance" : "AFTER - village-wide cut + building taper", left, 74);
            g.drawString("High ridge across both buildings and the saddle", left, 96);
            section(g, variant, true, -34, 79, 68, 169, left, 105, 4, 3);
            g.setColor(new Color(0x182332));
            g.drawString("Coast / sharp drop / shallow roof cavity", left, 443);
            section(g, variant, false, -18, 26, 34, 86, left, 453, 9, 3);
        }
        g.dispose();
        var output = PreviewPaths.resolve("village", "square", "terrain-sections.png");
        Files.createDirectories(output.getParent());
        ImageIO.write(image, "png", output.toFile());
    }

    private static void section(java.awt.Graphics2D g, Map<ChunkPos,TerrainGrade> field, boolean mountain,
                                int minX, int maxX, int minY, int maxY, int left, int top, int dx, int dy) {
        for (int x = minX; x <= maxX; x++) for (int y = minY; y <= maxY; y++) {
            double n = mountain ? ridge(x, y) : shore(x, y);
            boolean rock = density(field, x, y, 0, n) > 0;
            g.setColor(new Color(rock ? (n > 0 ? 0x526373 : 0x2d9464) : (n > 0 ? 0xf1b38b : 0xfbfdfd)));
            g.fillRect(left + (x - minX) * dx, top + (maxY - y) * dy, dx, dy);
        }
        g.setColor(new Color(0x24384a));
        for (int x = minX; x <= maxX; x++) if (Math.floorMod(x, 16) == 0) {
            int px = left + (x - minX) * dx;
            for (int y = top; y < top + (maxY - minY + 1) * dy; y += 8) g.drawLine(px, y, px, y + 2);
            g.drawString(Integer.toString(x), px - 7, top + (maxY - minY + 1) * dy + 13);
        }
        for (int x : mountain ? new int[]{-10, 35} : new int[]{-10}) {
            g.setColor(new Color(0x4c2e82));
            g.fillRect(left + (x - minX) * dx, top + (maxY - 80) * dy, 21 * dx, 2);
        }
    }

    @Test void correctedCliffCutsUnservedUpperTerraceBeforeFencing() {
        for (int origin : new int[]{32, -32}) {
            var fixture = fixture(origin);
            var flat = fixture.plant(z -> 64, z -> 64);
            assertFalse(flat.isEmpty());
            assertTrue(flat.stream().flatMap(f -> f.crops().stream()).anyMatch(c -> c.z() >= origin + 16));

            // 实地函数仍为平地；若只靠放置时的高差判断，这道预计急坎不会被裁掉。
            var cut = fixture.plant(z -> z < 16 ? 64 : 72, z -> 64);
            assertFalse(cut.isEmpty());
            for (var field : cut) {
                assertTrue(field.heights().keySet().stream().allMatch(c -> c.z() < origin + 15));
                assertAccess(field, fixture.roads());
            }
            assertTrue(cut.stream().flatMap(f -> f.fence().stream()).map(c -> c.x() >> 4).distinct().count() > 1);
        }
    }

    @Test void gentleLongSlopeStillHasARealEntranceAndFitsJobBudget() {
        for (int origin : new int[]{32, -32}) {
            var fixture = fixture(origin);
            IntUnaryOperator gentle = z -> 64 + Math.max(0, Math.floorDiv(z - 1, 3));
            var sloping = fixture.plant(gentle, gentle);
            assertFalse(sloping.isEmpty());
            for (var field : sloping) {
                assertAccess(field, fixture.roads());
                int low = field.crops().stream().mapToInt(field.heights()::get).min().orElseThrow();
                int high = field.crops().stream().mapToInt(field.heights()::get).max().orElseThrow();
                assertTrue(high - low > 3, "A long gentle slope cannot be rejected for its total rise");
            }
            assertTrue(sloping.stream().mapToInt(f -> f.composters().size()).sum() <= 2);
            assertTrue(VillageWorks.limitJobs(sloping, 0).stream().allMatch(f -> f.composters().isEmpty()));
            assertTrue(fixture.plant(gentle, z -> gentle.applyAsInt(z) + 1).isEmpty());
        }
    }

    @Test void occupiedRoadAndBuildingGradesSupplySlopeRatherThanNaturalHeight() {
        var fixture = fixture(-32);
        var building = new Cell(-33, -17);
        var plan = VillageGradePlan.works(fixture.roads(), List.of(), Map.of(building, 77));
        var sample = OutdoorPlan.estimatedGround(fixture.grid(), plan, fixture.grades(z -> 65));
        assertEquals(77, sample.applyAsInt(building));
        assertEquals(64, sample.applyAsInt(new Cell(-33, -32)));
        assertEquals(65, sample.applyAsInt(new Cell(-33, -16)));
    }

    private static Fixture fixture(int origin) {
        var tiles = new HashMap<Cell, RoadProfile.Tile>();
        for (int x = origin - 22; x <= origin + 22; x++)
            tiles.put(new Cell(x, origin), new RoadProfile.Tile(63, RoadProfile.Surface.FULL, null));
        var roads = new RoadNetwork.Result(Map.copyOf(tiles), List.of());
        var land = CellSet.of(new RectInt(origin - 18, origin + 19, origin + 2, origin + 35));
        var parcel = new FarmPlots.Parcel(new Cell(origin, origin + 15), land, land.dilate8());
        var grid = PredictionGrid.sample(new RectInt(origin - 24, origin + 25, origin - 5, origin + 45), 16,
                (x, z) -> new TerrainSurvey.Sample(x, z, 64, 64, Optional.empty(),
                        TerrainSurvey.Source.NOISE_COLUMN, true)).orElseThrow();
        return new Fixture(origin, parcel, roads, grid);
    }

    private record Fixture(int origin, FarmPlots.Parcel parcel, RoadNetwork.Result roads, PredictionGrid grid) {
        Map<ChunkPos, TerrainGrade> grades(IntUnaryOperator height) {
            var out = new HashMap<ChunkPos, TerrainGrade>();
            var bounds = FarmPlots.support(grid);
            for (int z = bounds.z0(); z < bounds.z1(); z++) for (int x = bounds.x0(); x < bounds.x1(); x++) {
                var pos = new ChunkPos(x >> 4, z >> 4);
                out.computeIfAbsent(pos, c -> new TerrainGrade(c, 24, 16, .2)).set(x, z, height.applyAsInt(z - origin), 1);
            }
            return out;
        }

        List<FarmPlots.Field> plant(IntUnaryOperator estimated, IntUnaryOperator actual) {
            var grade = OutdoorPlan.estimatedGround(grid, VillageGradePlan.roads(roads), grades(estimated));
            return FarmPlots.plant(List.of(parcel), roads, grid, 3, c -> actual.applyAsInt(c.z() - origin), grade);
        }
    }

    private static void assertAccess(FarmPlots.Field field, RoadNetwork.Result road) {
        var entry = field.entrance();
        assertTrue(field.path().contains(entry));
        int connections = 0;
        for (var side : Side.values()) {
            var tile = road.tiles().get(new Cell(entry.x() + side.dx(), entry.z() + side.dz()));
            if (tile != null && tile.surface() == RoadProfile.Surface.FULL && tile.blockY() + 1 == field.y()) connections++;
        }
        assertEquals(1, connections);

        var walkable = new HashSet<>(field.crops());
        walkable.addAll(field.path());
        var pending = new ArrayDeque<Cell>();
        pending.add(entry);
        walkable.remove(entry);
        while (!pending.isEmpty()) {
            var c = pending.removeFirst();
            for (var side : Side.values()) {
                var next = new Cell(c.x() + side.dx(), c.z() + side.dz());
                if (walkable.contains(next) && Math.abs(field.heights().get(c) - field.heights().get(next)) <= 1) {
                    walkable.remove(next);
                    pending.addLast(next);
                }
            }
        }
        assertTrue(walkable.isEmpty(), "Every planted cell must be reachable without crossing fence or water");
    }
}
