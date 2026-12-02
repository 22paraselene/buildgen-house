package com.buildgen.plan;

/**
 * Tread shape category. Straight flights use {@link #STRAIGHT}; a spiral
 * corner tread is {@link #INNER} when the flight turns clockwise and
 * {@link #OUTER} when it turns counter-clockwise, so the shape records the
 * actual ascent turn instead of a decorative label.
 */
public enum StairShape {
    STRAIGHT,
    INNER,
    OUTER
}