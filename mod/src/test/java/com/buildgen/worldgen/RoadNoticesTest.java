package com.buildgen.worldgen;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoadNoticesTest {
    private final UUID a=UUID.randomUUID(),b=UUID.randomUUID();
    private final RoadNotices.Target target=new RoadNotices.Target(new ChunkPos(-90,78),"test:outpost");
    private final RoadNotices.Target other=new RoadNotices.Target(target.anchor(),"test:town");
    private final AtomicLong now=new AtomicLong();
    private final Map<UUID,List<String>> messages=new HashMap<>();
    private final RoadNotices notices=new RoadNotices((id,text)->messages.computeIfAbsent(id,k->new ArrayList<>()).add(text),now::get);
    @Test void onlyRequestersAndExactStructureReceiveOneCompletion(){
        notices.locate(a,target,false);notices.locate(a,target,true);
        notices.finish(other,2,2,0);assertEquals(1,messages.get(a).size());assertFalse(messages.containsKey(b));
        now.set(31_500_000_000L);notices.tick(id->true);assertEquals(1,messages.get(a).size());
        notices.locate(b,target,true);notices.finish(target,3,3,0);notices.finish(target,3,3,0);
        assertEquals(2,messages.get(a).size());assertTrue(messages.get(a).getLast().contains("31.5"));
        assertEquals(2,messages.get(b).size());assertTrue(messages.get(b).getLast().contains("3/3"));
    }
    @Test void replacementDisconnectAndPartialNeverAnnounceSuccess(){
        notices.locate(a,target,false);notices.locate(a,other,true);notices.locate(b,target,false);
        notices.tick(a::equals);notices.finish(target,2,2,0);notices.finish(other,1,3,0);
        assertEquals(1,messages.get(b).size());assertEquals(3,messages.get(a).size());
        assertTrue(messages.get(a).getLast().contains("1/3"));assertFalse(messages.get(a).getLast().contains("已完成"));
        notices.locate(a,target,false);notices.finish(target,1,1,1);assertTrue(messages.get(a).getLast().contains("无法确认"));
        notices.locate(a,target,false);notices.finish(target,0,0,0);assertTrue(messages.get(a).getLast().contains("无需等待"));
    }
}
