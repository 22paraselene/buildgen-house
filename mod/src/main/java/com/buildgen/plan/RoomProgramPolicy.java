package com.buildgen.plan;

import com.buildgen.config.RoomDimensionsConfig;
import com.buildgen.config.RoomRoofProfile;
import com.buildgen.config.LayoutConfig;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;

/** Layout attempts share one request per room instance; placement never redraws its size. */
public final class RoomProgramPolicy {
    private RoomProgramPolicy() {}

    public static RoomProgram choose(long rootSeed) {
        return choose(rootSeed, BuildingBlueprintRegistry.defaultBlueprint());
    }

    public static RoomProgram choose(long rootSeed, BuildingBlueprint blueprint) {
        return choose(rootSeed, blueprint, LayoutConfig.Mode.ORGANIC);
    }

    static RoomProgram choose(long rootSeed, BuildingBlueprint blueprint, LayoutConfig.Mode mode) {
        int roll = Math.floorMod(SeedResolver.derive(rootSeed, "program.floors"), 100);
        return choose(rootSeed, blueprint, blueprint.chooseFloors(roll), mode);
    }

    static RoomProgram choose(long rootSeed, BuildingBlueprint blueprint, LayoutConfig layout) {
        if (layout.composed()) {
            var requests = blueprint.requiredRooms().stream().map(rule -> {
                var size = composedDimensions(blueprint, rule.configRoomId(), layout).getFirst().target();
                return request(rule.type(), true, rule.configRoomId(), rule.copyIndex(), size, rule.publicSpace());
            }).toList();
            return new RoomProgram(1, blueprint.storeyHeight(), requests, List.of());
        }
        int roll = Math.floorMod(SeedResolver.derive(rootSeed, "program.floors"), 100);
        return choose(rootSeed, blueprint, blueprint.chooseFloors(roll), layout.mode(), layout.bays());
    }

    public static RoomProgram choose(long seed, BuildingBlueprint blueprint, int floors) {
        return choose(seed, blueprint, floors, LayoutConfig.Mode.ORGANIC);
    }

    static RoomProgram choose(long seed, BuildingBlueprint blueprint, int floors, LayoutConfig.Mode mode) {
        return choose(seed, blueprint, floors, mode, null);
    }

    private static RoomProgram choose(long seed, BuildingBlueprint blueprint, int floors, LayoutConfig.Mode mode,
            com.buildgen.config.BayLayout bays) {
        boolean axial = mode == LayoutConfig.Mode.AXIAL;
        List<RoomRequest> required = new ArrayList<>();
        for (var rule : blueprint.requiredRooms()) {
            if (rule.appliesTo(floors)) {
                RoomDimensionsConfig dimensions = roofDimensions(rule.dimensions(),
                        blueprint.roof(), rule.configRoomId(), bays);
                addGround(required, seed, rule.type(), true, rule.configRoomId(),
                        rule.copyIndex(), dimensions, rule.publicSpace(), axial);
            }
        }
        var applicable = new ArrayList<BuildingBlueprint.OptionalRoomRule>();
        for (var rule : blueprint.optionalRooms()) {
            if (rule.appliesTo(floors)) applicable.add(rule);
        }
        StableRandom random = new StableRandom(SeedResolver.derive(seed, "program.optional")
                ^ Long.rotateLeft(SeedResolver.derive(seed, "program"), 17));
        if (applicable.size() > 1) random.shuffle(applicable.subList(1, applicable.size()));
        List<RoomRequest> optional = new ArrayList<>();
        for (var rule : applicable) {
            for (int copy = 0; copy < rule.maxCount(); copy += axial ? 2 : 1) {
                if (rule.chance() == 100 || random.nextInt(100) < rule.chance()) {
                    addGround(optional, seed, rule.type(), false, rule.configRoomId(),
                            copy, rule.dimensions(), rule.publicSpace(), axial);
                    if (axial && copy + 1 < rule.maxCount()) {
                        addGround(optional, seed, rule.type(), false, rule.configRoomId(),
                                copy + 1, rule.dimensions(), rule.publicSpace(), true);
                    }
                }
            }
        }
        return new RoomProgram(floors, blueprint.storeyHeight(), required, optional);
    }

    private static RoomDimensionsConfig roofDimensions(RoomDimensionsConfig dimensions,
            com.buildgen.config.RoofConfig config, String roomId, com.buildgen.config.BayLayout bays) {
        return roofDimensions(dimensions, config, roomId, bays, true, 0);
    }

    private static RoomDimensionsConfig roofDimensions(RoomDimensionsConfig dimensions,
            com.buildgen.config.RoofConfig config, String roomId, com.buildgen.config.BayLayout bays, boolean required,
            int aisleStep) {
        RoomRoofProfile roof = config.rooms().get(roomId);
        RoomRoofProfile.Sequence selected = roof == null ? null : roof.sequence();
        if (roof == null) {
            for (var piece : config.pieces().values()) {
                if (piece.part() == com.buildgen.config.RoofConfig.Part.FULL
                        && piece.rooms().equals(List.of(roomId))) {
                    roof = config.profile(piece.profile());
                    selected = piece.sequence() == null ? roof.sequence() : piece.sequence();
                    break;
                }
            }
        }
        boolean bayMember = bays != null && (bays.host().equals(roomId) || bays.sides().contains(roomId));
        if (roof == null && !bayMember) return dimensions;
        List<RoomDimensionsConfig.Choice> legal = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        for (var choice : dimensions.choices()) {
            RoomDimensions size = choice.target();
            String gap = bayMember ? bays.lengthGap(size.height() + 2L) : null;
            if (gap == null && roof != null) gap = roof.dimensionGap(size, selected, bayMember ? bays.step() : aisleStep);
            if (gap == null) legal.add(choice);
            else gaps.add(size.width() + "×" + size.height() + ": " + gap);
        }
        if (legal.isEmpty()) {
            if (!required) return null;
            throw new PlanValidationException("roof_rooms", "roof.rooms." + roomId
                    + " has no compatible room dimensions: " + String.join("; ", gaps));
        }
        return gaps.isEmpty() ? dimensions : new RoomDimensionsConfig(legal);
    }

    static List<RoomDimensionsConfig.Choice> composedDimensions(BuildingBlueprint blueprint,
            String roomId, LayoutConfig layout) {
        var dimensions = blueprint.requiredRooms().stream().filter(room -> room.configRoomId().equals(roomId))
                .map(BuildingBlueprint.RequiredRoomRule::dimensions).findFirst().orElseGet(() -> blueprint.optionalRooms().stream()
                        .filter(room -> room.configRoomId().equals(roomId)).map(BuildingBlueprint.OptionalRoomRule::dimensions)
                        .findFirst().orElseThrow());
        return roofDimensions(dimensions, blueprint.roof(), roomId, layout.bays(), true, aisleStep(layout, roomId)).choices();
    }

    static RoomRequest composedOptional(BuildingBlueprint.OptionalRoomRule rule, RoomDimensions size) {
        return request(rule.type(), false, rule.configRoomId(), 0, size, rule.publicSpace());
    }

    static List<RoomDimensionsConfig.Choice> optionalCompositionDimensions(BuildingBlueprint blueprint,
            BuildingBlueprint.OptionalRoomRule rule, LayoutConfig layout) {
        var allowed = roofDimensions(rule.dimensions(), blueprint.roof(), rule.configRoomId(), null, false,
                aisleStep(layout, rule.configRoomId()));
        return allowed == null ? List.of() : allowed.choices();
    }

    private static int aisleStep(LayoutConfig layout, String id) {
        return layout.aisles() != null && layout.aisles().hosts().stream().anyMatch(host -> host.room().equals(id))
                ? layout.aisles().arcade().step() : 0;
    }

    private static void addGround(List<RoomRequest> requests, long seed, RoomType type,
            boolean required, String id, int copy, RoomDimensionsConfig dimensions,
            Boolean publicSpace, boolean axial) {
        // BuildingConfig expands copies in order. A pair has one dimension roll.
        if (axial && copy % 2 == 1 && !requests.isEmpty()) {
            RoomRequest first = requests.getLast();
            if (first.configRoomId().equals(id) && first.copyIndex() == copy - 1) {
                requests.add(new RoomRequest(type, first.spec(), first.targetWidth(),
                        first.targetHeight(), required, id, copy));
                return;
            }
        }
        requests.add(request(seed, false, type, required, id, copy, dimensions, publicSpace));
    }

    static RoomRequest request(long seed, boolean upper, RoomType type, boolean required,
            String id, int copy, RoomDimensionsConfig dimensions, Boolean publicSpace) {
        String scope = upper ? "rooms.upper." : "rooms.ground.";
        RoomDimensions target = dimensions.choose(seed, scope + id + "." + copy + ".dimensions");
        return request(type, required, upper ? "upper_" + id : id, copy, target, publicSpace);
    }

    private static RoomRequest request(RoomType type, boolean required, String id, int copy,
            RoomDimensions target, Boolean publicSpace) {
        // A smaller usable remainder is allowed after a bite, not as a substitute initial roll.
        RoomSpec spec = new RoomSpec(type, Math.min(2, target.width()), Math.min(2, target.height()),
                publicSpace == null ? type.publicSpace() : publicSpace);
        return new RoomRequest(type, spec, target.width(), target.height(), required,
                id, copy);
    }
}
