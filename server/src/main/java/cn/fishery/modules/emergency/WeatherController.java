package cn.fishery.modules.emergency;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.emergency.EmergencyStore.*;
import static cn.fishery.modules.emergency.WeatherMatch.*;

@RestController
@RequestMapping("/api/v1/emergency/weather")
@Transactional(isolation=Isolation.READ_COMMITTED)
public class WeatherController {
    private final EmergencyStore store;
    private final WeatherMatch matcher;
    private final JdbcTemplate db;
    WeatherController(EmergencyStore store,WeatherMatch matcher){this.store=store;this.matcher=matcher;db=store.db;}

    @GetMapping
    Result list(Principal actor){
        return Result.ok(matcher.read("join account_port ap on ap.port_id=s.port_id where ap.user_id=? order by w.id desc",store.user(actor)));
    }
    private void lock(){
        db.queryForList("select id from permission where code='emergency:manage' for update");
    }
    record Form(long port,String source,int revision,String kind,int severity,String ground,JsonNode shape,
                LocalDateTime start,LocalDateTime end,String body){}
    @PostMapping
    Result publish(Principal actor,@RequestBody Form form){
        long user=store.user(actor);
        store.port(user,form.port);
        var source=form.port+":"+text(form.source,42,"来源事件号");
        String kind=text(form.kind,32,"预警类型"),body=text(form.body,2000,"通知正文");
        if(form.start==null||form.end==null||form.start.getYear()<1000||form.end.getYear()>9999||
            !form.start.isBefore(form.end)||form.start.getNano()%1000000!=0||form.end.getNano()%1000000!=0||!form.end.isAfter(now()))throw bad("结束时间须晚于开始和当前时间");
        if(form.severity<1||form.severity>4||form.revision<1)throw bad("请核对预警等级和版本");
        var area=store.json.createObjectNode();
        if(form.ground!=null&&!form.ground.isBlank())area.put("ground",text(form.ground,96,"渔场"));
        if(form.shape!=null&&!form.shape.isNull())area.set("shape",form.shape);
        if(geometry(area)==null&&!area.has("ground"))throw bad("请填写渔场或影响多边形");
        lock();
        int last=db.queryForObject("select coalesce(max(revision),0) from weather where source_no=?",Integer.class,source);
        if(form.revision<=last)throw stale();
        db.update("insert into weather(source_no,revision,kind,severity,area,start_at,end_at,body) values(?,?,?,?,?,?,?,?)",
            source,form.revision,kind,form.severity,store.encode(area),form.start,form.end,body);
        long id=store.id();
        db.update("insert into weather_scope(weather_id,port_id,issuer_id) values(?,?,?)",id,form.port,user);
        store.audit.write(user,"WEATHER_PUBLISH","weather:"+id,Map.of(),form);
        return Result.ok(id);
    }

    record Recipient(long vessel,long voyage,long user,String name,boolean enabled,String number){}
    record Preview(List<Target> targets,List<Recipient> recipients,String token,List<Map<String,Object>> deliveries){}
    private Preview preview(Warning w){
        var targets=w.latest()&&w.released()==null?matcher.match(w,now()):List.<Target>of();
        List<Recipient> recipients=new ArrayList<>();
        for(var t:targets){
            if(!"SEA".equals(t.group()))continue;
            recipients.addAll(db.query("""
                select a.id,a.display_name,a.enabled from account a where a.id=? or (a.id=? and exists(
                select 1 from vessel_acl x where x.vessel_id=? and x.user_id=a.id and x.start_at<=current_timestamp(3)
                and (x.end_at is null or x.end_at>current_timestamp(3)))) order by a.id
                """,(r,i)->new Recipient(t.vessel(),t.voyage(),r.getLong(1),r.getString(2),r.getBoolean(3),t.ship()),
                t.owner(),t.applicant(),t.vessel()));
        }
        var deliveries=store.rows("""
            select t.vessel_id,v.vessel_no,y.voyage_no,t.reason,a.display_name,n.user_id,n.status,n.attempts,n.confirmed_at,
            n.created_at,n.dedup from weather_target t join vessel v on v.id=t.vessel_id join voyage y on y.id=t.voyage_id
            join notice n on n.dedup=concat('WEATHER:',t.weather_id,':',t.vessel_id)
            join account a on a.id=n.user_id where t.weather_id=? order by n.id
            """,w.id());
        if(w.released()!=null)deliveries.addAll(store.rows("""
            select v.id vessel_id,v.vessel_no,a.display_name,n.user_id,n.status,n.attempts,n.confirmed_at,n.created_at,n.dedup
            from notice n join vessel v on n.dedup=concat('WEATHER:CLEAR:',?,':',v.id)
            join account a on a.id=n.user_id order by n.id
            """,w.id()));
        var snapshot=store.encode(List.of(w.id(),targets,recipients));
        return new Preview(targets,recipients,UUID.nameUUIDFromBytes(snapshot.getBytes(StandardCharsets.UTF_8)).toString(),deliveries);
    }
    @GetMapping("/{id}")
    Result detail(Principal actor,@PathVariable long id){return Result.ok(preview(matcher.one(store.user(actor),id)));}

    record Send(String token){}
    @PostMapping("/{id}/send")
    Result send(Principal actor,@PathVariable long id,@RequestBody Send request){
        long user=store.user(actor);
        var initial=matcher.one(user,id);
        db.queryForList("select id from voyage where port_id=? and state='AT_SEA' order by id for update",initial.port());
        lock();
        var w=matcher.one(user,id);
        if(!w.latest()||w.released()!=null||!w.end().isAfter(now()))throw stale();
        var preview=preview(w);
        if(!preview.token.equals(request.token))throw stale();
        if(preview.recipients.isEmpty())throw bad("当前没有可发送的在海对象");
        for(var t:preview.targets){
            if(!"SEA".equals(t.group()))continue;
            if(db.queryForList("select vessel_id from weather_target where weather_id=? and vessel_id=?",Long.class,id,t.vessel()).isEmpty())
                db.update("insert into weather_target(weather_id,vessel_id,voyage_id,reason) values(?,?,?,?)",id,t.vessel(),t.voyage(),t.reason());
        }
        for(var r:preview.recipients){
            String level=List.of("","蓝","黄","橙","红").get(w.severity());
            store.notify(r.user,"WEATHER","WEATHER:"+id+":"+r.vessel,w.kind()+" · "+level+"色预警",
                r.number+" · "+w.source()+" V"+w.revision()+" · "+w.start()+" 至 "+w.end()+"。"+w.body(),id,r.enabled);
        }
        return store.audit.write(user,"WEATHER_SEND","weather:"+id,Map.of(),Map.of("recipients",preview.recipients.size()));
    }

    @PostMapping("/{id}/release")
    Result release(Principal actor,@PathVariable long id){
        long user=store.user(actor);
        lock();
        var w=matcher.one(user,id);
        if(!w.latest())throw stale();
        if(w.released()==null)db.update("update weather_scope set released_at=? where weather_id=?",now(),id);
        // Include recipients of earlier versions even if they have since returned.
        var sent=db.query("""
            select distinct n.user_id,t.vessel_id,a.enabled,v.vessel_no from weather_target t
            join weather old_w on old_w.id=t.weather_id join vessel v on v.id=t.vessel_id
            join notice n on n.dedup=concat('WEATHER:',t.weather_id,':',t.vessel_id)
            join account a on a.id=n.user_id
            where old_w.source_no=(select source_no from weather where id=?) and n.status='SENT'
            and not exists(select 1 from weather prev join weather_scope ps on ps.weather_id=prev.id
                where prev.source_no=old_w.source_no and prev.id<>? and prev.revision>=old_w.revision and ps.released_at is not null)
            """,(r,i)->new Recipient(r.getLong(2),0,r.getLong(1),"",r.getBoolean(3),r.getString(4)),id,id);
        for(var r:sent)store.notify(r.user,"WEATHER","WEATHER:CLEAR:"+id+":"+r.vessel,"预警解除",
            r.number+" · "+w.source()+" V"+w.revision()+" "+w.kind()+"预警已解除。",id,r.enabled);
        return store.audit.write(user,"WEATHER_RELEASE","weather:"+id,Map.of(),Map.of("recipients",sent.size()));
    }
}
