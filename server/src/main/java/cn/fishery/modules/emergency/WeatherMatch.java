package cn.fishery.modules.emergency;

import cn.fishery.modules.tracking.Boundaries;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.springframework.stereotype.Service;
import static cn.fishery.modules.emergency.EmergencyStore.*;

@Service
public class WeatherMatch {
    private final EmergencyStore store;
    WeatherMatch(EmergencyStore store){this.store=store;}

    public record Warning(long id,String source,int revision,String kind,int severity,LocalDateTime start,
                          LocalDateTime end,JsonNode area,String body,long port,String portName,LocalDateTime released,boolean latest){}
    private static final String SELECT="""
        select w.id,w.source_no,w.revision,w.kind,w.severity,w.start_at,w.end_at,w.area,w.body,s.port_id,p.name,s.released_at,
        not exists(select 1 from weather n where n.source_no=w.source_no and n.revision>w.revision)
        from weather w join weather_scope s on s.weather_id=w.id join port p on p.id=s.port_id
        """;
    List<Warning> read(String filter,Object... args){
        return store.db.query(SELECT+filter,(r,i)->new Warning(r.getLong(1),r.getString(2).split(":",2)[1],r.getInt(3),
            r.getString(4),r.getInt(5),r.getObject(6,LocalDateTime.class),r.getObject(7,LocalDateTime.class),
            store.parse(r.getString(8)),r.getString(9),r.getLong(10),r.getString(11),r.getObject(12,LocalDateTime.class),r.getBoolean(13)),args);
    }
    Warning one(long user,long id){
        return read("join account_port ap on ap.port_id=s.port_id where ap.user_id=? and w.id=?",user,id)
            .stream().findFirst().orElseThrow(EmergencyStore::denied);
    }
    static Geometry geometry(JsonNode area){
        if(!area.hasNonNull("shape"))return null;
        try{return Boundaries.read(area.get("shape"),false);}
        catch(RuntimeException ex){throw bad("请提供闭合、无自交的 WGS84 影响多边形");}
    }
    static boolean named(String ground,String zone){
        return !ground.isBlank()&&(ground.equals(zone)||zone.endsWith(" · "+ground));
    }
    boolean intersects(Warning w,long vessel,String zone,LocalDateTime start){
        String ground=w.area.path("ground").asText("");
        if(named(ground,zone))return true;
        if(!zone.isBlank()&&!w.area.hasNonNull("shape"))return false;
        var shapes=store.db.query("""
            select concat(f.code,' V',f.revision,' · ',f.name),f.geojson from vessel_zone z join fence f on f.id=z.fence_id
            where z.vessel_id=? and f.valid_from<=? and (f.valid_to is null or f.valid_to>?)
            """,(r,i)->new String[]{r.getString(1),r.getString(2)},vessel,start,start);
        Geometry affected=geometry(w.area);
        for(var shape:shapes){
            if(!zone.isBlank()&&!zone.equals(shape[0]))continue;
            if(named(ground,shape[0])||affected!=null&&affected.intersects(Boundaries.read(store.parse(shape[1]),false)))return true;
        }
        if(zone.isBlank())return named(ground,Objects.toString(store.db.queryForObject("select ground from vessel where id=?",String.class,vessel),""));
        return false;
    }
    // Re-evaluate the actual application, including plans created after a warning.
    public List<Warning> applicable(long vessel,long port,LocalDateTime at,LocalDateTime end,String zone){
        var until=end!=null&&end.isAfter(at)?end:at.plusNanos(1000000);
        return read("where s.port_id=? and s.released_at is null and w.start_at<? and w.end_at>? order by w.id",port,until,at)
            .stream().filter(w->w.latest&&intersects(w,vessel,zone,at)).toList();
    }

    record Target(long vessel,long voyage,String ship,String number,String contact,String reason,String group,
                  long owner,long applicant){}
    List<Target> match(Warning w,LocalDateTime time){
        var geometry=geometry(w.area);
        int minutes=store.settings.offlineMinutes(store.db.queryForObject("select code from port where id=?",String.class,w.port));
        var rows=store.db.query("""
            select y.vessel_id,y.id,concat(v.vessel_no,' · ',v.name),y.voyage_no,y.plan,y.state,
            y.plan_start,y.plan_end,v.owner_id,y.applicant_id,t.sampled_at,t.lon,t.lat
            from voyage y join vessel v on v.id=y.vessel_id left join track_point t on t.id=(
            select x.id from track_point x where x.voyage_id=y.id order by x.sampled_at desc,x.id desc limit 1)
            where y.port_id=? and y.state not in ('CANCELLED','RETURNED','CLOSED') order by y.id
            """,(r,i)->{
                var plan=store.parse(r.getString(5));
                String zone=plan.path("zone").asText("");
                String reason,group;
                if("AT_SEA".equals(r.getString(6))){
                    if(!w.end.isAfter(time))return null;
                    var at=r.getObject(11,LocalDateTime.class);
                    boolean stale=at==null||at.plusMinutes(minutes).isBefore(time);
                    boolean inside=!stale&&geometry!=null&&geometry.covers(geometry.getFactory().createPoint(new Coordinate(r.getDouble(12),r.getDouble(13))));
                    group="SEA";
                    if(inside)reason="船位在影响区内或边界";
                    else if(!zone.isBlank()&&intersects(w,r.getLong(1),zone,r.getObject(7,LocalDateTime.class)))
                        reason="报备渔场命中"+(stale?" · 位置待核实":"");
                    else if(stale&&zone.isBlank()){group="CHECK";reason="缺有效船位与报备渔场，人工核查";}
                    else return null;
                }else{
                    var start=r.getObject(7,LocalDateTime.class);
                    var end=r.getObject(8,LocalDateTime.class);
                    if(start==null||end==null||!start.isBefore(w.end)||!end.isAfter(w.start)||!intersects(w,r.getLong(1),zone,start))return null;
                    group="PLAN";reason="计划时段重叠且作业区命中";
                }
                return new Target(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),plan.path("contact").asText(""),
                    reason,group,r.getLong(9),r.getLong(10));
            },w.port);
        rows.removeIf(Objects::isNull);
        return rows;
    }
}
