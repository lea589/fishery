package cn.fishery.modules.enforcement;

import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.enforcement.EnforcementStore.*;

@RestController
@RequestMapping("/api/v1/enforcement")
public class EnforcementBoard {
    final EnforcementStore store;
    final JdbcTemplate db;
    EnforcementBoard(EnforcementStore store){this.store=store;db=store.db;}
    private List<Map<String,Object>> query(String sql,List<Boat> boats){
        if(boats.isEmpty())return List.of();
        return store.rows(sql.replace(":boats",String.join(",",Collections.nCopies(boats.size(),"?"))),boats.stream().map(Boat::id).toArray());
    }
    @GetMapping
    Result board(Principal actor){
        var a=store.actor(actor);
        var boats=store.boats(a,null,false);
        var data=new LinkedHashMap<String,Object>();
        data.put("boats",boats);data.put("now",now());
        data.put("tasks",query("""
            select t.*,a.display_name from rectification t join account a on a.id=t.assignee_id
            where t.vessel_id in (:boats) order by t.id desc
            """,boats));
        data.put("logs",query("""
            select l.id,l.violation_id,l.delta,l.period_year,l.reason,l.created_at,v.vessel_id,v.kind,v.happened_at,v.status,v.alert_id
            from score_log l join violation v on v.id=l.violation_id where v.vessel_id in (:boats) order by l.id desc
            """,boats));
        data.put("ports",a.manage()?store.rows("select p.id,p.name from port p join account_port ap on ap.port_id=p.id where ap.user_id=?",a.id()):List.of());
        data.put("kinds",a.manage()?store.rows("""
            select k.*,p.name port_name from penalty_kind k join port p on p.id=k.port_id
            join account_port ap on ap.port_id=p.id where ap.user_id=? order by k.id desc
            """,a.id()):List.of());
        data.put("basis",a.manage()?store.rows("""
            select c.id,c.clause,d.title,d.revision,d.valid_from,d.valid_to from chunk c join doc_version d on d.id=c.doc_id
            where d.status='PUBLISHED' and c.strategy='CLAUSE' order by c.id
            """):List.of());
        data.put("alerts",a.tracking()?query("""
            select a.id,a.kind,a.status,a.first_at,a.last_at,a.occurrences,a.recovered_at,a.finding,a.handler_id,
            y.vessel_id,y.id voyage_id,y.voyage_no,e.id violation_id
            from alert a join voyage y on y.id=a.voyage_id join vessel v on v.id=y.vessel_id and v.port_id=y.port_id
            left join violation e on e.alert_id=a.id where y.vessel_id in (:boats) order by a.id desc
            """,boats.stream().filter(Boat::managed).toList()):List.of());
        return Result.ok(data);
    }
    @GetMapping("/violations/{id}")
    Result detail(Principal actor,@PathVariable long id){
        var a=store.actor(actor);
        var row=store.rows("""
            select v.*,a.display_name,f.file_name,s.snapshot,y.voyage_no from violation v
            join account a on a.id=v.actor_id join attachment f on f.id=v.file_id
            join violation_source s on s.violation_id=v.id left join voyage y on y.id=v.voyage_id where v.id=?
            """,id).stream().findFirst().orElseThrow(EnforcementStore::denied);
        store.boat(a,((Number)row.get("vessel_id")).longValue(),false,false);
        row.put("logs",store.rows("select delta,period_year,reason,created_at from score_log where violation_id=? order by id",id));
        return Result.ok(row);
    }
    @GetMapping("/files/{id}")
    Result download(Principal actor,@PathVariable long id){
        var a=store.actor(actor);
        var ids=db.queryForList("""
            select vessel_id from violation where file_id=? union select t.vessel_id from rectification t
            join rect_step s on s.task_id=t.id where s.file_id=?
            """,Long.class,id,id);
        var b=store.boat(a,ids.stream().findFirst().orElseThrow(EnforcementStore::denied),false,false);
        if(!(b.mine()&&a.submit())&&!db.queryForList("select id from rect_step where action='SAVE' and file_id=?",Long.class,id).isEmpty()
            &&db.queryForList("select id from rect_step where action='SUBMIT' and file_id=?",Long.class,id).isEmpty())throw denied();
        return Result.ok(Base64.getEncoder().encodeToString(db.queryForObject("select content from enforcement_file where attachment_id=?",byte[].class,id)));
    }
    record Kind(long port,String name,String type,int points,LocalDate start,LocalDate end){}
    @PostMapping("/kinds")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    Result publish(Principal actor,@RequestBody Kind k){
        var a=store.actor(actor);
        if(!a.manage()||db.queryForList("select p.id from port p join account_port ap on ap.port_id=p.id where ap.user_id=? and p.id=? for update",Long.class,a.id(),k.port).isEmpty())throw denied();
        String name=text(k.name,48,"违规类型"),type=text(k.type,64,"船型");
        if(k.start==null||k.start.getYear()<1000||k.start.getYear()>9998||k.end!=null&&(!k.end.isAfter(k.start)||k.end.getYear()>9999)
            ||k.points<1||k.points>99)throw bad("请核对生效期和分值");
        if(!db.queryForList("""
            select id from penalty_kind where port_id=? and name=? and (vessel_type=? or vessel_type='*' or ?='*')
            and (valid_to is null or valid_to>?) and valid_from<?
            """,Long.class,k.port,name,type,type,k.start,k.end==null?LocalDate.of(9999,12,31):k.end).isEmpty())
            throw bad("该范围已有同时生效的同名类型");
        db.update("insert into penalty_kind(port_id,name,vessel_type,points,valid_from,valid_to) values(?,?,?,?,?,?)",k.port,name,type,k.points,k.start,k.end);
        return store.audit.write(a.id(),"PENALTY_PUBLISH","kind:"+store.id(),Map.of(),k);
    }
    record End(LocalDate end){}
    @PostMapping("/kinds/{id}/end")
    @Transactional
    Result end(Principal actor,@PathVariable long id,@RequestBody End input){
        var a=store.actor(actor);
        if(!a.manage())throw denied();
        if(input.end==null||!input.end.isAfter(now().toLocalDate())||input.end.getYear()>9999)throw bad("请选择未来的失效日期");
        if(db.update("""
            update penalty_kind set valid_to=? where id=? and valid_from<? and valid_to is null
            and port_id in (select port_id from account_port where user_id=?)
            """,input.end,id,input.end,a.id())!=1)throw stale();
        return store.audit.write(a.id(),"PENALTY_END","kind:"+id,Map.of(),input);
    }
}
