package com.buildgen.config;

/**
 * How the part of 2F hanging outside 1F is carried. {@code poles} is the only
 * registered kind; reach is the number of dilation passes around the 1F
 * structure that count as supported without a new column.
 */
public record UpperSupportConfig(boolean enabled, String kind, int reach, boolean braces) {
    public static final UpperSupportConfig DEFAULT =
            new UpperSupportConfig(true, "poles", 2, true);

    public UpperSupportConfig {
        if (kind == null || kind.isBlank()) {
            throw new ConfigException("upperSupport kind must not be blank");
        }
        if (!kind.equals("poles")) {
            throw new ConfigException("unknown upperSupport kind '" + kind
                    + "'; supported: poles");
        }
        if (reach < 0 || reach > 8) {
            throw new ConfigException("upperSupport reach must be 0..8: " + reach);
        }
    }
}
