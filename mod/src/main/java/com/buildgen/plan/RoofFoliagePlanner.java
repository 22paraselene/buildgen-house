package com.buildgen.plan;

import com.buildgen.config.RoofFoliageProfile;
import com.buildgen.plan.RoofFoliagePlan.Leaf;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.Direction;

/** Smooth two-parameter coverage over the real roof height field. */
final class RoofFoliagePlanner {
    private static final double TWO_PI = Math.PI * 2.0;

    private RoofFoliagePlanner() {
    }

    static RoofFoliagePlan plan(
            RoofPlan topRoof,
            RoofPlan lowerRoof,
            RoofSurfaceIndex roofSurfaces,
            RoofFoliageProfile profile,
            long seed,
            Set<Long> excludedColumns) {
        return plan(topRoof, lowerRoof, roofSurfaces, profile, seed,
                excludedColumns, Set.of());
    }

    static RoofFoliagePlan plan(
            RoofPlan topRoof,
            RoofPlan lowerRoof,
            RoofSurfaceIndex roofSurfaces,
            RoofFoliageProfile profile,
            long seed,
            Set<Long> excludedColumns,
            Set<Long> junctionColumns) {
        return plan(topRoof, lowerRoof, roofSurfaces, profile, seed,
                excludedColumns, junctionColumns, List.of());
    }

    static RoofFoliagePlan plan(
            RoofPlan topRoof,
            RoofPlan lowerRoof,
            RoofSurfaceIndex roofSurfaces,
            RoofFoliageProfile profile,
            long seed,
            Set<Long> excludedColumns,
            Set<Long> junctionColumns,
            List<RoofPlan> annexRoofs) {
        Objects.requireNonNull(topRoof, "topRoof");
        Objects.requireNonNull(roofSurfaces, "roofSurfaces");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(excludedColumns, "excludedColumns");
        Objects.requireNonNull(junctionColumns, "junctionColumns");
        Objects.requireNonNull(annexRoofs, "annexRoofs");
        List<Surface> surfaces = visibleSurfaces(topRoof, lowerRoof, annexRoofs, roofSurfaces,
                profile.surfaces().lowerRoof(), profile.surfaces().annex(), excludedColumns);
        int eligible = surfaces.size();
        if (surfaces.isEmpty() || profile.coverage().density() == 0) {
            return new RoofFoliagePlan(List.of(), eligible, 0, 0);
        }

        List<Surface> ranked = surfaces.stream()
                .map(surface -> surface.withScore(score(
                        surface, profile.coverage(), seed, junctionColumns)))
                .sorted(Comparator.comparingDouble(Surface::score).reversed()
                        .thenComparingInt(surface -> surface.column().x())
                        .thenComparingInt(surface -> surface.column().z()))
                .toList();
        int target = Math.min(ranked.size(),
                (int) Math.round(ranked.size() * profile.coverage().density() / 100.0));
        CellSet.Builder selectedBuilder = CellSet.builder();
        Map<Long, Surface> selectedByColumn = new HashMap<>();
        for (int i = 0; i < target; i++) {
            Surface surface = ranked.get(i);
            selectedBuilder.addCell(surface.column().x(), surface.column().z());
            selectedByColumn.put(CellSet.columnKey(surface.column().x(), surface.column().z()),
                    surface);
        }
        CellSet selectedCells = selectedBuilder.build();

        List<Leaf> leaves = new ArrayList<>();
        List<Selected> selected = new ArrayList<>();
        int cluster = 0;
        for (CellSet component : selectedCells.components4()) {
            if (component.size() < profile.coverage().minClusterSize()) {
                continue;
            }
            cluster++;
            List<Surface> members = new ArrayList<>();
            for (CellSet.Cell cell : component) {
                members.add(selectedByColumn.get(CellSet.columnKey(cell.x(), cell.z())));
            }
            Surface accentCenter = accentCenter(members, profile, seed, cluster);
            for (Surface surface : members) {
                boolean accent = accentCenter != null && distance(surface, accentCenter)
                        <= profile.accents().patchScale();
                Leaf leaf = new Leaf(surface.column().x(), surface.cell().y() + 1,
                        surface.column().z(), cluster, accent, RoofFoliagePlan.Kind.CANOPY);
                leaves.add(leaf);
                selected.add(new Selected(surface, leaf));
            }
        }
        int canopyCount = leaves.size();
        if (profile.drape().enabled() && profile.drape().chance() > 0
                && profile.drape().maxLength() > 0) {
            addDrapes(leaves, selected, roofSurfaces, profile.drape(), seed);
        }
        return new RoofFoliagePlan(leaves, eligible, canopyCount, cluster);
    }

    private static List<Surface> visibleSurfaces(
            RoofPlan topRoof,
            RoofPlan lowerRoof,
            List<RoofPlan> annexRoofs,
            RoofSurfaceIndex index,
            boolean includeLower,
            boolean includeAnnex,
            Set<Long> excluded) {
        List<RoofPlan> roofs = new ArrayList<>();
        roofs.add(topRoof);
        if (includeLower && lowerRoof != null) {
            roofs.add(lowerRoof);
        }
        if (includeAnnex) {
            roofs.addAll(annexRoofs);
        }
        List<Surface> out = new ArrayList<>();
        for (RoofPlan roof : roofs) {
            Map<RoofPlan.Column, RoofPlan.RoofCell> visible = new LinkedHashMap<>();
            for (Map<RoofPlan.Column, RoofPlan.RoofCell> layer
                    : List.of(roof.underRoofs(), roof.cells())) {
                for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : layer.entrySet()) {
                    visible.merge(entry.getKey(), entry.getValue(),
                            (a, b) -> b.y() >= a.y() ? b : a);
                }
            }
            for (Map.Entry<RoofPlan.Column, RoofPlan.RoofCell> entry : visible.entrySet()) {
                RoofPlan.Column column = entry.getKey();
                RoofPlan.RoofCell cell = entry.getValue();
                if (excluded.contains(CellSet.columnKey(column.x(), column.z()))
                        || index.surfaceY(column.x(), column.z()).orElse(Integer.MIN_VALUE)
                        != cell.y()) {
                    continue;
                }
                int piece = cell.owner() == null ? -1 : roof.pieces().indexOf(cell.owner());
                out.add(new Surface(roof, column, cell, piece,
                        roofJunction(roof, visible, column, cell), 0.0));
            }
        }
        out.sort(Comparator.comparingInt((Surface surface) -> surface.column().x())
                .thenComparingInt(surface -> surface.column().z()));
        return out;
    }

    private static boolean roofJunction(
            RoofPlan roof,
            Map<RoofPlan.Column, RoofPlan.RoofCell> visible,
            RoofPlan.Column column,
            RoofPlan.RoofCell cell) {
        if (cell.role() == RoofPlan.Role.VALLEY || cell.role() == RoofPlan.Role.SOLID
                || roof.underRoofs().containsKey(column)) {
            return true;
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            RoofPlan.RoofCell neighbour = visible.get(new RoofPlan.Column(
                    column.x() + side.getStepX(), column.z() + side.getStepZ()));
            if (neighbour != null && cell.owner() != null && neighbour.owner() != null
                    && !cell.owner().equals(neighbour.owner())) {
                return true;
            }
        }
        return false;
    }

    private static double score(
            Surface surface, RoofFoliageProfile.Coverage coverage, long seed,
            Set<Long> junctionColumns) {
        RoofPlan.Piece piece = surface.pieceIndex() >= 0
                ? surface.cell().owner() : null;
        RoofPlan.RidgeAxis axis = piece == null ? RoofPlan.RidgeAxis.X : piece.ridgeAxis();
        double u = axis == RoofPlan.RidgeAxis.X ? surface.column().x() : surface.column().z();
        double v = axis == RoofPlan.RidgeAxis.X ? surface.column().z() : surface.column().x();
        double edge = 0.5;
        if (piece != null && piece.halfSpan() > 0.0) {
            edge = Math.min(1.0, Math.abs(v - piece.ridgeLine()) / piece.halfSpan());
        }
        double roleWeight = coverage.ridgeWeight()
                + (coverage.eaveWeight() - coverage.ridgeWeight()) * edge;
        double organic = fbm(u, v, coverage.clusterScale(), seed);
        double phase = hash01(seed, 9109, 41) * TWO_PI;
        double wave = 0.5 + 0.5 * Math.sin(
                u * TWO_PI / Math.max(1.0, coverage.clusterScale() * 1.5)
                        + phase + v / (coverage.clusterScale() * 3.0));
        double regularity = coverage.regularity();
        if (piece != null) {
            double u0 = axis == RoofPlan.RidgeAxis.X ? piece.rect().x0() : piece.rect().z0();
            double u1 = axis == RoofPlan.RidgeAxis.X ? piece.rect().x1() - 1 : piece.rect().z1() - 1;
            double endDistance = Math.min(Math.abs(u - u0), Math.abs(u - u1));
            regularity *= Math.min(1.0, endDistance / 2.0);
        }
        if (gableOutward(surface) != null) {
            regularity *= 0.2;
        }
        boolean junction = surface.junction() || junctionColumns.contains(
                CellSet.columnKey(surface.column().x(), surface.column().z()));
        return ((1.0 - regularity) * organic + regularity * wave) * roleWeight
                * (junction ? coverage.junctionWeight() : 1.0);
    }

    private static double fbm(double x, double z, double scale, long seed) {
        double sum = 0.0;
        double weights = 0.0;
        double amplitude = 1.0;
        double frequency = 1.0;
        for (int octave = 0; octave < 3; octave++) {
            sum += amplitude * valueNoise(x * frequency, z * frequency,
                    Math.max(0.75, scale / frequency), seed + octave * 0x9E3779B97F4A7C15L);
            weights += amplitude;
            amplitude *= 0.5;
            frequency *= 2.0;
        }
        return sum / weights;
    }

    private static double valueNoise(double x, double z, double scale, long seed) {
        double sx = x / scale;
        double sz = z / scale;
        int x0 = (int) Math.floor(sx);
        int z0 = (int) Math.floor(sz);
        double tx = smooth(sx - x0);
        double tz = smooth(sz - z0);
        double a = hash01(seed, x0, z0);
        double b = hash01(seed, x0 + 1, z0);
        double c = hash01(seed, x0, z0 + 1);
        double d = hash01(seed, x0 + 1, z0 + 1);
        return lerp(lerp(a, b, tx), lerp(c, d, tx), tz);
    }

    private static double smooth(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double hash01(long seed, int x, int z) {
        long value = seed + x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL;
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return (value >>> 11) * 0x1.0p-53;
    }

    private static Surface accentCenter(
            List<Surface> members, RoofFoliageProfile profile, long seed, int cluster) {
        if (profile.accents().blocks() == null || profile.accents().chance() <= 0) {
            return null;
        }
        long rollSeed = SeedResolver.derive(seed, "components.roof_foliage.accent." + cluster);
        if (new StableRandom(rollSeed).nextInt(100) >= profile.accents().chance()) {
            return null;
        }
        double centerX = members.stream().mapToInt(s -> s.column().x()).average().orElse(0.0);
        double centerZ = members.stream().mapToInt(s -> s.column().z()).average().orElse(0.0);
        return members.stream().min(Comparator.<Surface>comparingDouble(surface -> {
                    double dx = surface.column().x() - centerX;
                    double dz = surface.column().z() - centerZ;
                    return dx * dx + dz * dz;
                })
                .thenComparingInt(surface -> surface.column().x())
                .thenComparingInt(surface -> surface.column().z())).orElseThrow();
    }

    private static double distance(Surface a, Surface b) {
        int dx = a.column().x() - b.column().x();
        int dz = a.column().z() - b.column().z();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static void addDrapes(
            List<Leaf> leaves,
            List<Selected> selected,
            RoofSurfaceIndex index,
            RoofFoliageProfile.Drape drape,
            long seed) {
        Map<RunKey, List<Selected>> runs = new LinkedHashMap<>();
        for (Selected item : selected) {
            RoofPlan.RoofCell cell = item.surface().cell();
            if (cell.role() != RoofPlan.Role.EAVE
                    && cell.role() != RoofPlan.Role.GABLE_OVERHANG) {
                continue;
            }
            Direction outward = outward(item.surface());
            if (outward == null) {
                continue;
            }
            int line = outward.getAxis() == Direction.Axis.X
                    ? item.surface().column().x() : item.surface().column().z();
            RunKey key = new RunKey(item.surface().pieceIndex(), outward, line);
            runs.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
        }
        List<Map.Entry<RunKey, List<Selected>>> ordered = new ArrayList<>(runs.entrySet());
        ordered.sort(Map.Entry.comparingByKey(Comparator
                .comparingInt(RunKey::piece)
                .thenComparingInt(RunKey::line)
                .thenComparing(key -> key.outward().getSerializedName())));
        Map<Position, Leaf> written = new HashMap<>();
        for (Map.Entry<RunKey, List<Selected>> entry : ordered) {
            RunKey key = entry.getKey();
            List<Selected> run = entry.getValue();
            run.sort(Comparator.comparingInt((Selected item) -> tangent(item, key.outward()))
                    .thenComparingInt(item -> item.surface().column().x())
                    .thenComparingInt(item -> item.surface().column().z()));
            long runSeed = SeedResolver.derive(seed, "components.roof_foliage.drape."
                    + key.piece() + "." + key.outward().getSerializedName() + "." + key.line());
            StableRandom random = new StableRandom(runSeed);
            if (random.nextInt(100) >= drape.chance()) {
                continue;
            }
            int indexInRun = 0;
            while (indexInRun < run.size()) {
                Selected center = run.get(indexInRun);
                int length = 1 + random.nextInt(drape.maxLength());
                addDrape(leaves, center, length, index, written);
                int endTangent = tangent(center, key.outward());
                if (indexInRun + 1 < run.size()
                        && tangent(run.get(indexInRun + 1), key.outward()) == endTangent + 1
                        && random.nextInt(100) < 45) {
                    Selected next = run.get(indexInRun + 1);
                    addDrape(leaves, next, Math.max(1, length - random.nextInt(2)), index, written);
                    endTangent++;
                }
                while (indexInRun < run.size()
                        && tangent(run.get(indexInRun), key.outward())
                        <= endTangent + drape.minGap()) {
                    indexInRun++;
                }
            }
        }
    }

    private static void addDrape(
            List<Leaf> leaves,
            Selected parent,
            int length,
            RoofSurfaceIndex index,
            Map<Position, Leaf> written) {
        Direction outward = outward(parent.surface());
        if (outward == null) {
            return;
        }
        int x = parent.surface().column().x() + outward.getStepX();
        int z = parent.surface().column().z() + outward.getStepZ();
        int startY = parent.leaf().y() - 1;
        for (int step = 0; step < length; step++) {
            int y = startY - step;
            int surface = index.surfaceY(x, z).orElse(Integer.MIN_VALUE);
            if (surface != Integer.MIN_VALUE && y <= surface + 1) {
                break;
            }
            Position position = new Position(x, y, z);
            if (written.containsKey(position)) {
                continue;
            }
            Leaf leaf = new Leaf(x, y, z, parent.leaf().cluster(), parent.leaf().accent(),
                    RoofFoliagePlan.Kind.DRAPE, step == 0);
            leaves.add(leaf);
            written.put(position, leaf);
        }
    }

    private static int tangent(Selected item, Direction outward) {
        return outward.getAxis() == Direction.Axis.X
                ? item.surface().column().z() : item.surface().column().x();
    }

    /** Gable eaves inherit the slope facing, so their outside must come from the piece end. */
    private static Direction outward(Surface surface) {
        Direction gable = gableOutward(surface);
        if (gable != null) {
            return gable;
        }
        return surface.cell().facing() == null ? null : surface.cell().facing().getOpposite();
    }

    private static Direction gableOutward(Surface surface) {
        for (RoofPlan.Piece piece : surface.roof().pieces()) {
            RectInt rect = piece.rect();
            int x = surface.column().x();
            int z = surface.column().z();
            if (piece.ridgeAxis() == RoofPlan.RidgeAxis.X) {
                if (z < rect.z0() || z >= rect.z1()) {
                    continue;
                }
                if (x == rect.x0() || x == rect.x0() - 1) {
                    return Direction.WEST;
                }
                if (x == rect.x1() - 1 || x == rect.x1()) {
                    return Direction.EAST;
                }
            } else {
                if (x < rect.x0() || x >= rect.x1()) {
                    continue;
                }
                if (z == rect.z0() || z == rect.z0() - 1) {
                    return Direction.NORTH;
                }
                if (z == rect.z1() - 1 || z == rect.z1()) {
                    return Direction.SOUTH;
                }
            }
        }
        return null;
    }

    private static CellSet unit(RoofPlan.Column column) {
        return CellSet.of(new RectInt(column.x(), column.x() + 1,
                column.z(), column.z() + 1));
    }

    private record Surface(
            RoofPlan roof, RoofPlan.Column column, RoofPlan.RoofCell cell,
            int pieceIndex, boolean junction, double score) {
        Surface withScore(double value) {
            return new Surface(roof, column, cell, pieceIndex, junction, value);
        }
    }

    private record Selected(Surface surface, Leaf leaf) {
    }

    private record RunKey(int piece, Direction outward, int line) {
    }

    private record Position(int x, int y, int z) {
    }
}
