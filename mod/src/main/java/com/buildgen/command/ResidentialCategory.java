package com.buildgen.command;

import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.HouseGenerator;
import com.buildgen.plan.HousePlan;

/** Residential category; the plan layer owns the whole F1 pipeline. */
public final class ResidentialCategory implements BuildCategory {
    public static final String ID = "residential";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public HousePlan plan(GenerationContext context) {
        return HouseGenerator.generate(context);
    }
}