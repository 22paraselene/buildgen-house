package com.buildgen.plan;

/**
 * Position in the house-local frame. {@code right} is the player's right,
 * {@code forward} is the player's facing, and {@code y} is relative to the
 * player's feet block. {@link HouseBlockPlanner#FORWARD_OFFSET} shifts the
 * ground plan so the stoop begins at forward 1: the player never stands inside
 * a freshly placed floor block.
 */
public record LocalPos(int right, int y, int forward) {
}