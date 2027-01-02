package com.buildgen.worldgen;

import com.buildgen.plan.BuildingBlueprintRegistry;
import com.buildgen.plan.GenerationContext;
import com.buildgen.plan.GridPos;
import com.buildgen.seed.SeedResolver;
import com.buildgen.style.StyleProfile;
import com.buildgen.worldgen.VillageSkeleton.Request;
import java.util.HashMap;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;

final class VillageOrders {
    private VillageOrders() {}

    static List<Request> assign(List<Request> requests) {
        var counts=new HashMap<String,Integer>();
        return requests.stream().map(r->new Request(r.id(),r.role(),r.required(),r.highland(),r.flatFallbackAfter(),
                counts.merge(r.id(),1,Integer::sum)-1)).toList();
    }

    static long villageSeed(long worldSeed,ChunkPos anchor) {
        return SeedResolver.derive(worldSeed,"village/plains/"+anchor.x+"/"+anchor.z);
    }

    static long placementSeed(long villageSeed,int ordinal){
        if(ordinal<1)throw new IllegalArgumentException("Placement numbering starts at one");
        // Odd stride is one-to-one for every ordinal in a village, including the first of each blueprint.
        return villageSeed+0x9e3779b97f4a7c15L*ordinal;
    }

    static GenerationContext placement(long villageSeed,Request r,int ordinal,StyleProfile style){
        return context(r.id(),placementSeed(villageSeed,ordinal),Direction.NORTH,style,
                BuildingBlueprintRegistry.configFor(r.id()).styleId());
    }

    static long seed(long villageSeed,Request request) {
        return seed(villageSeed,request.id(),request.slot());
    }

    private static long seed(long villageSeed,String id,int slot) {
        return slot<=0?villageSeed:SeedResolver.derive(villageSeed,"village/plot/"+id+"/"+slot);
    }

    static GenerationContext context(long villageSeed,Request request,Direction direction,StyleProfile style) {
        return context(villageSeed,request,direction,style,BuildingBlueprintRegistry.configFor(request.id()).styleId());
    }

    static GenerationContext context(long villageSeed,Request request,Direction direction,StyleProfile style,String styleId) {
        return context(request.id(),seed(villageSeed,request),direction,style,styleId);
    }

    private static GenerationContext context(String id,long seed,Direction direction,StyleProfile style,String styleId) {
        var config=BuildingBlueprintRegistry.configFor(id);
        return new GenerationContext(id,config.category(),styleId,seed,
                new GridPos(0,64,0),direction,style);
    }
}
