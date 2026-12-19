package com.buildgen.style;

import com.buildgen.config.ConfigException;
import java.util.Locale;

/** Granularity at which a list slot samples one block from its resolved pool. */
public enum MaterialScope {
    /** Every placement of the slot in the building uses the same draw. */
    HOUSE("house"),
    /** Each component/furniture combination draws independently. */
    COMPONENT("component"),
    /** Every placed cell draws from the pool. */
    BLOCK("block");

    private final String key;

    MaterialScope(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static MaterialScope parse(String raw, String where) {
        if (raw == null) {
            return HOUSE;
        }
        for (MaterialScope scope : values()) {
            if (scope.key.equals(raw.toLowerCase(Locale.ROOT))) {
                return scope;
            }
        }
        throw new ConfigException(where + ": unknown material scope '" + raw
                + "' (expected house, component or block)");
    }
}
