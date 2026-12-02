package com.buildgen.style;

/**
 * A style supplies materials and, later, roof/room parameters. Generation code
 * must read the profile instead of branching on a style id.
 */
public interface StyleProfile {
    String id();

    MaterialPalette palette();
}