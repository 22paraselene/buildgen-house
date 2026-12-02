package com.buildgen.command;

import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.HousePlan;

/** A registered building category, resolved by id from the command. */
public interface BuildCategory {
    String id();

    HousePlan plan(GenerationContext context);
}