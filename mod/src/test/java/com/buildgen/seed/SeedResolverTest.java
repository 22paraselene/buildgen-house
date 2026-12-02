package com.buildgen.seed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class SeedResolverTest {
    @Test
    void explicitSeedIsUsedAsIs() {
        assertEquals(1234L, SeedResolver.resolve(OptionalLong.of(1234L)));
        assertEquals(-99L, SeedResolver.resolve(OptionalLong.of(-99L)));
    }

    @Test
    void sameRootAndNameAreStable() {
        long first = SeedResolver.derive(42L, "ground");
        long second = SeedResolver.derive(42L, "ground");
        assertEquals(first, second);
    }

    @Test
    void differentRootOrNameChangesSubseed() {
        assertNotEquals(SeedResolver.derive(42L, "ground"), SeedResolver.derive(42L, "roof"));
        assertNotEquals(SeedResolver.derive(42L, "ground"), SeedResolver.derive(43L, "ground"));
    }

    @Test
    void absentSeedDrawsNewValueEachTime() {
        long first = SeedResolver.resolve(OptionalLong.empty());
        long second = SeedResolver.resolve(OptionalLong.empty());
        assertNotEquals(first, second);
    }
}