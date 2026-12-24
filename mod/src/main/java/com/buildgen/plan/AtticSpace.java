package com.buildgen.plan;

import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Top ceiling snapshot. Keep roof-piece identity independent of connectivity. */
record AtticSpace(Map<RoofPlan.Column, Column> columns, List<CellSet> regions) {
    record Column(RoofPlan.Piece piece, int clearance, int region, boolean step) {}

    static AtticSpace of(RoofPlan roof, Map<GridPos, String> owners, int floor) {
        return of(roof, owners, floor, CellSet.of(), CellSet.of());
    }

    static AtticSpace of(RoofPlan roof, Map<GridPos, String> owners, int floor,
            CellSet trim, CellSet steps) {
        Map<RoofPlan.Column, Column> columns = new HashMap<>();
        CellSet.Builder standing = CellSet.builder();
        for (var entry : roof.cells().entrySet()) {
            RoofPlan.Column pos = entry.getKey();
            int x = pos.x(), z = pos.z();
            RoofPlan.RoofCell surface = entry.getValue();
            RoofPlan.Piece piece = surface.owner();
            if (piece == null || !piece.rect().contains(x, z)
                    || !(trim.contains(x, z)
                    || owners.getOrDefault(new GridPos(x, floor, z), "").startsWith("ceiling."))) {
                continue;
            }
            RoofPlan.RoofCell lower = roof.underRoofs().get(pos);
            int limit = lower == null ? surface.y() : Math.min(surface.y(), lower.y());
            // A half-step needs two clear whole cells above its occupied row.
            boolean step = steps.contains(x, z);
            int clearance = step ? 1 : 0;
            while (floor + clearance + 1 < limit
                    && !owners.containsKey(new GridPos(x, floor + clearance + 1, z))) {
                clearance++;
            }
            if (clearance > 0 && (!step || clearance >= 3)) {
                columns.put(pos, new Column(piece, clearance, -1, step));
                if (clearance >= 2) {
                    standing.add(new RectInt(x, x + 1, z, z + 1));
                }
            }
        }
        List<CellSet> regions = standing.build().components4();
        for (int i = 0; i < regions.size(); i++) {
            for (CellSet.Cell cell : regions.get(i)) {
                var pos = new RoofPlan.Column(cell.x(), cell.z());
                Column column = columns.get(pos);
                columns.put(pos, new Column(column.piece(), column.clearance(), i, column.step()));
            }
        }
        return new AtticSpace(Map.copyOf(columns), regions);
    }
}
