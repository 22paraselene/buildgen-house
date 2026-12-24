package com.buildgen.config;

import com.buildgen.plan.RoomDimensions;
import com.buildgen.style.MaterialSampler;
import java.util.List;
import java.util.Objects;

/** The width and depth are sampled as a pair, independently of layout retries. */
public record RoomDimensionsConfig(List<Choice> choices) {
    public record Choice(RoomDimensions target, int weight) {
        public Choice {
            Objects.requireNonNull(target, "target");
            if (weight < 1) throw new ConfigException("room dimension weight must be positive");
        }
    }

    public RoomDimensionsConfig {
        choices = List.copyOf(choices);
        if (choices.isEmpty()) throw new ConfigException("room dimensions cannot be empty");
        if (choices.stream().mapToLong(Choice::weight).sum() > Integer.MAX_VALUE) {
            throw new ConfigException("room dimension weights overflow");
        }
    }

    public RoomDimensions choose(long seed, String stream) {
        if (choices.size() == 1) return choices.getFirst().target();
        int total = choices.stream().mapToInt(Choice::weight).sum();
        int roll = MaterialSampler.weightedIndex(seed, total, stream);
        for (Choice choice : choices) {
            roll -= choice.weight();
            if (roll < 0) return choice.target();
        }
        throw new IllegalStateException("uncovered dimension roll");
    }
}
