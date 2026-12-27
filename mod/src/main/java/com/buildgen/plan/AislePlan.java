package com.buildgen.plan;

import com.buildgen.config.RoomRoofProfile;
import java.util.List;

/** Shared-wall finish and matching continuous low roof, anchored to actual rooms. */
record AislePlan(BayPlan bays, RoomRoofProfile profile, int absoluteBaseOffset) {
    List<BayPlan.Wall> walls() { return bays.walls(); }
}
