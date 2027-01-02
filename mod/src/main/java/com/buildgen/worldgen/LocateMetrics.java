package com.buildgen.worldgen;

import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;

/** 只统计同步定位调用链；不把其他生成线程的工作算到命令上。 */
public final class LocateMetrics {
    private static final ThreadLocal<LocateMetrics> CURRENT=new ThreadLocal<>();
    private static final ThreadLocal<Attempt> ATTEMPT=new ThreadLocal<>();
    private static final class Attempt { boolean uncertain; }
    private int ring=-1,candidates,scans,columns,hits,misses,plans;
    private final int maxPlans=Math.clamp(Integer.getInteger("buildgen.locatePlans",2),1,16);
    private boolean limited;
    private long survey,layout,roads,storage,scanStart;

    public static <T> T measure(int rings,Supplier<T> query) {
        var previous=CURRENT.get();
        var m=new LocateMetrics();
        CURRENT.set(m);
        long start=System.nanoTime();
        try { return query.get(); }
        finally {
            if (previous==null) CURRENT.remove(); else CURRENT.set(previous);
            LoggerFactory.getLogger(LocateMetrics.class).info("BuildGen locate rings={}/{} candidates={} storageChecks={} storageMs={} columns={} surveyMs={} plans={} layoutMs={} roadMs={} positiveHits={} negativeHits={} totalMs={} planLimitReached={}",
                    m.ring,rings,m.candidates,m.scans,m.storage/1_000_000,m.columns,m.survey/1_000_000,m.plans,
                    m.layout/1_000_000,m.roads/1_000_000,m.hits,m.misses,(System.nanoTime()-start)/1_000_000,m.limited);
        }
    }

    public static void ring(int ring) { var m=CURRENT.get(); if (m!=null) m.ring=ring; }
    // 在原版存在性缓存之外截断，不能把预算用尽写成永久 START_NOT_PRESENT。
    public static boolean exhausted() {
        var m=CURRENT.get();
        if (m==null || m.plans<m.maxPlans) return false;
        m.limited=true;
        return true;
    }
    public static void candidate() { var m=CURRENT.get(); if (m!=null) m.candidates++; }
    public static void storage(boolean begin) {
        var m=CURRENT.get(); if (m==null) return;
        if (begin) { m.scans++; m.scanStart=System.nanoTime(); } else m.storage+=System.nanoTime()-m.scanStart;
    }
    static void column() { var m=CURRENT.get(); if (m!=null) m.columns++; }
    static void survey(long ns) { var m=CURRENT.get(); if (m!=null) m.survey+=ns; }
    static void plan() { var m=CURRENT.get(); if (m!=null) m.plans++; }
    static void layout(long ns) { var m=CURRENT.get(); if (m!=null) m.layout+=ns; }
    static void roads(long ns) { var m=CURRENT.get(); if (m!=null) m.roads+=ns; }
    static void hit(boolean success) { var m=CURRENT.get(); if (m!=null) { if (success) m.hits++; else m.misses++; } }
    static void uncertain() { var a=ATTEMPT.get(); if (a!=null) a.uncertain=true; }
    static <T> Optional<T> attempt(Supplier<Optional<T>> plan,Runnable reject) {
        var previous=ATTEMPT.get(); var a=new Attempt(); ATTEMPT.set(a);
        try {
            var result=plan.get();
            if (result.isEmpty() && !a.uncertain) reject.run();
            return result;
        } finally { if (previous==null) ATTEMPT.remove(); else ATTEMPT.set(previous); }
    }
}
