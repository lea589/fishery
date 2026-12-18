package cn.fishery.modules.tracking;

import cn.fishery.modules.platform.*;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.tracking.TrackingEngine.now;

@RestController
@RequestMapping("/api/v1/tracking")
public class Tracking {
    private final TrackingEngine engine;
    private final JdbcTemplate db;
    private final Sessions sessions;
    private final AuditService audit;
    Tracking(TrackingEngine engine,Sessions sessions,AuditService audit){
        this.engine=engine;this.db=engine.db;this.sessions=sessions;this.audit=audit;
    }
    private long actor(Principal p,String op){
        var viewer=sessions.current(p);
        if(!viewer.permissions().contains("tracking:read")||!viewer.permissions().contains("tracking:"+op))
            throw new ResponseStatusException(FORBIDDEN,"没有该操作权限");
        return Long.parseLong(viewer.id());
    }
    static final String ACCESS="""
        from voyage y join vessel v on v.id=y.vessel_id join port p on p.id=y.port_id
        left join account_port ap on ap.port_id=y.port_id and ap.user_id=?
        where y.departed_at is not null and y.state in ('AT_SEA','RETURNED','CLOSED')
        and (ap.user_id is not null or v.owner_id=? or exists(select 1 from vessel_acl x where x.vessel_id=v.id
        and x.user_id=? and x.start_at<=current_timestamp(3) and (x.end_at is null or x.end_at>current_timestamp(3))))
        """;
    public Optional<Long> latestVisible(Principal p,long vessel){
        long user=actor(p,"read");
        return db.queryForList("select y.id "+ACCESS+" and y.vessel_id=? order by y.departed_at desc,y.id desc limit 1",
            Long.class,user,user,user,vessel).stream().findFirst();
    }
    public boolean visible(Principal p,long vessel,long voyage){
        long user=actor(p,"read");
        return !db.queryForList("select y.id "+ACCESS+" and y.vessel_id=? and y.id=?",
            Long.class,user,user,user,vessel,voyage).isEmpty();
    }
    private List<Map<String,Object>> rows(String sql,Object... params){
        return db.query(sql,(r,i)->{
            Map<String,Object> row=new LinkedHashMap<>();
            for(int col=1;col<=r.getMetaData().getColumnCount();col++){
                String key=r.getMetaData().getColumnLabel(col).toLowerCase(Locale.ROOT);
                row.put(key,key.endsWith("_at")?r.getObject(col,LocalDateTime.class):
                    key.equals("evidence")?engine.decode(Objects.toString(r.getString(col),"{}")):r.getObject(col));
            }
            return row;
        },params);
    }
    @GetMapping
    Result fleet(Principal principal){
        long user=actor(principal,"read");
        var fleet=rows("""
            select y.id,y.voyage_no,y.state,y.departed_at,p.name port,v.name,v.vessel_no,ap.user_id staff,
            (select count(*) from alert a where a.voyage_id=y.id and a.recovered_at is null) risks,
            (select count(*) from alert a where a.voyage_id=y.id and a.status in ('OPEN','CLAIMED','CONFIRMED')) pending,
            (select lon from track_point t where t.voyage_id=y.id order by sampled_at desc,id desc limit 1) lon,
            (select lat from track_point t where t.voyage_id=y.id order by sampled_at desc,id desc limit 1) lat
            """+ACCESS+" order by y.departed_at desc",user,user,user);
        var fences=db.query("""
            select id,code,name,kind,revision,geojson,valid_from,valid_to from fence order by id desc
            """,(r,i)->Map.of("id",r.getLong(1),"code",r.getString(2),"name",r.getString(3),"kind",r.getString(4),
            "revision",r.getInt(5),"shape",engine.decode(r.getString(6)),"start",r.getObject(7,LocalDateTime.class),
            "end",Objects.toString(r.getObject(8,LocalDateTime.class),"")));
        return Result.ok(Map.of("fleet",fleet,"fences",fences,"time",now()));
    }
    @GetMapping("/{id}")
    Result detail(Principal principal,@PathVariable long id){
        long user=actor(principal,"read");
        var ports=db.queryForList("select p.code "+ACCESS+" and y.id=?",String.class,user,user,user,id);
        if(ports.isEmpty())throw new ResponseStatusException(NOT_FOUND,"航次不可见");
        var points=rows("select id,lon,lat,sampled_at,speed_kn,heading from track_point where voyage_id=? order by sampled_at,id",id);
        var alerts=rows("""
            select a.id,a.kind,a.first_at,a.last_at,a.occurrences,a.recovered_at,a.status,a.handler_id,a.finding,
            a.evidence,u.display_name from alert a left join account u on u.id=a.handler_id
            where a.voyage_id=? order by a.id desc
            """,id);
        return Result.ok(Map.of("points",points,"alerts",alerts,"minutes",engine.settings.offlineMinutes(ports.get(0))));
    }
    private void staff(long user,long id){
        if(db.queryForList("select y.id from voyage y join account_port ap on ap.port_id=y.port_id where y.id=? and ap.user_id=? for update",Long.class,id,user).isEmpty())
            throw new ResponseStatusException(FORBIDDEN,"不在管辖港内");
    }
    @PostMapping("/{id}/device")
    @Transactional
    Result device(Principal principal,@PathVariable long id){
        long user=actor(principal,"manage");
        staff(user,id);
        var t=engine.lock(id);
        if(t==null)throw new ResponseStatusException(CONFLICT,"仅在海航次支持模拟");
        String device="SIM-"+id;
        if(!db.queryForList("select id from device_binding where device_no=? and (vessel_id<>? or end_at is not null)",Long.class,device,t.vessel()).isEmpty())
            throw new ResponseStatusException(CONFLICT,"模拟设备号已占用");
        if(db.queryForList("select id from device_binding where device_no=?",Long.class,device).isEmpty()){
            db.update("insert into device_binding(device_no,vessel_id,start_at) values(?,?,?)",device,t.vessel(),t.departure());
            audit.write(user,"TRACK_BIND","voyage:"+id,Map.of(),Map.of("device",device));
        }
        return Result.ok(device);
    }
    record Version(long id,int revision,String kind,LocalDateTime start,LocalDateTime end){}
    record Publication(String code,String name,String kind,JsonNode shape,LocalDateTime start,LocalDateTime end){}
    @PostMapping("/fences")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    Result publish(Principal principal,@RequestBody Publication form){
        long user=actor(principal,"publish");
        var start=form.start==null?now():form.start.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        if(start.getYear()<1000||start.getYear()>9999||form.end!=null&&form.end.getYear()>9999)
            throw new ResponseStatusException(BAD_REQUEST,"生效期超出范围");
        if(!Positions.valid(form.name,96)||form.code==null||!form.code.matches("[A-Z0-9_-]{1,48}")||
            form.kind==null||!Set.of("BAN","WORK","COAST","PORT").contains(form.kind)||form.shape==null||
            form.end!=null&&!form.end.truncatedTo(java.time.temporal.ChronoUnit.MILLIS).isAfter(start))throw new ResponseStatusException(BAD_REQUEST,"核对围栏编码、类型、名称和有效期");
        try{Boundaries.read(form.shape,"COAST".equals(form.kind));}
        catch(RuntimeException e){throw new ResponseStatusException(BAD_REQUEST,"请使用有效的 WGS84 海岸折线或闭合无自交多边形");}
        if("PORT".equals(form.kind)&&db.queryForList("select p.id from port p join account_port a on a.port_id=p.id where a.user_id=? and p.code=?",Long.class,user,form.code).isEmpty())
            throw new ResponseStatusException(FORBIDDEN,"港区须使用管辖港编码");
        db.queryForList("select id from permission where code='tracking:publish' for update");
        int revision=1;
        var versions=db.query("select id,revision,kind,valid_from,valid_to from fence where code=? order by revision desc limit 1",
            (r,i)->new Version(r.getLong(1),r.getInt(2),r.getString(3),r.getObject(4,LocalDateTime.class),r.getObject(5,LocalDateTime.class)),form.code);
        if(!versions.isEmpty()){
            var old=versions.get(0);
            if(!old.kind.equals(form.kind)||!start.isAfter(old.start)||old.end!=null&&old.end.isAfter(start))
                throw new ResponseStatusException(CONFLICT,"请核对同码围栏的类型及生效期");
            if(old.end==null)db.update("update fence set valid_to=? where id=?",start,old.id);
            revision=old.revision+1;
        }
        db.update("insert into fence(code,name,revision,kind,geojson,valid_from,valid_to) values(?,?,?,?,?,?,?)",
            form.code,form.name,revision,form.kind,engine.encode(form.shape),start,form.end);
        return audit.write(user,"TRACK_PUBLISH","fence:"+form.code,Map.of(),Map.of("revision",revision,"start",start));
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void registered(long actor,long voyage,long alert,long violation){
        staff(actor,voyage);
        int changed=db.update("update alert set status='CLOSED',version=version+1 where id=? and voyage_id=? and status='CONFIRMED'",alert,voyage);
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"仅已确认的告警可登记违规");
        audit.write(actor,"TRACK_REGISTER","alert:"+alert,Map.of("status","CONFIRMED"),Map.of("status","CLOSED","violation",violation));
    }
    record Decision(String action,String reason){}
    @PostMapping("/{id}/alerts/{alert}")
    @Transactional
    Result handle(Principal principal,@PathVariable long id,@PathVariable long alert,@RequestBody Decision decision){
        long user=actor(principal,"manage");
        staff(user,id);
        String op=decision.action;
        int changed;
        String reason=Objects.toString(decision.reason,"").trim();
        if("CLAIM".equals(op)){
            changed=db.update("update alert set handler_id=?,status='CLAIMED',version=version+1 where id=? and voyage_id=? and status='OPEN'",user,alert,id);
        }else{
            if(!("CONFIRM".equals(op)||"DISMISS".equals(op))||!Positions.valid(reason,500))
                throw new ResponseStatusException(BAD_REQUEST,"请填写核实结论或误报原因");
            changed=db.update("update alert set finding=?,status=?,version=version+1 where id=? and voyage_id=? and handler_id=? and status='CLAIMED'",
                reason,"CONFIRM".equals(op)?"CONFIRMED":"DISMISSED",alert,id,user);
        }
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"告警状态已变化或非本人认领");
        return audit.write(user,"TRACK_"+op,"alert:"+alert,Map.of(),Map.of("voyage",id),reason);
    }
}
