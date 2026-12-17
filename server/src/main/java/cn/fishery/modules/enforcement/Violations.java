package cn.fishery.modules.enforcement;

import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.enforcement.EnforcementStore.*;
import cn.fishery.modules.tracking.Tracking;

@RestController
@RequestMapping("/api/v1")
@Transactional(isolation=Isolation.READ_COMMITTED)
public class Violations {
    private final EnforcementStore store;
    private final JdbcTemplate db;
    private final Tracking tracking;
    Violations(EnforcementStore store,Tracking tracking){this.store=store;db=store.db;this.tracking=tracking;}
    record Form(long vessel,long kind,LocalDateTime happened,String facts,long basis,Proof proof){}
    @PostMapping("/enforcement/violations")
    Result manual(Principal actor,@RequestBody Form form){return register(store.actor(actor),form,null);}
    @PostMapping("/alerts/{id}/violations")
    Result fromAlert(Principal actor,@PathVariable long id,@RequestBody Form form){return register(store.actor(actor),form,id);}

    private Result register(Actor a,Form f,Long alert){
        Boat boat=store.boat(a,f.vessel,true,true);
        if(boat.mine())throw denied();
        Long voyage=null;
        var at=f.happened;
        var snapshot=new LinkedHashMap<String,Object>();
        if(alert!=null){
            if(!a.tracking())throw denied();
            var source=store.rows("""
                select y.id voyage_id,a.first_at,a.last_at,a.kind,a.status,a.finding,a.evidence from alert a
                join voyage y on y.id=a.voyage_id where a.id=? and y.vessel_id=? and y.port_id=? for update
                """,alert,f.vessel,boat.port()).stream().findFirst().orElseThrow(EnforcementStore::denied);
            var existing=db.queryForList("select id from violation where alert_id=?",Long.class,alert);
            if(!existing.isEmpty())return receipt(existing.get(0));
            if(!"CONFIRMED".equals(source.get("status")))throw bad("请先认领并确认告警");
            voyage=((Number)source.get("voyage_id")).longValue();
            at=(LocalDateTime)source.get("first_at");
            snapshot.put("alert",source);
        }
        if(at==null||at.getYear()<1000||at.isAfter(now()))throw bad("发生时间不得晚于当前时刻");
        var day=at.toLocalDate();
        var kind=store.rows("""
            select name,points,vessel_type,valid_from,valid_to from penalty_kind where id=? and port_id=?
            and (vessel_type='*' or vessel_type=?) and valid_from<=? and (valid_to is null or valid_to>?) for update
            """,f.kind,boat.port(),boat.type(),day,day).stream().findFirst().orElseThrow(()->bad("类型不适用于该船或发生日期"));
        var basis=store.rows("""
            select d.title,d.revision,c.clause,c.content from chunk c join doc_version d on d.id=c.doc_id
            where c.id=? and c.strategy='CLAUSE' and d.status='PUBLISHED' and d.valid_from<=? and (d.valid_to is null or d.valid_to>?) for update
            """,f.basis,day,day).stream().findFirst().orElseThrow(()->bad("依据版本在发生日不可用"));
        snapshot.put("basis",basis);snapshot.put("kind",kind);
        int points=((Number)kind.get("points")).intValue(),year=day.getYear();
        String facts=text(f.facts,3000,"事实说明");
        long file=store.save(f.proof,a.id());
        db.update("""
            insert into violation(vessel_id,voyage_id,alert_id,kind,happened_at,facts,chunk_id,file_id,actor_id,status)
            values(?,?,?,?,?,?,?,?,?,'ACTIVE')
            """,boat.id(),voyage,alert,kind.get("name"),at,facts,f.basis,file,a.id());
        long id=store.id();
        db.update("insert into violation_source(violation_id,kind_id,snapshot) values(?,?,?)",id,f.kind,store.encode(snapshot));
        db.update("insert into score_log(violation_id,period_year,delta,reason) values(?,?,?,?)",id,year,points,kind.get("name"));
        if(alert!=null)tracking.registered(a.id(),voyage,alert,id);
        int total=db.queryForObject("""
            select sum(l.delta) from score_log l join violation v on v.id=l.violation_id where v.vessel_id=? and l.period_year=?
            """,Integer.class,boat.id(),year);
        store.notify(boat.owner(),"NEW:"+id,"违规登记",boat.number()+" · "+kind.get("name")+" · 记 "+points+" 分","violation",id);
        if(total>=12&&total-points<12){
            var users=new HashSet<>(store.staff(boat.port()));users.add(boat.owner());
            for(long user:users)store.notify(user,"LIMIT:"+boat.id()+":"+year,"年度记分达到 12 分",boat.number()+" · "+year+" 年累计 "+total+" 分，请核查。","violation",id);
        }
        store.audit.write(a.id(),"VIOLATION_CREATE","violation:"+id,Map.of(),Map.of("vessel",boat.id(),"points",points,"year",year));
        return receipt(id);
    }
    private Result receipt(long id){
        return Result.ok(Map.of("id",id,"points",db.queryForObject("select sum(delta) from score_log where violation_id=?",Integer.class,id),
            "tasks",db.queryForList("select id from rectification where violation_id=?",Long.class,id)));
    }
    record Reverse(String reason){}
    @PostMapping("/enforcement/violations/{id}/reverse")
    Result reverse(Principal actor,@PathVariable long id,@RequestBody Reverse input){
        var a=store.actor(actor);
        long vessel=db.queryForList("select vessel_id from violation where id=?",Long.class,id).stream().findFirst().orElseThrow(EnforcementStore::denied);
        var b=store.boat(a,vessel,true,true);
        if(b.mine())throw denied();
        String reason=text(input.reason,200,"撤销原因");
        if("REVOKED".equals(db.queryForObject("select status from violation where id=? for update",String.class,id)))return receipt(id);
        if(db.update("""
            insert into score_log(violation_id,period_year,delta,reversal_id,reason)
            select violation_id,period_year,-delta,id,? from score_log where violation_id=? and reversal_id is null
            """,reason,id)!=1)throw stale();
        db.update("update violation set status='REVOKED',version=version+1 where id=?",id);
        store.notify(b.owner(),"REVERSE:"+id,"违规已撤销",b.number()+" · 已按原年度冲销。"+reason,"violation",id);
        store.audit.write(a.id(),"VIOLATION_REVERSE","violation:"+id,Map.of(),Map.of("status","REVOKED"),reason);
        return receipt(id);
    }
}
