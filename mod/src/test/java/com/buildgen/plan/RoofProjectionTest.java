package com.buildgen.plan;

import com.buildgen.csg.CsgBuilding;
import com.buildgen.geom.CellSet;
import com.buildgen.geom.RectInt;
import com.buildgen.style.PlainsStyleProfile;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RoofProjectionTest {
    @Test void compareOrdinaryTopWithoutEaves(){
        int count=0,extra=0,missing=0,domainExtra=0;
        var style=new PlainsStyleProfile();
        for(var id:List.of("house","small_house","residence","manor","large_farm","armorer")) {
            var config=BuildingBlueprintRegistry.configFor(id);
            if(!RoofCatalog.DEFAULT.equals(config.roofKind()))continue;
            for(long seed:new long[]{0,3,12,17}){
                var ctx=new GenerationContext(id,config.category(),config.styleId(),seed,new GridPos(0,64,0),Direction.NORTH,style);
                var assembly=HouseGenerator.assemble(ctx);
                var upper=assembly.upper().orElse(null);var ground=assembly.ground();
                var body=upper==null?CsgBuilding.of(ground.floor()).solidXZ():CsgBuilding.ofUpper(upper).solidXZ();
                var rooms=upper==null?ground.floor().rooms():upper.rooms().rooms();
                var stair=upper==null?null:ground.stairRoom().flatMap(RoomPlan::bounds).orElse(null);
                var base=CellSet.builder();for(var room:rooms)base.add(room.projectionCube());if(stair!=null)base.add(stair.expand(1));
                var rectangle=base.build();
                var roof=RoofGenerator.generateRectangular(rooms,body,CellSet.of(),70,seed,stair);
                for(var piece:roof.pieces())domainExtra+=piece.domain().difference(body).size();
                // Eave intersections may become valleys or ridge tips; include the permitted one-cell eave ring.
                var envelope=CellSet.builder();for(var rect:body.rectangles())envelope.add(rect.expand(1));
                var over=roof.footprint().difference(envelope.build());var under=body.difference(roof.footprint());
                System.out.printf("%s %d floor=%d body=%d rectExtra=%d nonEaveExtra=%d uncovered=%d%n",id,seed,assembly.plan().floors(),body.size(),rectangle.difference(body).size(),over.size(),under.size());
                extra+=over.size();missing+=under.size();count++;
            }
        }
        assertTrue(count>0);assertEquals(0,missing);assertEquals(0,extra);assertEquals(0,domainExtra);
    }
}
