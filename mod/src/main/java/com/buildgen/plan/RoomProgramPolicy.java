package com.buildgen.plan;

import com.buildgen.config.RoomDimensionsConfig;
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
        int roll = Math.floorMod(SeedResolver.derive(rootSeed, "program.floors"), 100);
        return choose(rootSeed, blueprint, blueprint.chooseFloors(roll));
    }

    public static RoomProgram choose(long seed, BuildingBlueprint blueprint, int floors) {
        List<RoomRequest> required = new ArrayList<>();
        for (var rule : blueprint.requiredRooms()) {
            if (rule.appliesTo(floors)) {
                required.add(request(seed, false, rule.type(), true, rule.configRoomId(),
                        rule.copyIndex(), rule.dimensions(), rule.publicSpace()));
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
            for (int copy = 0; copy < rule.maxCount(); copy++) {
                if (rule.chance() == 100 || random.nextInt(100) < rule.chance()) {
                    optional.add(request(seed, false, rule.type(), false, rule.configRoomId(),
                            copy, rule.dimensions(), rule.publicSpace()));
                }
            }
        }
        return new RoomProgram(floors, blueprint.storeyHeight(), required, optional);
    }

    static RoomRequest request(long seed, boolean upper, RoomType type, boolean required,
            String id, int copy, RoomDimensionsConfig dimensions, Boolean publicSpace) {
        String scope = upper ? "rooms.upper." : "rooms.ground.";
        RoomDimensions target = dimensions.choose(seed, scope + id + "." + copy + ".dimensions");
        // A smaller usable remainder is allowed after a bite, not as a substitute initial roll.
        RoomSpec spec = new RoomSpec(type, Math.min(2, target.width()), Math.min(2, target.height()),
                publicSpace == null ? type.publicSpace() : publicSpace);
        return new RoomRequest(type, spec, target.width(), target.height(), required,
                upper ? "upper_" + id : id, copy);
    }
}
