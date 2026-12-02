package com.buildgen.plan;

import com.buildgen.seed.SeedResolver;
import java.util.ArrayList;
import java.util.List;

/**
 * Current B1 tuning policy. Floor weights are 50/40/10 and SMALL/MEDIUM is
 * 55/45; these are not final product semantics and may be overridden by a style
 * profile later. Every decision comes from a named subseed.
 */
public final class RoomProgramPolicy {
    private RoomProgramPolicy() {
    }

    public static RoomProgram choose(long rootSeed) {
        long programSeed = SeedResolver.derive(rootSeed, "program");
        long floorsSeed = SeedResolver.derive(rootSeed, "program.floors");
        long sizeSeed = SeedResolver.derive(rootSeed, "program.size");
        long optionalSeed = SeedResolver.derive(rootSeed, "program.optional");
        long storeySeed = SeedResolver.derive(rootSeed, "program.storey");

        int floorsRoll = (int) Math.floorMod(floorsSeed, 100L);
        int targetFloors = floorsRoll < 50 ? 1 : floorsRoll < 90 ? 2 : 3;

        // Five or six rows per storey including the floor slab; clear height is
        // one row less, so a storey is never taller than the user's 5~6 rule.
        int storeyHeight = 5 + (int) Math.floorMod(storeySeed, 2L);

        HouseSize size = Math.floorMod(sizeSeed, 100L) < 55
                ? HouseSize.SMALL
                : HouseSize.MEDIUM;

        List<RoomRequest> required = new ArrayList<>();
        required.add(request(RoomType.LIVING, size, true));
        required.add(request(RoomType.KITCHEN, size, true));
        required.add(request(RoomType.BATHROOM, size, true));
        required.add(request(RoomType.BEDROOM, size, true));

        List<RoomType> optionalTypes = new ArrayList<>();
        optionalTypes.add(RoomType.DINING);
        optionalTypes.add(RoomType.STUDY);
        if (size == HouseSize.MEDIUM) {
            optionalTypes.add(RoomType.BEDROOM);
        }
        StableRandom random = new StableRandom(optionalSeed ^ Long.rotateLeft(programSeed, 17));
        random.shuffle(optionalTypes);

        List<RoomRequest> optional = new ArrayList<>();
        optional.add(request(RoomType.STORAGE, size, false));
        for (RoomType type : optionalTypes) {
            optional.add(request(type, size, false));
        }
        return new RoomProgram(targetFloors, size, storeyHeight, required, optional);
    }

    private static RoomRequest request(RoomType type, HouseSize size, boolean required) {
        RoomDimensions target = GroundFloorSizing.target(type, size);
        return new RoomRequest(
                type,
                GroundFloorSizing.spec(type, size),
                target.width(),
                target.height(),
                required);
    }
}