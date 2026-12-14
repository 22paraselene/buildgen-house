package com.buildgen.plan;

import com.buildgen.config.GableWindowRule;
import com.buildgen.config.RoofConfig;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Registered roof implementations. A building config names one id; unknown ids
 * fail at config load, and this is the only place production code dispatches a
 * roof kind. The current registry contains only {@code default}.
 */
public final class RoofCatalog {
    public static final String DEFAULT = "default";

    public record RoofRequest(
            List<RoomPlan> rooms,
            CellSet structural,
            CellSet atticHoles,
            int wallTopY,
            long rootSeed,
            RectInt extraRoomBounds,
            CellSet gableWalls,
            GableWindowRule gableWindows) {
        public RoofRequest {
            Objects.requireNonNull(rooms, "rooms");
            Objects.requireNonNull(structural, "structural");
            Objects.requireNonNull(atticHoles, "atticHoles");
            Objects.requireNonNull(gableWindows, "gableWindows");
        }
    }

    private interface Implementation {
        RoofPlan generate(RoofRequest request);
    }

    private static final Map<String, Implementation> IMPLEMENTATIONS = Map.of(
            DEFAULT, request -> RoofGenerator.generateRectangular(
                    request.rooms(), request.structural(), request.atticHoles(),
                    request.wallTopY(), request.rootSeed(), request.extraRoomBounds(),
                    request.gableWalls(), request.gableWindows()));

    private RoofCatalog() {
    }

    public static RoofPlan generate(RoofConfig config, RoofRequest request) {
        Objects.requireNonNull(config, "config");
        Implementation implementation = IMPLEMENTATIONS.get(config.kind());
        if (implementation == null) {
            throw new IllegalArgumentException("unknown roof kind: " + config.kind());
        }
        return implementation.generate(request);
    }

    public static boolean supports(String kind) {
        return IMPLEMENTATIONS.containsKey(kind);
    }

    public static java.util.Set<String> kinds() {
        return IMPLEMENTATIONS.keySet();
    }
}
