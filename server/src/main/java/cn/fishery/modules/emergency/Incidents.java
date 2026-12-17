package cn.fishery.modules.emergency;

import cn.fishery.shared.Result;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.emergency.EmergencyStore.*;

@RestController
@RequestMapping("/api/v1/emergency/incidents")
public class Incidents {
    private final EmergencyStore store;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    Incidents(EmergencyStore store,PlatformTransactionManager manager){
        this.store=store;db=store.db;tx=new TransactionTemplate(manager);
    }
    private static final String HANDLERS="""
        select distinct a.id,a.display_name,ap.port_id from account a join account_port ap on ap.user_id=a.id
        join account_role ar on ar.user_id=a.id join role_permission rp on rp.role_id=ar.role_id
        join permission p on p.id=rp.permission_id where a.enabled=true and p.code='emergency:manage'
        """;
    @GetMapping
    Result list(Principal actor){
        long user=store.user(actor);
        return Result.ok(Map.of(
            "now",now(),
            "ports",store.rows("select p.id,p.name from port p join account_port ap on ap.port_id=p.id where ap.user_id=?",user),
            "ships",store.rows("""
                select v.id,v.port_id,v.vessel_no,v.name from vessel v join account_port ap on ap.port_id=v.port_id
                where ap.user_id=? order by v.vessel_no
                """,user),
            "handlers",store.rows(HANDLERS+" and ap.port_id in (select port_id from account_port where user_id=?)",user),
            "alerts",store.rows("""
                select a.id,a.kind,y.vessel_id,y.voyage_no,a.first_at from alert a join voyage y on a.voyage_id=y.id
                join account_port ap on ap.port_id=y.port_id join vessel v on v.id=y.vessel_id and v.port_id=y.port_id
                where ap.user_id=? and a.status not in ('DISMISSED','CLOSED','RESOLVED')
                and not exists(select 1 from incident i where i.alert_id=a.id) order by a.id desc
                """,user),
            "items",store.rows("""
                select i.id,i.vessel_id,i.alert_id,i.weather_id,i.summary,i.severity,i.handler_id,i.reported_at,i.deadline,
                i.responded_at,i.status,i.version,s.port_id,s.location_text,v.vessel_no,v.name,a.display_name,
                (select count(*) from incident_step st where st.incident_id=i.id and st.action='ESCALATE') escalated
                from incident i join incident_scope s on s.incident_id=i.id join account_port ap on ap.port_id=s.port_id
                join vessel v on v.id=i.vessel_id join account a on a.id=i.handler_id where ap.user_id=? order by i.id desc
                """,user)));
    }

    private static final String ACCESS="""
        from incident i join incident_scope s on s.incident_id=i.id join account_port ap on ap.port_id=s.port_id
        where i.id=? and ap.user_id=?
        """;
    @GetMapping("/{id}")
    Result steps(Principal actor,@PathVariable long id){
        if(db.queryForList("select i.id "+ACCESS,Long.class,id,store.user(actor)).isEmpty())throw denied();
        return Result.ok(store.rows("""
            select st.id,st.action,st.created_at,st.detail,a.display_name,f.file_name from incident_step st
            left join account a on a.id=st.actor_id left join attachment f on f.id=st.file_id
            where st.incident_id=? order by st.id
            """,id));
    }
    @GetMapping("/{id}/files/{step}")
    Result file(Principal actor,@PathVariable long id,@PathVariable long step){
        long user=store.user(actor);
        return Result.ok(db.query("""
            select d.content from incident_step st join incident_document d on d.attachment_id=st.file_id
            where st.id=? and st.incident_id=? and exists(select i.id
            """+ACCESS+")",(r,i)->Base64.getEncoder().encodeToString(r.getBytes(1)),step,id,id,user)
            .stream().findFirst().orElseThrow(EmergencyStore::denied));
    }
    record Report(long vessel,Long alert,Long weather,String location,String summary,int severity,long handler){}
    @PostMapping
    @Transactional(isolation=Isolation.READ_COMMITTED)
    Result report(Principal actor,@RequestBody Report input){
        long user=store.user(actor);
        long port=db.queryForList("select port_id from vessel where id=? for update",Long.class,input.vessel).stream()
            .findFirst().orElseThrow(EmergencyStore::denied);
        String code=store.port(user,port);
        if(!Set.of(1,2,3).contains(input.severity))throw bad("请选择工单等级");
        if(store.rows(HANDLERS+" and a.id=? and ap.port_id=?",input.handler,port).isEmpty())throw bad("责任人须为本港有效监管员");
        if(input.alert!=null&&input.weather!=null)throw bad("只能关联一个事件来源");
        if(input.alert!=null){
            if(db.queryForList("""
                select a.id from alert a join voyage y on y.id=a.voyage_id where a.id=? and y.vessel_id=? and y.port_id=?
                and a.status not in ('DISMISSED','CLOSED','RESOLVED') for update
                """,Long.class,input.alert,input.vessel,port).isEmpty())throw denied();
            if(!db.queryForList("select id from incident where alert_id=?",Long.class,input.alert).isEmpty())throw stale();
        }
        if(input.weather!=null&&db.queryForList("""
            select s.weather_id from weather_scope s join weather_target t on t.weather_id=s.weather_id
            where s.weather_id=? and s.port_id=? and t.vessel_id=?
            """,Long.class,input.weather,port,input.vessel).isEmpty())throw denied();
        String location=text(input.location,160,"位置"),summary=text(input.summary,1000,"事件摘要");
        int minutes=switch(input.severity){case 3->store.settings.responseMinutes(code);case 2->30;default->60;};
        var at=now();
        db.update("""
            insert into incident(vessel_id,alert_id,weather_id,summary,severity,handler_id,reported_at,deadline,status)
            values(?,?,?,?,?,?,?,?,'WAITING')
            """,input.vessel,input.alert,input.weather,summary,input.severity,input.handler,at,at.plusMinutes(minutes));
        long id=store.id();
        db.update("insert into incident_scope(incident_id,port_id,location_text) values(?,?,?)",id,port,location);
        step(id,user,"REPORT",location+" · "+summary+" · "+minutes+" 分钟内响应",null,at);
        store.notify(input.handler,"INCIDENT","INCIDENT:"+id,"待响应工单 #"+id,"请于 "+at.plusMinutes(minutes)+" 前响应。",id,true);
        store.audit.write(user,"INCIDENT_REPORT","incident:"+id,Map.of(),input);
        return Result.ok(id);
    }
    private void step(long id,Long actor,String action,String detail,Long file,LocalDateTime at){
        db.update("insert into incident_step(incident_id,actor_id,action,detail,file_id,created_at) values(?,?,?,?,?,?)",id,actor,action,detail,file,at);
    }

    @Scheduled(fixedDelay=30000,initialDelay=30000)
    public void scan(){scanAt(now());}
    public void scanAt(LocalDateTime at){
        for(long id:db.queryForList("""
            select i.id from incident i join incident_scope s on s.incident_id=i.id
            where i.status='WAITING' and i.deadline<? and not exists(
            select 1 from incident_step st where st.incident_id=i.id and st.action='ESCALATE')
            """,Long.class,at)){
            try{
                tx.executeWithoutResult(s->{
                    if(!db.queryForList("select id from incident where id=? and status='WAITING' and deadline<? for update",Long.class,id,at).isEmpty())
                        escalate(id,at);
                });
            }catch(RuntimeException e){
                org.slf4j.LoggerFactory.getLogger(getClass()).error("工单 {} 升级失败，下轮重试",id,e);
            }
        }
    }
    private void escalate(long id,LocalDateTime at){
        if(!db.queryForList("select id from incident_step where incident_id=? and action='ESCALATE' for update",Long.class,id).isEmpty())return;
        var people=db.queryForList("""
            select distinct a.id from account a join account_role ar on ar.user_id=a.id join app_role r on r.id=ar.role_id
            where r.code='ADMIN' and a.enabled=true
            """,Long.class);
        if(people.isEmpty())people=db.queryForList("""
            select distinct ap.user_id from account_port ap join incident_scope s on ap.port_id=s.port_id
            join account a on a.id=ap.user_id join account_role ar on ar.user_id=a.id
            join role_permission rp on rp.role_id=ar.role_id join permission p on p.id=rp.permission_id
            where s.incident_id=? and a.enabled=true and p.code='emergency:manage'
            """,Long.class,id);
        if(people.isEmpty())return;
        for(long user:people)store.notify(user,"INCIDENT","INCIDENT:ESCALATE:"+id,"首响超时 · 工单 #"+id,"请督促值班人员立即处理。",id,true);
        step(id,null,"ESCALATE","一级超时提醒已发送 · "+people.size()+" 人",null,at);
    }

    record Action(int version,String action,String detail,String result,String filename,String content){}
    record State(String status,long handler,LocalDateTime deadline,int version){}
    @PostMapping("/{id}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    Result act(Principal actor,@PathVariable long id,@RequestBody Action input){
        long user=store.user(actor);
        var state=db.query("select i.status,i.handler_id,i.deadline,i.version "+ACCESS+" for update",
            (r,i)->new State(r.getString(1),r.getLong(2),r.getObject(3,LocalDateTime.class),r.getInt(4)),id,user)
            .stream().findFirst().orElseThrow(EmergencyStore::denied);
        if(input.version!=state.version)throw stale();
        var at=now();
        String op=text(input.action,20,"动作"),detail=text(input.detail,2000,"处置内容"),next;
        Long file=null;
        switch(op){
            case "RESPOND" -> {
                if(!state.status.equals("WAITING")||user!=state.handler)throw stale();
                if(at.isAfter(state.deadline))escalate(id,at);
                db.update("update incident set responded_at=? where id=?",at,id);
                next="HANDLING";
            }
            case "FINISH" -> {
                if(!state.status.equals("HANDLING")||user!=state.handler)throw stale();
                detail+=" · 结果："+text(input.result,1000,"处置结果");
                if(input.content!=null)file=saveFile(input,user);
                next="REVIEW";
            }
            case "ARCHIVE" -> {
                if(!state.status.equals("REVIEW"))throw stale();
                next="ARCHIVED";
            }
            case "CORRECT" -> {
                if(!state.status.equals("ARCHIVED"))throw stale();
                next=state.status;
            }
            default -> throw bad("未知操作");
        }
        db.update("update incident set status=?,version=version+1 where id=?",next,id);
        step(id,user,op,detail,file,at);
        return store.audit.write(user,"INCIDENT_"+op,"incident:"+id,state,Map.of("status",next),detail);
    }
    private long saveFile(Action input,long user){
        String name=text(input.filename,255,"文件名");
        byte[] bytes;
        try{bytes=Base64.getDecoder().decode(input.content);}catch(IllegalArgumentException e){throw bad("附件编码错误");}
        if(bytes.length==0||bytes.length>3145728)throw bad("附件须在 3 MB 以内");
        try{
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)","incident/"+UUID.randomUUID(),name,hash,user);
        }catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
        long file=store.id();
        db.update("insert into incident_document(attachment_id,content) values(?,?)",file,bytes);
        return file;
    }
}
