package com.buildgen.worldgen;

import java.util.*;
import java.util.function.*;
import net.minecraft.world.level.ChunkPos;

/** Server thread only. A new locate supersedes that player's previous destination. */
final class RoadNotices {
    record Target(ChunkPos anchor,String id){}
    private record Watch(Target target,long start){}
    private final Map<UUID,Watch> watching=new HashMap<>();
    private final BiConsumer<UUID,String> send;
    private final LongSupplier clock;
    RoadNotices(BiConsumer<UUID,String> send,LongSupplier clock){this.send=send;this.clock=clock;}
    void forget(UUID player){watching.remove(player);}
    void locate(UUID player,Target target,boolean queued){
        var old=watching.get(player);
        if(old!=null && old.target.equals(target))return;
        watching.put(player,new Watch(target,clock.getAsLong()));
        send.accept(player,queued?"目标附近的道路规划已排队，建议稍后再传送。":"正在规划目标附近的道路，建议等设计完成后再传送。");
    }
    void tick(Predicate<UUID> online){watching.keySet().removeIf(online.negate());}
    void finish(Target target,int linked,int total,int unknown){
        watching.entrySet().removeIf(e->{
            var player=e.getKey();var w=e.getValue();
            if(!w.target.equals(target))return false;
            String count=linked+"/"+total;
            if(unknown>0)send.accept(player,"道路规划结束：已连接 "+count+"，另有 "+unknown+" 处无法确认。");
            else if(total==0)send.accept(player,"目标附近没有可连接的结构，无需等待。");
            else if(linked<total)send.accept(player,"道路规划结束：已连接 "+count+"，其余未接通。");
            else send.accept(player,String.format(Locale.ROOT,"附近道路设计已完成（%s，%.1f 秒），现在可以传送。",count,(clock.getAsLong()-w.start)/1e9));
            return true;
        });
    }
}
