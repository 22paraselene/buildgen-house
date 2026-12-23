package com.buildgen.plan;

import com.buildgen.config.RoomDimensionsConfig;
import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Turns a {@link BuildingBlueprint} plus a seed into one {@link RoomProgram}.
 * This class only selects: room sizes come from {@link RoomCatalog}, and which
 * rooms are required or optional comes from the blueprint, so a new building
 * function needs no new branch here.
 *
 * <p>Every decision comes from a named subseed, so the same seed reproduces the
 * same program. The default blueprint is the B1 house tuning.</p>
 */
public final class RoomProgramPolicy {
    private RoomProgramPolicy() {
    }

    public static RoomProgram choose(long rootSeed) {
        return choose(rootSeed, BuildingBlueprintRegistry.defaultBlueprint());
    }

    public static RoomProgram choose(long rootSeed, BuildingBlueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        int floorsRoll = percent(SeedResolver.derive(rootSeed, "program.floors"));
        int targetFloors = blueprint.chooseFloors(floorsRoll);
        int sizeRoll = percent(SeedResolver.derive(rootSeed, "program.size"));
        HouseSize size = blueprint.chooseSize(sizeRoll);
        return choose(rootSeed, blueprint, targetFloors, size);
    }

    /** Selects one floor-specific ground program while retaining the chosen size. */
    public static RoomProgram choose(
            long rootSeed, BuildingBlueprint blueprint, int targetFloors, HouseSize size) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(size, "size");

        List<RoomRequest> required = new ArrayList<>();
        for (BuildingBlueprint.RequiredRoomRule rule : blueprint.requiredRooms()) {
            if (rule.appliesTo(targetFloors)) {
                required.add(request(rule.type(), size, true, rule.configRoomId(),
                        rule.copyIndex(), rule.dimensions(), rule.publicSpace()));
            }
        }

        // Optional rules: the first applicable rule is tried first (the storage
        // room in the house blueprint), the rest are shuffled. This keeps the
        // per-seed program of the shipped blueprint identical to the pre-catalog
        // policy, whose optional list was "storage + shuffled rest"; the planner
        // re-shuffles the list, so leaving the historical order out would change
        // every seed's house. Weight 100 means "always, consume no roll".
        List<BuildingBlueprint.OptionalRoomRule> applicable = new ArrayList<>();
        for (BuildingBlueprint.OptionalRoomRule rule : blueprint.optionalRooms()) {
            if (rule.appliesTo(size) && rule.appliesTo(targetFloors)) {
                applicable.add(rule);
            }
        }
        StableRandom optionalRandom = new StableRandom(
                SeedResolver.derive(rootSeed, "program.optional")
                        ^ Long.rotateLeft(SeedResolver.derive(rootSeed, "program"), 17));
        if (applicable.size() > 1) {
            optionalRandom.shuffle(applicable.subList(1, applicable.size()));
        }
        List<RoomRequest> optional = new ArrayList<>();
        for (BuildingBlueprint.OptionalRoomRule rule : applicable) {
            if (rule.chance() == 100) {
                for (int copy = 0; copy < rule.maxCount(); copy++) {
                    optional.add(request(rule.type(), size, false,
                            rule.configRoomId(), copy, rule.dimensions(), rule.publicSpace()));
                }
                continue;
            }
            for (int copy = 0; copy < rule.maxCount(); copy++) {
                    if (optionalRandom.nextInt(100) < rule.chance()) {
                        optional.add(request(rule.type(), size, false,
                                rule.configRoomId(), copy, rule.dimensions(), rule.publicSpace()));
                }
            }
        }
        return new RoomProgram(
                targetFloors, size, blueprint.storeyHeight(), required, optional);
    }

    private static int percent(long derivedSeed) {
        return (int) Math.floorMod(derivedSeed, 100L);
    }

    private static RoomRequest request(
            RoomType type, HouseSize size, boolean required,
            String configRoomId, int copyIndex, RoomDimensionsConfig dimensions,
            Boolean publicSpace) {
        RoomDimensions target;
        RoomSpec spec;
        if (dimensions == null) {
            target = RoomCatalog.DEFAULT.target(type, size);
            spec = RoomCatalog.DEFAULT.spec(type, size);
        } else {
            target = dimensions.target(type, size);
            spec = dimensions.spec(type, size, publicSpace);
        }
        if (publicSpace != null && dimensions == null) {
            spec = new RoomSpec(spec.type(), spec.minWidth(), spec.minHeight(), publicSpace);
        }
        return new RoomRequest(
                type, spec, target.width(), target.height(),
                required, configRoomId, copyIndex);
    }
}
