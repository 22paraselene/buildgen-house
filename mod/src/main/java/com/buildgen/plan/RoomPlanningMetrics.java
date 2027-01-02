package com.buildgen.plan;

/** Package-local, opt-in counters for one planning thread. */
final class RoomPlanningMetrics {
    private static final ThreadLocal<Counts> CURRENT = new ThreadLocal<>();

    private RoomPlanningMetrics() {}

    public static Scope open() {
        Counts previous = CURRENT.get();
        Counts counts = new Counts();
        CURRENT.set(counts);
        return new Scope(previous, counts);
    }

    public static void attempt() { add(c -> c.attempts++); }
    public static void groundAttempt() { add(c -> c.groundAttempts++); }
    public static void candidate() { add(c -> c.candidates++); }
    public static void commit() { add(c -> c.commits++); }
    public static void stair() { add(c -> c.stairs++); }
    public static void lowerFallback() { add(c -> c.lowerFallbacks++); }
    public static void success() { add(c -> c.successes++); }
    public static void exception() { add(c -> c.exceptions++); }
    public static void shackPreview() { add(c -> c.shackPreviews++); }
    static long clock(){return CURRENT.get()==null?0:System.nanoTime();}
    static void groundTime(long start){if(start!=0)CURRENT.get().groundNs+=System.nanoTime()-start;}
    static void upperTime(long start){if(start!=0)CURRENT.get().upperNs+=System.nanoTime()-start;}
    static void annexTime(long start){if(start!=0)CURRENT.get().annexNs+=System.nanoTime()-start;}
    static void previewTime(long start){if(start!=0)CURRENT.get().previewNs+=System.nanoTime()-start;}
    static void incomingExpansion() { add(c -> c.incomingExpansions++); }
    static void existingExpansion() { add(c -> c.existingExpansions++); }
    static void bedPrecheckRejection() { add(c -> c.bedPrecheckRejections++); }
    static void corridor(int original, int actual) {
        if (original == 0) return;
        add(c -> {
            if (actual > original) c.corridorsExtended++;
            else if (actual < original) c.corridorsShortened++;
            else c.corridorsOriginal++;
        });
    }

    private static void add(java.util.function.Consumer<Counts> action) {
        Counts counts = CURRENT.get();
        if (counts != null) action.accept(counts);
    }

    public record Snapshot(long attempts, long groundAttempts, long candidates, long commits,
            long stairs, long lowerFallbacks, long successes, long exceptions, long shackPreviews,
            long incomingExpansions, long existingExpansions, long corridorsOriginal,
            long corridorsExtended, long corridorsShortened, long bedPrecheckRejections) {
        public long failures() { return Math.max(0, attempts - successes); }
        public double successRate() { return attempts == 0 ? 0.0 : (double) successes / attempts; }
        public String report() {
            return "attempts=" + attempts + ", groundAttempts=" + groundAttempts
                    + ", candidates=" + candidates + ", commits=" + commits
                    + ", stairs=" + stairs + ", lowerFallbacks=" + lowerFallbacks + ", successes=" + successes
                    + ", failures=" + failures()
                    + ", exceptions=" + exceptions + ", successRate=" + successRate()
                    + ", shackPreviews=" + shackPreviews + ", incomingExpansions=" + incomingExpansions
                    + ", existingExpansions=" + existingExpansions + ", corridorsOriginal=" + corridorsOriginal
                    + ", corridorsExtended=" + corridorsExtended + ", corridorsShortened=" + corridorsShortened
                    + ", bedPrecheckRejections=" + bedPrecheckRejections;
        }
    }

    public static final class Scope implements AutoCloseable {
        private final Counts previous;
        private final Counts counts;
        private boolean closed;

        private Scope(Counts previous, Counts counts) {
            this.previous = previous;
            this.counts = counts;
        }

        public Snapshot snapshot() { return counts.snapshot(); }
        long groundNs(){return counts.groundNs;}
        long upperNs(){return counts.upperNs;}
        long annexNs(){return counts.annexNs;}
        long previewNs(){return counts.previewNs;}

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                CURRENT.set(previous);
            }
        }
    }

    private static final class Counts {
        long groundNs,upperNs,annexNs,previewNs;
        long attempts;
        long groundAttempts;
        long candidates;
        long commits;
        long stairs;
        long lowerFallbacks;
        long successes;
        long exceptions;
        long shackPreviews;
        long incomingExpansions;
        long existingExpansions;
        long corridorsOriginal;
        long corridorsExtended;
        long corridorsShortened;
        long bedPrecheckRejections;

        Snapshot snapshot() {
            return new Snapshot(attempts, groundAttempts, candidates, commits, stairs,
                    lowerFallbacks, successes, exceptions, shackPreviews, incomingExpansions,
                    existingExpansions, corridorsOriginal, corridorsExtended, corridorsShortened,
                    bedPrecheckRejections);
        }
    }
}
