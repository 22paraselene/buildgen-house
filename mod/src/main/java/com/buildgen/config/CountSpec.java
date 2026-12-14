package com.buildgen.config;

/**
 * Inclusive integer count range. A JSON integer is accepted as an exact count;
 * the runtime keeps only this canonical range so no component has to special
 * case "single value" and "range" forms.
 */
public record CountSpec(int min, int max) {
    public static final CountSpec ONE = new CountSpec(1, 1);

    public CountSpec {
        if (min < 0 || max < min || max > 64) {
            throw new ConfigException("count must satisfy 0 <= min <= max <= 64: "
                    + min + ".." + max);
        }
    }

    public static CountSpec of(int value) {
        return new CountSpec(value, value);
    }

    public static CountSpec between(int min, int max) {
        return new CountSpec(min, max);
    }

    public boolean isZero() {
        return max == 0;
    }
}
