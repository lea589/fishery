package cn.fishery.modules.tracking;

import cn.fishery.modules.platform.ParameterService;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import org.locationtech.jts.geom.Coordinate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED;

@Service
public class TrackingEngine {
    final JdbcTemplate db;
    final ObjectMapper json;
    final TransactionTemplate tx;
    final ParameterService settings;
    TrackingEngine(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager,ParameterService settings){
        this.db=db;this.json=json;this.settings=settings;
        tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(ISOLATION_READ_COMMITTED);
    }
    static LocalDateTime now(){return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);}
    String encode(Object o){
        try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException(e);}
    }
    JsonNode decode(String s){
        try{return json.readTree(s);}catch(Exception e){throw new IllegalStateException(e);}
    }
    public record Trip(long id,long vessel,long port,String code,LocalDateTime departure,String number){}
    record Fix(long id,LocalDateTime time,double lon,double lat){}
    public Trip lock(long id){
        return db.query("""
            select y.vessel_id,y.port_id,p.code,y.departed_at,y.voyage_no from voyage y join port p on p.id=y.port_id
            where y.id=? and y.state='AT_SEA' and y.departed_at is not null for update
            """,(r,i)->new Trip(id,r.getLong(1),r.getLong(2),r.getString(3),r.getObject(4,LocalDateTime.class),r.getString(5)),id)
            .stream().findFirst().orElse(null);
    }
    Fix latest(long id){
        return db.query("select id,sampled_at,lon,lat from track_point where voyage_id=? order by sampled_at desc,id desc limit 1",
            (r,i)->new Fix(r.getLong(1),r.getObject(2,LocalDateTime.class),r.getDouble(3),r.getDouble(4)),id)
            .stream().findFirst().orElse(null);
    }
    @Scheduled(fixedRate=30000,initialDelay=30000)
    public void scan(){
        for(long id:db.queryForList("select id from voyage where state='AT_SEA'",Long.class)){
            try{tx.executeWithoutResult(s->{Trip t=lock(id);if(t!=null)checkOffline(t,now());});}
            catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(getClass()).error("航次 {} 失联扫描失败",id,e);}
        }
    }
    public void checkOffline(Trip t,LocalDateTime time){
        Fix last=latest(t.id);
        int minutes=settings.offlineMinutes(t.code);
        LocalDateTime from=last==null?t.departure:last.time;
        if(from.plusMinutes(minutes).isBefore(time))
            hit(t,"OFFLINE",null,time,last,Map.of("minutes",minutes,"from",from));
    }
    void evaluate(Trip t,Fix fix,LocalDateTime time){
        if(!fix.time.plusMinutes(settings.offlineMinutes(t.code)).isBefore(time))
            db.update("update alert set recovered_at=?,version=version+1 where voyage_id=? and kind='OFFLINE' and recovered_at is null",time,t.id);
        var point=Boundaries.FACTORY.createPoint(new Coordinate(fix.lon,fix.lat));
        var active=new HashSet<Long>();
        var allowed=new ArrayList<String>();
        boolean inside=false;
        double distance=Double.POSITIVE_INFINITY,limit=0;
        String nearest="";
        var areas=db.query("""
            select f.id,f.code,f.revision,f.kind,f.geojson,z.vessel_id,z.max_distance_m from fence f
            left join vessel_zone z on z.fence_id=f.id and z.vessel_id=?
            where f.valid_from<=? and (f.valid_to is null or f.valid_to>?)
            """,(r,i)->new Area(r.getLong(1),r.getString(2)+" V"+r.getInt(3),r.getString(4),r.getString(5),
            r.getObject(6)!=null,r.getDouble(7)),t.vessel,fix.time,fix.time);
        for(var a:areas){
            switch(a.kind){
                case "BAN" -> {
                    if(Boundaries.read(decode(a.shape),false).covers(point))
                        active.add(hit(t,"BAN",a.id,fix.time,fix,Map.of("area",a.label)));
                }
                case "WORK","FISHING","FISHING_AREA","WORK_ZONE","作业区" -> {
                    if(!a.assigned)continue;
                    allowed.add(a.label);
                    inside|=Boundaries.read(decode(a.shape),false).covers(point);
                    limit=Math.max(limit,a.limit);
                }
                case "COAST" -> {
                    double metres=Boundaries.metres(Boundaries.read(decode(a.shape),true),point);
                    if(metres<distance){distance=metres;nearest=a.label;}
                }
            }
        }
        if(!allowed.isEmpty()&&!inside)active.add(hit(t,"BOUNDARY",null,fix.time,fix,Map.of("areas",allowed)));
        if(limit>0&&Double.isFinite(distance)&&distance>limit)
            active.add(hit(t,"DISTANCE",null,fix.time,fix,Map.of("coast",nearest,"metres",distance,"limit",limit,"areas",allowed)));
        // Missing permit or coast data cannot prove a return to compliance.
        var checks=new ArrayList<>(List.of("BAN"));
        if(!allowed.isEmpty())checks.add("BOUNDARY");
        if(limit>0&&Double.isFinite(distance))checks.add("DISTANCE");
        for(String kind:checks){
            for(long id:db.queryForList("select id from alert where voyage_id=? and recovered_at is null and kind=?",Long.class,t.id,kind))
                if(!active.contains(id))db.update("update alert set recovered_at=?,version=version+1 where id=?",fix.time,id);
        }
    }
    record Area(long id,String label,String kind,String shape,boolean assigned,double limit){}

    private long hit(Trip t,String kind,Long area,LocalDateTime at,Fix fix,Object details){
        var ids=db.queryForList("select id from alert where voyage_id=? and kind=? and coalesce(fence_id,0)=? and recovered_at is null for update",
            Long.class,t.id,kind,area==null?0L:area);
        var evidence=json.createObjectNode();
        evidence.putPOJO("last",fix).putPOJO("details",details);
        if(!ids.isEmpty()){
            long id=ids.get(0);
            var old=decode(db.queryForObject("select evidence from alert where id=?",String.class,id));
            evidence.set("first",old.path("first"));
            evidence.set("initial",old.path("initial"));
            db.update("update alert set occurrences=occurrences+1,last_at=?,evidence=?,version=version+1 where id=?",at,encode(evidence),id);
            return id;
        }
        evidence.putPOJO("first",fix).putPOJO("initial",details);
        db.update("insert into alert(voyage_id,kind,fence_id,first_at,last_at,occurrences,status,evidence) values(?,?,?,?,?,1,'OPEN',?)",
            t.id,kind,area,at,at,encode(evidence));
        long id=db.queryForObject("select last_insert_id()",Long.class);
        String title=switch(kind){case "BAN"->"进入禁区";case "BOUNDARY"->"作业区越界";case "DISTANCE"->"离岸超距";default->"船位失联";};
        String body=encode(Map.of("type","TRACKING","title",title,"text",t.number+" · "+title+"，请查看船位监控。","key",String.valueOf(t.id),"scope",""));
        for(long user:db.queryForList("""
            select distinct a.id from account a join account_role ar on ar.user_id=a.id
            join role_permission rp on rp.role_id=ar.role_id join permission p on p.id=rp.permission_id
            where a.enabled=true and p.code='tracking:read' and (a.id=(select owner_id from vessel where id=?)
            or exists(select 1 from account_port ap where ap.port_id=? and ap.user_id=a.id))
            """,Long.class,t.vessel,t.port))
            db.update("insert into notice(user_id,dedup,body,status,attempts) values(?,?,?,'SENT',1)",user,"TRACKING:"+id,body);
        return id;
    }
}
