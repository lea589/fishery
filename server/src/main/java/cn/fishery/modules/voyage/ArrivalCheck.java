package cn.fishery.modules.voyage;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.stereotype.Component;
import static cn.fishery.modules.voyage.VoyageStore.*;

@Component
class ArrivalCheck {
    private final VoyageStore store;
    ArrivalCheck(VoyageStore store){this.store=store;}
    record Finding(int points,int alerts,String track,List<String> exceptions){}
    Finding inspect(Trip t){
        var db=store.db;
        List<String> issues=new ArrayList<>();
        if(!Objects.equals(t.actualPort(),t.plan().returnPort()))issues.add("实际与计划回港不一致");
        var points=db.query("""
            select lon,lat,count(*) over() from track_point where voyage_id=? and sampled_at>=? and sampled_at<=?
            order by sampled_at desc,id desc limit 1
            """,(r,i)->new double[]{r.getDouble(1),r.getDouble(2),r.getInt(3)},t.id(),t.departed(),t.arrived());
        int open=db.queryForObject("select count(*) from alert where voyage_id=? and (status not in ('CLOSED','RESOLVED','DISMISSED') or (kind='OFFLINE' and recovered_at is null))",Integer.class,t.id());
        if(open>0)issues.add("尚有 "+open+" 条未结告警");
        String track="缺少航迹点";
        if(!points.isEmpty()){
            var fences=db.queryForList("""
                select f.geojson from fence f join port p on p.code=f.code where p.id=?
                and f.kind in ('PORT','HARBOR','港区') and f.valid_from<=? and (f.valid_to is null or f.valid_to>?)
                order by f.revision desc limit 1
                """,String.class,t.actualPort(),t.arrived(),t.arrived());
            track="缺少对应港区围栏";
            if(!fences.isEmpty()){
                var geometry=store.decode(fences.get(0),JsonNode.class);
                if("Feature".equals(geometry.path("type").asText()))geometry=geometry.path("geometry");
                track=inside(geometry,points.get(0))?"末点位于回港港区":"末点不在港区或围栏不可用";
            }
        }
        if(!track.equals("末点位于回港港区"))issues.add(track);
        return new Finding(points.isEmpty()?0:(int)points.get(0)[2],open,track,issues);
    }
    private static boolean inside(JsonNode geometry,double[] point){
        var coords=geometry.path("coordinates");
        if("Polygon".equals(geometry.path("type").asText()))return polygon(coords,point);
        if("MultiPolygon".equals(geometry.path("type").asText()))for(var item:coords)if(polygon(item,point))return true;
        return false;
    }
    private static boolean polygon(JsonNode rings,double[] point){
        if(!rings.isArray()||rings.isEmpty())return false;
        for(int i=0;i<rings.size();i++){
            var ring=rings.get(i);
            if(!ring.isArray()||ring.size()<4||!ring.get(0).equals(ring.get(ring.size()-1)))return false;
            var path=new java.awt.geom.Path2D.Double();
            for(int j=0;j<ring.size();j++){
                var pair=ring.get(j);
                if(!pair.path(0).isNumber()||!pair.path(1).isNumber())return false;
                if(j==0)path.moveTo(pair.get(0).asDouble(),pair.get(1).asDouble());
                else path.lineTo(pair.get(0).asDouble(),pair.get(1).asDouble());
            }
            if(path.contains(point[0],point[1])!=(i==0))return false;
        }
        return true;
    }
}
