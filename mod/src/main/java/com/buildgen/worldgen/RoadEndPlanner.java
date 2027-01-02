package com.buildgen.worldgen;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.CellSet.Cell;
import com.buildgen.geom.RectInt;
import com.buildgen.plan.BlockSpec;
import com.buildgen.plan.BuildingSite;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GenerationRuntime;
import com.buildgen.plan.GridPos;
import com.buildgen.plan.LightEmissionResolver;
import com.buildgen.plan.WorldIntent;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.MaterialPalette;
import com.buildgen.style.MaterialSlot;
import com.buildgen.style.StylePack;
import java.util.*;
import java.util.function.BiFunction;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;

/**
 * Plans rural dead-end branches radiating from a village's public-street outlets
 * and places environment-matched wilderness outposts at their valid terminals:
 * forest -> lumber_camp, highland/rock -> mining_camp, forest edge -> hunting_camp,
 * gentle open ground -> outpost_farm (with crops), river/lake -> fishing_camp,
 * and wide coastal/river shore (with explicit water-body detection) -> harbor (with jetty).
 */
public final class RoadEndPlanner {
    public static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("buildgen.roadEnds",
            Boolean.toString(PlainsVillages.ROAD_SURFACE)));
    static final int MAX_BRANCHES_PER_VILLAGE = 2;
    static final int MAX_BRANCH_LENGTH = 500;
    static final int MIN_BRANCH_LENGTH = 120;
    static final int MIN_TERMINAL_CLEARANCE = 32;
    static final double MIN_DIRECTION_GAP_DEG = 60.0;
    private static final int PIER_LENGTH = 7;
    private static final int PIER_HALF_WIDTH = 1;
    private static final int FIELD_SIZE = 7;
    private static final int MAX_LAND_RISE = 4;
    private static final List<Direction> SIDES = List.of(
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

    private static final Set<String> OCEAN_PATHS = Set.of(
            "ocean", "deep_ocean", "cold_ocean", "deep_cold_ocean",
            "frozen_ocean", "deep_frozen_ocean", "lukewarm_ocean",
            "deep_lukewarm_ocean", "warm_ocean");
    private static final Set<String> SHORE_PATHS = Set.of("beach", "snowy_beach", "stony_shore");
    private static final Set<String> RIVER_PATHS = Set.of("river", "frozen_river", "swamp", "mangrove_swamp");
    private static final Set<String> FOREST_PATHS = Set.of(
            "forest", "birch_forest", "old_growth_birch_forest", "dark_forest",
            "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga",
            "snowy_taiga", "jungle", "bamboo_jungle", "cherry_grove", "grove", "flower_forest");
    private static final Set<String> EDGE_FOREST_PATHS = Set.of(
            "sparse_jungle", "windswept_forest", "savanna", "savanna_plateau", "windswept_savanna");
    private static final Set<String> ROCKY_PATHS = Set.of(
            "stony_peaks", "jagged_peaks", "frozen_peaks", "windswept_hills",
            "windswept_gravelly_hills", "badlands", "eroded_badlands", "wooded_badlands");

    private RoadEndPlanner() {}

    public enum Kind {
        HARBOR("harbor"),
        FISHING_CAMP("fishing_camp"),
        LUMBER_CAMP("lumber_camp"),
        MINING_CAMP("mining_camp"),
        HUNTING_CAMP("hunting_camp"),
        OUTPOST_FARM("outpost_farm");

        private final String buildingId;

        Kind(String buildingId) { this.buildingId = buildingId; }
        public String buildingId() { return buildingId; }

        public static Optional<Kind> fromBuildingId(String id) {
            for (Kind k : values()) if (k.buildingId.equals(id)) return Optional.of(k);
            return Optional.empty();
        }
    }

    /** Explicit shoreline & water-body survey around a road terminal (read-only over frozen grid). */
    public record WaterSurvey(boolean hasWater, boolean openWater, Direction waterDirection,
                              int waterY, int wetSamples, int shoreWidth) {
        public static final WaterSurvey NONE = new WaterSurvey(false, false, null, 0, 0, 0);
    }

    public record Environment(Kind kind, WaterSurvey water, String biomeId, int relief, int groundY) {}

    /** Compact, deterministic descriptor persisted in RegionRoads SavedData. */
    public record OutpostSpec(String buildingId, Kind kind, long seed, GridPos origin,
                              Direction facing, Direction waterDirection, int waterY,
                              boolean hasPier, GridPos terminal) {
        public CompoundTag encode() {
            var tag = new CompoundTag();
            tag.putString("id", buildingId);
            tag.putString("kind", kind.name());
            tag.putLong("seed", seed);
            tag.putIntArray("origin", new int[]{origin.x(), origin.y(), origin.z()});
            tag.putInt("facing", facing.get2DDataValue());
            tag.putInt("waterDir", waterDirection == null ? -1 : waterDirection.get2DDataValue());
            tag.putInt("waterY", waterY);
            tag.putBoolean("pier", hasPier);
            tag.putIntArray("terminal", new int[]{terminal.x(), terminal.y(), terminal.z()});
            return tag;
        }

        public static OutpostSpec decode(CompoundTag tag) {
            if (!tag.contains("id", Tag.TAG_STRING) || !tag.contains("kind", Tag.TAG_STRING)
                    || !tag.contains("origin", Tag.TAG_INT_ARRAY) || !tag.contains("terminal", Tag.TAG_INT_ARRAY)) {
                throw new IllegalArgumentException("Malformed road-end outpost record");
            }
            int[] o = tag.getIntArray("origin"), t = tag.getIntArray("terminal");
            if (o.length != 3 || t.length != 3) throw new IllegalArgumentException("Invalid outpost coordinates");
            Kind kind = Kind.valueOf(tag.getString("kind"));
            Direction facing = Direction.from2DDataValue(tag.getInt("facing"));
            int wd = tag.getInt("waterDir");
            Direction waterDir = wd < 0 ? null : Direction.from2DDataValue(wd);
            return new OutpostSpec(tag.getString("id"), kind, tag.getLong("seed"),
                    new GridPos(o[0], o[1], o[2]), facing, waterDir, tag.getInt("waterY"),
                    tag.getBoolean("pier"), new GridPos(t[0], t[1], t[2]));
        }
    }

    /** Materialized world-space intents, terrain grade slices, and vegetation masks for one outpost. */
    public record Outpost(OutpostSpec spec, RectInt bounds, List<WorldIntent> blocks,
                          Map<ChunkPos, TerrainGrade> grades, Map<ChunkPos, ProjectionGuard> guards,
                          Set<Cell> openColumns) {
        public Outpost {
            blocks = List.copyOf(blocks);
            grades = Map.copyOf(grades);
            guards = Map.copyOf(guards);
            openColumns = Set.copyOf(openColumns);
        }
    }

    public record Planned(InterRoadPlanner.Published road, Outpost outpost) {}

    /**
     * Explicit water & shoreline survey for harbor and fishing_camp placement.
     * Reads only the already-frozen prediction grid; performs zero extra noise queries.
     */
    public static WaterSurvey surveyWater(GridPos terminal, InterRoadPlanner.Session session, Direction incomingDir) {
        Objects.requireNonNull(terminal, "terminal");
        Objects.requireNonNull(session, "session");
        return surveyWater(terminal, session.grid(), incomingDir);
    }

    static WaterSurvey surveyWater(GridPos terminal, PredictionGrid grid, Direction incomingDir) {
        int totalWet = 0;
        Direction bestDir = null;
        int bestScore = 0;
        int bestWetSamples = 0;
        int bestWetSpan = 0;
        int bestShoreWidth = 0;
        int bestWaterY = terminal.y() - 1;
        boolean bestOceanic = false;

        int[] probes = {24, 48, 72, 96, 120};
        for (Direction dir : SIDES) {
            if (incomingDir != null && dir == incomingDir.getOpposite()) continue;
            var seen = new HashSet<Long>();
            int wetAlong = 0;
            int minWetCoord = Integer.MAX_VALUE;
            int maxWetCoord = Integer.MIN_VALUE;
            int oceanicHits = 0;
            int waterY = terminal.y() - 1;
            boolean foundWaterY = false;
            int firstWetDist = 48;
            for (int dist : probes) {
                int px = terminal.x() + dir.getStepX() * dist;
                int pz = terminal.z() + dir.getStepZ() * dist;
                if (!grid.supports(px, pz)) continue;
                var sample = grid.nearest(px, pz);
                if (!sample.valid()) continue;
                long key = CellSet.columnKey(sample.x(), sample.z());
                if (!seen.add(key)) continue;
                int along = (sample.x() - terminal.x()) * dir.getStepX()
                        + (sample.z() - terminal.z()) * dir.getStepZ();
                if (along <= 0) continue;
                if (isWetSample(sample)) {
                    wetAlong++;
                    totalWet++;
                    minWetCoord = Math.min(minWetCoord, along);
                    maxWetCoord = Math.max(maxWetCoord, along);
                    if (!foundWaterY) {
                        waterY = sample.surfaceY();
                        firstWetDist = along;
                        foundWaterY = true;
                    }
                    if (isOceanOrShoreBiome(sample.biome().orElse(null))) oceanicHits++;
                }
            }
            if (wetAlong > 0) {
                // Measure lateral water continuity (+/- 48 blocks perpendicular to water direction)
                Direction perp = dir.getClockWise();
                int shoreSpan = 1;
                int lateralDist = Math.max(firstWetDist, PredictionGrid.STEP);
                for (int side : new int[]{-PredictionGrid.STEP, PredictionGrid.STEP}) {
                    int px = terminal.x() + dir.getStepX() * lateralDist + perp.getStepX() * side;
                    int pz = terminal.z() + dir.getStepZ() * lateralDist + perp.getStepZ() * side;
                    if (grid.supports(px, pz) && isWetSample(grid.nearest(px, pz))) {
                        shoreSpan++;
                    }
                }
                int wetSpan = maxWetCoord > minWetCoord ? maxWetCoord - minWetCoord : 0;
                int score = wetAlong * 10 + (wetSpan >= 32 ? 12 : 0) + shoreSpan * 6 + oceanicHits * 8;
                if (score > bestScore) {
                    bestScore = score;
                    bestDir = dir;
                    bestWetSamples = wetAlong;
                    bestWetSpan = wetSpan;
                    bestShoreWidth = shoreSpan;
                    bestWaterY = waterY;
                    bestOceanic = oceanicHits > 0;
                }
            }
        }
        if (bestDir == null) return WaterSurvey.NONE;
        // Require either oceanic/coastal water OR a wide/deep open water stretch (>= 32 blocks deep
        // across >= 2 lateral shore steps) for a full harbor; narrower rivers/ponds select fishing_camp.
        boolean openWater = (bestOceanic && bestWetSamples >= 1)
                || (bestWetSpan >= 32 && bestShoreWidth >= 2)
                || bestWetSpan >= 80;
        return new WaterSurvey(true, openWater, bestDir, bestWaterY, totalWet, bestShoreWidth);
    }

    /** Environment-driven classification of a valid dry road terminal. */
    public static Environment classify(GridPos terminal, InterRoadPlanner.Session session, Direction roadDirection) {
        Objects.requireNonNull(terminal, "terminal");
        Objects.requireNonNull(session, "session");
        return classify(terminal, session.grid(), roadDirection);
    }

    static Environment classify(GridPos terminal, PredictionGrid grid, Direction roadDirection) {
        WaterSurvey water = surveyWater(terminal, grid, roadDirection);
        var center = grid.supports(terminal.x(), terminal.z()) ? grid.nearest(terminal.x(), terminal.z()) : null;
        String biomePath = biomePath(center == null ? null : center.biome().orElse(null));
        int minY = terminal.y(), maxY = terminal.y();
        int forestNeighbors = 0, totalDryNeighbors = 0;
        for (int dz = -48; dz <= 48; dz += 48) {
            for (int dx = -48; dx <= 48; dx += 48) {
                if (dx == 0 && dz == 0) continue;
                int x = terminal.x() + dx, z = terminal.z() + dz;
                if (!grid.supports(x, z)) continue;
                var est = grid.at(x, z);
                if (!est.missing() && est.dry()) {
                    minY = Math.min(minY, est.groundY());
                    maxY = Math.max(maxY, est.groundY());
                    totalDryNeighbors++;
                    String nPath = biomePath(grid.nearest(x, z).biome().orElse(null));
                    if (isForestBiome(nPath)) forestNeighbors++;
                }
            }
        }
        int relief = maxY - minY;
        Kind kind;
        if (water.openWater()) {
            kind = Kind.HARBOR;
        } else if (water.hasWater()) {
            kind = Kind.FISHING_CAMP;
        } else if (isRockyBiome(biomePath) || relief >= 8 || terminal.y() >= 86) {
            kind = Kind.MINING_CAMP;
        } else if (isForestBiome(biomePath)) {
            // Dense forest -> lumber_camp; sparse border next to open land -> hunting_camp
            kind = (totalDryNeighbors >= 4 && forestNeighbors * 2 < totalDryNeighbors)
                    ? Kind.HUNTING_CAMP : Kind.LUMBER_CAMP;
        } else if (isEdgeForestBiome(biomePath) || forestNeighbors >= 2 || relief >= 4) {
            kind = Kind.HUNTING_CAMP;
        } else {
            kind = Kind.OUTPOST_FARM;
        }
        return new Environment(kind, water, biomePath, relief, terminal.y());
    }

    /**
     * Plans up to {@link #MAX_BRANCHES_PER_VILLAGE} rural dead-end roads radiating from a
     * village's public-street outlets and places an environment-matched wilderness outpost
     * at each validated terminal.
     */
    static List<Planned> planForVillage(RuntimeRoads.Endpoint village,
                                        List<InterRoadPlanner.Published> existingRoads,
                                        BiFunction<Integer, Integer, TerrainSurvey.Sample> predict,
                                        List<RectInt> obstacles,
                                        long worldSeed,
                                        GenerationRuntime runtime,
                                        StylePack style,
                                        MaterialPalette palette,
                                        RoadProfile.Materials materials) {
        Objects.requireNonNull(village, "village");
        var protect = new ArrayList<>(obstacles);
        village.reserve(protect);
        var usedAngles = new ArrayList<Double>();
        GridPos center = village.target();
        for (var road : existingRoads) {
            if (road.waypoints().size() < 2) continue;
            var start = road.waypoints().getFirst();
            var end = road.waypoints().getLast();
            if (distance(start.x(), start.z(), center.x(), center.z()) <= 160) {
                usedAngles.add(Math.atan2(end.z() - start.z(), end.x() - start.x()));
            } else if (distance(end.x(), end.z(), center.x(), center.z()) <= 160) {
                usedAngles.add(Math.atan2(start.z() - end.z(), start.x() - end.x()));
            }
        }

        record RouteCandidate(double angle,GridPos aim,InterRoadPlanner.Port outlet) {}
        // Probe 6 evenly spaced compass bearings (0°, 60°, 120°, 180°, 240°, 300°), deterministic phase per village.
        double baseAngle = Math.floorMod(SeedResolver.derive(worldSeed,
                "road-end/angle/" + village.anchor().x + "," + village.anchor().z), 360) * Math.PI / 180.0;
        var candidates = new ArrayList<RouteCandidate>(6);
        var roadBoxes = new ArrayList<RectInt>(protect);
        for (var road : existingRoads) addRoadBoxes(road, roadBoxes);
        for (int i = 0; i < 6; i++) {
            double angle = baseAngle + i * (Math.PI / 3.0);
            if (!angleClear(angle, usedAngles)) continue;
            int aimX = center.x() + (int) Math.round(Math.cos(angle) * 432);
            int aimZ = center.z() + (int) Math.round(Math.sin(angle) * 432);
            var aim = new GridPos(aimX,0,aimZ);
            var outlets = village.outlets(aim, roadBoxes);
            if (outlets.isEmpty()) continue;
            candidates.add(new RouteCandidate(angle,aim,outlets.getFirst()));
        }
        if (candidates.isEmpty()) return List.of();
        // One frozen survey per village, within InterRoadPlanner's existing column budget.
        int margin = 3 * PredictionGrid.STEP;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        var lines = new ArrayList<GridPos[]>(candidates.size());
        for (var candidate : candidates) {
            var outlet = candidate.outlet().point();
            minX = Math.min(minX, Math.min(outlet.x(), candidate.aim().x()));
            maxX = Math.max(maxX, Math.max(outlet.x(), candidate.aim().x()));
            minZ = Math.min(minZ, Math.min(outlet.z(), candidate.aim().z()));
            maxZ = Math.max(maxZ, Math.max(outlet.z(), candidate.aim().z()));
            lines.add(new GridPos[]{outlet, candidate.aim()});
        }
        var area = new RectInt(minX - margin, maxX + margin + 1, minZ - margin, maxZ + margin + 1);
        var session = InterRoadPlanner.Session.sampleLines(area, predict, lines).orElse(null);
        if (session == null) return List.of();
        var planned = new ArrayList<Planned>();
        var chosenKinds = EnumSet.noneOf(Kind.class);
        var attempts = new int[]{0};

        for (var route : candidates) {
            if (planned.size() >= MAX_BRANCHES_PER_VILLAGE || attempts[0] >= InterRoadPlanner.MAX_ATTEMPTS) break;
            double angle = route.angle();
            if (!angleClear(angle, usedAngles)) continue;
            var outlets = village.outlets(route.aim(), roadBoxes);
            InterRoadPlanner.Port outlet = null;
            for (var option : outlets) {
                var point = option.point();
                if (session.grid().supports(point.x(), point.z())) { outlet = option; break; }
            }
            if (outlet == null) continue;
            var from = village.atGrade(outlet, session);
            if (from == null) continue;

            var candidate = selectTerminalAndOutpost(village.anchor(), from, angle, session,
                    roadBoxes, existingRoads, chosenKinds, worldSeed, runtime, style, palette, materials, attempts);
            if (candidate == null) continue;

            planned.add(candidate);
            chosenKinds.add(candidate.outpost().spec().kind());
            usedAngles.add(angle);
            addRoadBoxes(candidate.road(), roadBoxes);
            roadBoxes.add(candidate.outpost().bounds().expand(4));
        }
        return List.copyOf(planned);
    }

    private static Planned selectTerminalAndOutpost(ChunkPos villageAnchor,
                                                    InterRoadPlanner.Port from,
                                                    double angle,
                                                    InterRoadPlanner.Session session,
                                                    List<RectInt> obstacles,
                                                    List<InterRoadPlanner.Published> existingRoads,
                                                    Set<Kind> usedKinds,
                                                    long worldSeed,
                                                    GenerationRuntime runtime,
                                                    StylePack style,
                                                    MaterialPalette palette,
                                                    RoadProfile.Materials materials,
                                                    int[] attempts) {
        var grid = session.grid();
        record TerminalCandidate(GridPos point, Direction incoming, Environment env, int priority) {}
        var candidates = new ArrayList<TerminalCandidate>();
        double dx = Math.cos(angle), dz = Math.sin(angle);
        for (int dist = MIN_BRANCH_LENGTH; dist <= 432; dist += PredictionGrid.STEP) {
            int rawX = from.point().x() + (int) Math.round(dx * dist);
            int rawZ = from.point().z() + (int) Math.round(dz * dist);
            int gx = snapToGrid(rawX), gz = snapToGrid(rawZ);
            if (!dryPad(session, gx, gz)) continue;
            int y = session.portY(gx, gz).orElseThrow();
            var pt = new GridPos(gx, y, gz);
            if (tooClose(pt, obstacles, existingRoads, MIN_TERMINAL_CLEARANCE)) continue;
            Direction incoming = majorDirection(gx - from.point().x(), gz - from.point().z());
            var env = classify(pt, grid, incoming);
            // Prefer distinct environment-matched outposts & water shores; slight bonus for mid-to-far range.
            int prio = switch (env.kind()) {
                case HARBOR -> 60;
                case FISHING_CAMP -> 50;
                case MINING_CAMP -> 45;
                case LUMBER_CAMP -> 45;
                case HUNTING_CAMP -> 35;
                case OUTPOST_FARM -> 25;
            };
            if (usedKinds.contains(env.kind())) prio -= 30;
            if (dist >= 192 && dist <= 384) prio += 8;
            candidates.add(new TerminalCandidate(pt, incoming, env, prio));
        }
        candidates.sort(Comparator.comparingInt(TerminalCandidate::priority).reversed()
                .thenComparingInt(c -> c.point().x()).thenComparingInt(c -> c.point().z()));

        int tried = 0;
        for (var cand : candidates) {
            if (tried >= 4 || attempts[0] >= InterRoadPlanner.MAX_ATTEMPTS) break;
            tried++; attempts[0]++;
            var toPort = new InterRoadPlanner.Port(cand.point(), cand.incoming().getOpposite());
            var result = InterRoadPlanner.solve(from, toPort, obstacles, session);
            if (result.road().isEmpty()) continue;
            var road = result.road().get();
            if (!RuntimeRoads.preservesJoin(road.tiles(), from)
                    || !TrunkPlanner.pad(road, cand.point())
                    || polylineLength(road.waypoints()) > MAX_BRANCH_LENGTH) {
                continue;
            }
            var outpost = placeOutpost(villageAnchor, cand.point(), cand.incoming(), cand.env(),
                    road, session, obstacles, worldSeed, runtime, style, palette, materials);
            if (outpost != null) {
                return new Planned(road, outpost);
            }
        }
        return null;
    }

    /**
     * Fits the classified building onto dry ground directly adjoining the terminal 3x3 road pad,
     * checking road/obstacle non-overlap, level entrance connection, and (for HARBOR) water alignment.
     */
    static Outpost placeOutpost(ChunkPos villageAnchor,
                                GridPos terminal,
                                Direction incomingDir,
                                Environment env,
                                InterRoadPlanner.Published road,
                                InterRoadPlanner.Session session,
                                List<RectInt> obstacles,
                                long worldSeed,
                                GenerationRuntime runtime,
                                StylePack style,
                                MaterialPalette palette,
                                RoadProfile.Materials materials) {
        long seed = SeedResolver.derive(worldSeed,
                "buildgen/road-end/" + villageAnchor.x + "," + villageAnchor.z
                        + "/" + env.kind().buildingId() + "/" + terminal.x() + "," + terminal.z());
        var roadCells = road.tiles().keySet();
        var grid = session.grid();

        // Order candidate facings: prefer door facing back toward incoming road; for HARBOR prefer water on back/side
        var facings = new ArrayList<>(SIDES);
        Direction preferredFacing = incomingDir.getOpposite();
        facings.sort(Comparator.comparingInt((Direction d) -> {
            int score = 0;
            if (d == preferredFacing) score -= 4;
            if (env.kind() == Kind.HARBOR && env.water().waterDirection() != null) {
                if (d == env.water().waterDirection().getOpposite()) score -= 6;
                if (d == env.water().waterDirection()) score += 10; // Never put land entrance into the water
            }
            return score;
        }));

        for (Direction facing : facings) {
            var baseCtx = new GenerationContext(env.kind().buildingId(), "wilderness", style.id(),
                    seed, new GridPos(0, terminal.y() - 1, 0), facing, style);
            BuildingSite site;
            try {
                site = BuildingSite.generate(baseCtx, LightEmissionResolver.NONE, runtime);
            } catch (com.buildgen.plan.PlanValidationException ex) {
                continue;
            }
            if (!site.obstructions().isEmpty() || site.roadApproaches().isEmpty()) continue;

            // Choose the front road approach cell closest to the opening center
            var approach = site.roadApproaches().iterator().next();
            Direction outward = site.outward();
            // Position building so its approach meets the terminal 3x3 pad edge cleanly (2..4 blocks out)
            for (int offset = 2; offset <= 4; offset++) {
                int targetX = terminal.x() - outward.getStepX() * offset;
                int targetZ = terminal.z() - outward.getStepZ() * offset;
                int dx = targetX - approach.x();
                int dz = targetZ - approach.z();
                var shifted = site.translate(dx, 0, dz);
                var footprint = shifted.projection().union(shifted.foundation())
                        .union(shifted.landing()).union(shifted.approach());
                var bounds = footprint.bounds().orElse(null);
                if (bounds == null) continue;
                if (obstacles.stream().anyMatch(o -> o.expand(1).intersects(bounds))) continue;

                boolean hitsRoad = false;
                for (var c : shifted.projection()) {
                    if (roadCells.contains(c)) { hitsRoad = true; break; }
                }
                if (hitsRoad) continue;
                if (!terrainFits(shifted, terminal.y(), env, grid)) continue;

                GridPos origin = new GridPos(dx, terminal.y() - 1, dz);
                boolean pier = env.kind() == Kind.HARBOR && env.water().waterDirection() != null;
                var spec = new OutpostSpec(env.kind().buildingId(), env.kind(), seed, origin, facing,
                        env.water().waterDirection(), env.water().waterY(), pier, terminal);
                var built = materialize(spec, runtime, style, palette, materials);
                if(outpostExtrasClear(built,obstacles,roadCells)) return built;
            }
        }
        return null;
    }

    /** Deterministically rebuilds the complete outpost blocks, grades, and vegetation guards from its spec. */
    public static Outpost materialize(OutpostSpec spec,
                                      GenerationRuntime runtime,
                                      StylePack style,
                                      MaterialPalette palette,
                                      RoadProfile.Materials materials) {
        Objects.requireNonNull(spec, "spec");
        var ctx = new GenerationContext(spec.buildingId(), "wilderness", style.id(),
                spec.seed(), spec.origin(), spec.facing(), style);
        var site = BuildingSite.generate(ctx, LightEmissionResolver.NONE, runtime);
        int groundY = site.groundY();
        int floorY = groundY - 1;
        var byPos = new LinkedHashMap<GridPos, WorldIntent>();
        for (var intent : site.blocks()) {
            byPos.put(intent.pos(), intent);
        }

        // Level paved porch / short entry connector from building approach to terminal pad
        var roadFull = BlockSpec.of(materials.full());
        var approachBuilder = CellSet.builder();
        for (var c : site.landing()) approachBuilder.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
        for (var c : site.approach()) approachBuilder.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
        if (!site.roadApproaches().isEmpty()) {
            var exit = site.roadApproaches().iterator().next();
            RoadRaster.stroke(approachBuilder,
                    new GridPos(exit.x(), groundY, exit.z()),
                    spec.terminal(), RoadRaster.STANDARD.entry(), null);
        }
        var connector = approachBuilder.build().difference(site.projection());
        for (var c : connector) {
            var floor = new GridPos(c.x(), floorY, c.z());
            byPos.putIfAbsent(floor, new WorldIntent(floor, roadFull, "road.outpost_entry", 50, false));
            byPos.putIfAbsent(floor.offset(0, 1, 0), new WorldIntent(floor.offset(0, 1, 0), BlockSpec.AIR, "road.outpost_entry", 50, false));
            byPos.putIfAbsent(floor.offset(0, 2, 0), new WorldIntent(floor.offset(0, 2, 0), BlockSpec.AIR, "road.outpost_entry", 50, false));
        }

        var openColumns = new HashSet<Cell>();
        var extraLandCells = new LinkedHashMap<Cell, Integer>();

        // HARBOR: attach a 3-wide timber pier extending over the detected water body with extendDown pilings
        if (spec.kind() == Kind.HARBOR && spec.hasPier() && spec.waterDirection() != null) {
            appendHarborPier(site, spec, palette, byPos, openColumns);
        }

        // OUTPOST_FARM: attach an irrigated fenced crop plot beside the farmstead
        if (spec.kind() == Kind.OUTPOST_FARM) {
            appendOutpostField(site, spec, palette, byPos, extraLandCells);
        }

        var blocks = List.copyOf(byPos.values());
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (var w : blocks) {
            minX = Math.min(minX, w.pos().x());
            maxX = Math.max(maxX, w.pos().x());
            minZ = Math.min(minZ, w.pos().z());
            maxZ = Math.max(maxZ, w.pos().z());
        }
        var bounds = minX <= maxX ? new RectInt(minX, maxX + 1, minZ, maxZ + 1)
                : new RectInt(spec.origin().x(), spec.origin().x() + 1, spec.origin().z(), spec.origin().z() + 1);

        // Compile terrain grade pins for dry building + entry + field columns (keeping pier water open)
        var pins = new LinkedHashMap<Cell, RoadProfile.Tile>();
        var pinTile = new RoadProfile.Tile(floorY, RoadProfile.Surface.FULL, null);
        for (var c : site.foundation().union(site.projection()).union(connector)) {
            if (!openColumns.contains(c)) pins.put(c, pinTile);
        }
        extraLandCells.forEach((c, y) -> {
            if (!openColumns.contains(c)) pins.putIfAbsent(c, new RoadProfile.Tile(y - 1, RoadProfile.Surface.FULL, null));
        });
        Map<ChunkPos, TerrainGrade> grades = pins.isEmpty() ? Map.of()
                : VillageGradePlan.roads(new RoadNetwork.Result(pins, List.of())).compile();
        if (!openColumns.isEmpty()) {
            for (var e : grades.entrySet()) {
                var cp = e.getKey();
                var g = e.getValue();
                for (var c : openColumns) {
                    if ((c.x() >> 4) == cp.x && (c.z() >> 4) == cp.z) {
                        g.set(c.x(), c.z(), 0, 0);
                        g.bridge(c.x(), c.z(), Math.max(spec.waterY(), floorY));
                    }
                }
            }
        }

        // Build per-chunk vegetation protection masks
        var chunkSet = new LinkedHashSet<ChunkPos>();
        for (var w : blocks) {
            int cx = w.pos().x() >> 4, cz = w.pos().z() >> 4;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    chunkSet.add(new ChunkPos(cx + dx, cz + dz));
                }
            }
        }
        var guards = new LinkedHashMap<ChunkPos, ProjectionGuard>();
        for (var cp : chunkSet) {
            var guard = ProjectionGuard.fromIntents(cp, blocks);
            if (guard != null) guards.put(cp, guard);
        }
        return new Outpost(spec, bounds, blocks, grades, guards, openColumns);
    }

    /**
     * Appends a 3-wide wooden jetty extending toward the detected open water body, with
     * timber pilings marked {@code extendDown=true} so ColumnSupport drives them to the seabed.
     */
    private static void appendHarborPier(BuildingSite site, OutpostSpec spec, MaterialPalette palette,
                                         Map<GridPos, WorldIntent> byPos, Set<Cell> openColumns) {
        var box = site.projection().bounds().orElse(null);
        if (box == null) return;
        Direction dir = spec.waterDirection();
        Direction perp = dir.getClockWise();
        int startX = switch (dir) {
            case EAST -> box.x1();
            case WEST -> box.x0() - 1;
            default -> (box.x0() + box.x1()) / 2;
        };
        int startZ = switch (dir) {
            case SOUTH -> box.z1();
            case NORTH -> box.z0() - 1;
            default -> (box.z0() + box.z1()) / 2;
        };
        int pierDeckY = Math.clamp(spec.waterY(), site.groundY() - 2, site.groundY() - 1);
        BlockSpec planks = palette.require(MaterialSlot.FLOOR);
        BlockSpec log = BlockSpec.with(palette.require(MaterialSlot.CORNER_POST).id(), Map.of("axis", "y"));
        BlockSpec fence = palette.require(MaterialSlot.FENCE);
        BlockSpec lantern = BlockSpec.with(palette.require(MaterialSlot.of("LANTERN")).id(), Map.of("hanging", "false"));
        BlockSpec barrel = BlockSpec.with("minecraft:barrel", Map.of("facing", "up"));

        for (int step = 0; step < PIER_LENGTH; step++) {
            boolean pilingRow = step == 0 || step == PIER_LENGTH / 2 || step == PIER_LENGTH - 1;
            for (int side = -PIER_HALF_WIDTH; side <= PIER_HALF_WIDTH; side++) {
                int x = startX + dir.getStepX() * step + perp.getStepX() * side;
                int z = startZ + dir.getStepZ() * step + perp.getStepZ() * side;
                if (step >= 1) openColumns.add(new Cell(x, z));

                boolean isEdge = Math.abs(side) == PIER_HALF_WIDTH;
                boolean isPiling = pilingRow && isEdge;
                GridPos deckPos = new GridPos(x, pierDeckY, z);
                BlockSpec deckState = isPiling ? log : planks;
                byPos.put(deckPos, new WorldIntent(deckPos, deckState, "harbor.pier.deck", 75, false, "", 0L, isPiling));

                // Clear 3 blocks of headroom above the pier deck
                for (int dy = 1; dy <= 3; dy++) {
                    GridPos airPos = deckPos.offset(0, dy, 0);
                    byPos.put(airPos, new WorldIntent(airPos, BlockSpec.AIR, "harbor.pier.clear", 70, false));
                }

                // Side bollards & pier-head beacon lanterns
                if (isPiling) {
                    GridPos postPos = deckPos.offset(0, 1, 0);
                    byPos.put(postPos, new WorldIntent(postPos, fence, "harbor.pier.bollard", 80, false));
                    if (step == PIER_LENGTH - 1) {
                        GridPos lightPos = deckPos.offset(0, 2, 0);
                        byPos.put(lightPos, new WorldIntent(lightPos, lantern, "harbor.pier.beacon", 85, false));
                    }
                } else if (step == 1 && side == -PIER_HALF_WIDTH) {
                    GridPos cargoPos = deckPos.offset(0, 1, 0);
                    byPos.put(cargoPos, new WorldIntent(cargoPos, barrel, "harbor.pier.cargo", 80, false));
                }
            }
        }
    }

    /** Appends a compact 7x7 irrigated, fenced crop plot beside an outpost_farm. */
    private static void appendOutpostField(BuildingSite site, OutpostSpec spec, MaterialPalette palette,
                                           Map<GridPos, WorldIntent> byPos, Map<Cell, Integer> extraLandCells) {
        var box = site.projection().bounds().orElse(null);
        if (box == null) return;
        // Place the field on the left flank of the building (perpendicular to entrance outward direction)
        Direction flank = site.outward().getClockWise();
        int fx0, fz0;
        switch (flank) {
            case EAST -> { fx0 = box.x1() + 2; fz0 = (box.z0() + box.z1() - FIELD_SIZE) / 2; }
            case WEST -> { fx0 = box.x0() - 2 - FIELD_SIZE; fz0 = (box.z0() + box.z1() - FIELD_SIZE) / 2; }
            case SOUTH -> { fx0 = (box.x0() + box.x1() - FIELD_SIZE) / 2; fz0 = box.z1() + 2; }
            default -> { fx0 = (box.x0() + box.x1() - FIELD_SIZE) / 2; fz0 = box.z0() - 2 - FIELD_SIZE; }
        }
        int groundY = site.groundY();
        int mid = FIELD_SIZE / 2;
        String[] cropIds = {"minecraft:wheat", "minecraft:carrots", "minecraft:potatoes", "minecraft:beetroots"};
        String cropId = cropIds[Math.floorMod(SeedResolver.derive(spec.seed(), "outpost.farm.crop"), cropIds.length)];
        BlockSpec crop = BlockSpec.with(cropId, Map.of("age", "3"));
        BlockSpec farmland = BlockSpec.with("minecraft:farmland", Map.of("moisture", "7"));
        BlockSpec water = BlockSpec.of("minecraft:water");
        BlockSpec dirt = BlockSpec.of("minecraft:dirt");
        BlockSpec path = BlockSpec.of("minecraft:dirt_path");
        BlockSpec fence = palette.require(MaterialSlot.FENCE);
        BlockSpec composter = BlockSpec.of("minecraft:composter");

        for (int dz = 0; dz < FIELD_SIZE; dz++) {
            for (int dx = 0; dx < FIELD_SIZE; dx++) {
                int x = fx0 + dx, z = fz0 + dz;
                extraLandCells.put(new Cell(x, z), groundY);
                boolean border = dx == 0 || dx == FIELD_SIZE - 1 || dz == 0 || dz == FIELD_SIZE - 1;
                boolean gate = (flank == Direction.EAST && dx == 0 && dz == mid)
                        || (flank == Direction.WEST && dx == FIELD_SIZE - 1 && dz == mid)
                        || (flank == Direction.SOUTH && dz == 0 && dx == mid)
                        || (flank == Direction.NORTH && dz == FIELD_SIZE - 1 && dx == mid);
                GridPos soil = new GridPos(x, groundY - 1, z);
                GridPos above = new GridPos(x, groundY, z);
                GridPos head = new GridPos(x, groundY + 1, z);
                // Keep solid support below soil so water cannot drain into caves
                byPos.putIfAbsent(soil.offset(0, -1, 0), new WorldIntent(soil.offset(0, -1, 0), dirt, "outpost.farm.base", 40, true));
                if (dx == mid && dz == mid) {
                    byPos.put(soil, new WorldIntent(soil, water, "outpost.farm.water", 70, false));
                    byPos.put(above, new WorldIntent(above, BlockSpec.AIR, "outpost.farm.clear", 70, false));
                } else if (gate) {
                    byPos.put(soil, new WorldIntent(soil, path, "outpost.farm.path", 70, false));
                    byPos.put(above, new WorldIntent(above, BlockSpec.AIR, "outpost.farm.clear", 70, false));
                } else if (border) {
                    byPos.put(soil, new WorldIntent(soil, dirt, "outpost.farm.border", 65, false));
                    boolean putComposter = (dx == 1 && dz == 0);
                    byPos.put(above, new WorldIntent(above, putComposter ? composter : fence, "outpost.farm.fence", 70, false));
                } else {
                    byPos.put(soil, new WorldIntent(soil, farmland, "outpost.farm.soil", 70, false));
                    byPos.put(above, new WorldIntent(above, crop, "outpost.farm.crop", 75, false));
                }
                byPos.put(head, new WorldIntent(head, BlockSpec.AIR, "outpost.farm.clear", 70, false));
            }
        }
    }

    private static boolean terrainFits(BuildingSite site, int targetY, Environment env, PredictionGrid grid) {
        int wetCols = 0, totalCols = 0;
        for (var c : site.foundation()) {
            if (!grid.supports(c.x(), c.z())) return false;
            var est = grid.at(c.x(), c.z());
            if (est.missing()) return false;
            totalCols++;
            if (!est.dry()) {
                wetCols++;
                if (env.kind() != Kind.HARBOR && env.kind() != Kind.FISHING_CAMP) return false;
            } else if (Math.abs(est.groundY() - targetY) > MAX_LAND_RISE) {
                return false;
            }
        }
        // Even waterfront buildings keep the majority of their main structure on dry land.
        return totalCols > 0 && wetCols * 3 <= totalCols;
    }

    /** Pier and farm field extend beyond the building bounds; they must not overwrite protected works or roads. */
    private static boolean outpostExtrasClear(Outpost outpost,List<RectInt> obstacles,Set<Cell> roadCells) {
        for(var intent:outpost.blocks()) {
            if(intent.onlyIfReplaceable() || intent.state().equals(BlockSpec.AIR)
                    || intent.owner().equals("road.outpost_entry")) continue;
            var p=intent.pos();
            if(roadCells.contains(new Cell(p.x(),p.z()))) return false;
            for(var box:obstacles) if(box.contains(p.x(),p.z())) return false;
        }
        return true;
    }

    private static boolean isWetSample(TerrainSurvey.Sample sample) {
        if (sample == null || !sample.valid()) return false;
        return !sample.dryCandidate() || sample.biome().map(RoadEndPlanner::isWaterBiome).orElse(false);
    }

    private static boolean isWaterBiome(Holder<Biome> holder) {
        if (holder == null) return false;
        if (VillagePredictor.waterBiome(holder)) return true;
        String path = biomePath(holder);
        return OCEAN_PATHS.contains(path) || RIVER_PATHS.contains(path);
    }

    private static boolean isOceanOrShoreBiome(Holder<Biome> holder) {
        if (holder == null) return false;
        if (holder.is(BiomeTags.IS_OCEAN) || holder.is(BiomeTags.IS_BEACH)) return true;
        String path = biomePath(holder);
        return OCEAN_PATHS.contains(path) || SHORE_PATHS.contains(path);
    }

    private static String biomePath(Holder<Biome> holder) {
        if (holder == null) return "";
        return holder.unwrapKey().map(k -> k.location().getPath()).orElse("");
    }

    private static boolean isForestBiome(String path) {
        return FOREST_PATHS.contains(path) || path.contains("forest") && !EDGE_FOREST_PATHS.contains(path)
                || path.contains("taiga") || path.contains("jungle");
    }

    private static boolean isEdgeForestBiome(String path) {
        return EDGE_FOREST_PATHS.contains(path) || path.contains("savanna");
    }

    private static boolean isRockyBiome(String path) {
        return ROCKY_PATHS.contains(path) || path.contains("peaks") || path.contains("badlands")
                || path.contains("hills") || path.contains("stony");
    }

    private static boolean dryPad(InterRoadPlanner.Session session, int x, int z) {
        int half = RoadRaster.STANDARD.street() / 2;
        for (int dz = -half; dz <= half; dz++) {
            for (int dx = -half; dx <= half; dx++) {
                if (session.portY(x + dx, z + dz).isEmpty()) return false;
            }
        }
        return true;
    }

    private static int snapToGrid(int v) {
        int step = PredictionGrid.STEP;
        int offset = step / 2;
        return Math.floorDiv(v - offset + step / 2, step) * step + offset;
    }

    private static Direction majorDirection(int dx, int dz) {
        return Math.abs(dx) >= Math.abs(dz)
                ? (dx >= 0 ? Direction.EAST : Direction.WEST)
                : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);
    }

    private static boolean angleClear(double angle, List<Double> existing) {
        double minRad = Math.toRadians(MIN_DIRECTION_GAP_DEG);
        for (double other : existing) {
            double diff = Math.abs(Math.atan2(Math.sin(angle - other), Math.cos(angle - other)));
            if (diff < minRad) return false;
        }
        return true;
    }

    private static boolean tooClose(GridPos p, List<RectInt> obstacles,
                                    List<InterRoadPlanner.Published> roads, int clearance) {
        var box = new RectInt(p.x() - clearance, p.x() + clearance + 1,
                p.z() - clearance, p.z() + clearance + 1);
        if (obstacles.stream().anyMatch(box::intersects)) return true;
        for (var road : roads) {
            for (var wp : road.waypoints()) {
                if (distance(p.x(), p.z(), wp.x(), wp.z()) < clearance) return true;
            }
        }
        return false;
    }

    private static void addRoadBoxes(InterRoadPlanner.Published road, List<RectInt> into) {
        var cells = CellSet.builder();
        for (var c : road.tiles().keySet()) cells.add(new RectInt(c.x(), c.x() + 1, c.z(), c.z() + 1));
        into.addAll(cells.build().rectangles());
    }

    private static double polylineLength(List<GridPos> path) {
        double len = 0;
        for (int i = 1; i < path.size(); i++) {
            len += distance(path.get(i).x(), path.get(i).z(), path.get(i - 1).x(), path.get(i - 1).z());
        }
        return len;
    }

    private static double distance(int x1, int z1, int x2, int z2) {
        return Math.hypot((double) x1 - x2, (double) z1 - z2);
    }
}
