package com.buildgen.config;

/**
 * Direction of one token in the placement frame. The vocabulary is shared by
 * building components and room templates: {@code INTO_ROOM} is the placement
 * inward direction (away from the wall), {@code TOWARD_WALL} its opposite, and
 * the tangent pair follows the placement tangent.
 *
 * <p>Legacy component frame names map onto it because every placement keeps
 * {@code glyphNorth = inward.opposite}: north is {@code TOWARD_WALL}, south is
 * {@code INTO_ROOM}, east is {@code ALONG_TANGENT} and west is
 * {@code AGAINST_TANGENT}.</p>
 */
public enum TokenFacing {
    INTO_ROOM,
    TOWARD_WALL,
    ALONG_TANGENT,
    AGAINST_TANGENT
}
