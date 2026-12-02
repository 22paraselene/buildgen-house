package com.buildgen.plan;

/** A planning or conflict check failed; the world must not be written. */
public class PlanValidationException extends RuntimeException {
    private final String stage;

    public PlanValidationException(String stage, String message) {
        super(message);
        this.stage = stage;
    }

    public String stage() {
        return stage;
    }
}