package com.buildgen.plan;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Per-planning-thread notes for components or rooms intentionally left out. */
final class GenerationReport {
    private static final ThreadLocal<LinkedHashSet<String>> NOTES =
            ThreadLocal.withInitial(LinkedHashSet::new);

    private GenerationReport() {
    }

    static void clear() {
        NOTES.get().clear();
    }

    static void add(String note) {
        NOTES.get().add(note);
    }

    static List<String> drain() {
        List<String> out = new ArrayList<>(NOTES.get());
        NOTES.get().clear();
        return out;
    }
}