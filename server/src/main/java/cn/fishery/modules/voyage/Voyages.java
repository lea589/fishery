package cn.fishery.modules.voyage;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.voyage.VoyageStore.*;
import static cn.fishery.modules.voyage.VoyageCommands.Command;

@RestController
@RequestMapping("/api/v1/voyages")
public class Voyages {
    private final VoyageStore store;
    private final VoyageCommands commands;
    private final ArrivalCheck arrivals;
    Voyages(VoyageStore store,VoyageCommands commands,ArrivalCheck arrivals){
        this.store=store;this.commands=commands;this.arrivals=arrivals;
    }
    @PostMapping
    Result create(Principal user,@RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody Plan plan){
        return commands.execute(user,0,"create",key,new Command(null,null,plan,null,null,null,null));
    }
    @PostMapping("/{id}/{route:edit|submit|actions}")
    Result update(Principal user,@PathVariable long id,@PathVariable String route,
                  @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody Command cmd){
        return commands.execute(user,id,route,key,cmd);
    }
    @GetMapping("/options")
    Result options(Principal user){
        var a=store.actor(user);
        var boats=store.db.query("select v.id,concat(v.vessel_no,' · ',v.name),v.port_id,v.operation_type from vessel v where v.status='ACTIVE' and "
            +MINE+" order by v.id",(r,i)->Map.of("id",r.getLong(1),"name",r.getString(2),"port",r.getLong(3),"operation",r.getString(4)),a.id(),a.id());
        return Result.ok(Map.of("boats",a.can("apply")?boats:List.of(),"ports",store.db.query("select id,name from port order by id",
            (r,i)->Map.of("id",r.getLong(1),"name",r.getString(2)))));
    }
    @GetMapping("/roster")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Result roster(Principal user,@RequestParam long vessel,@RequestParam OffsetDateTime at){
        var a=store.actor(user);
        var b=store.boat(a,vessel,false);
        if(!b.mine()||!a.can("apply"))throw missing();
        return Result.ok(Map.of("members",store.roster(vessel,local(at)),"zones",store.zones(b,local(at))));
    }
    record Filter(String keyword,String state,Long port,LocalDate start,LocalDate end,Integer page,Integer size){}
    record Row(long id,String number,String boat,String port,String applicant,String state,String status,
               LocalDateTime start,LocalDateTime end,String decision,int revision){}
    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Result list(Principal user,@ModelAttribute Filter f){
        long uid=store.actor(user).id();
        int page=f.page()==null?1:f.page(),size=f.size()==null?20:f.size();
        if(page<1||size<1||size>100||f.start()!=null&&f.end()!=null&&f.start().isAfter(f.end()))throw bad("请检查日期和分页参数");
        String from="""
            from voyage y join vessel v on v.id=y.vessel_id join port p on p.id=y.port_id join account a on a.id=y.applicant_id
            left join declaration d on d.id=(select max(l.id) from declaration l where l.voyage_id=y.id)
            where
            """+SCOPE;
        var params=new ArrayList<Object>(List.of(uid,uid,uid));
        if(f.port()!=null){from+=" and y.port_id=?";params.add(f.port());}
        if(f.state()!=null&&!f.state().isBlank()){from+=" and y.state=?";params.add(f.state());}
        if(f.keyword()!=null&&!f.keyword().isBlank()){
            from+=" and concat(v.vessel_no,' ',v.name,' ',y.voyage_no) like ?";params.add("%"+f.keyword().strip()+"%");
        }
        if(f.start()!=null){from+=" and y.plan_start>=?";params.add(f.start());}
        if(f.end()!=null){from+=" and y.plan_start<?";params.add(f.end().plusDays(1));}
        long total=store.db.queryForObject("select count(*) "+from,Long.class,params.toArray());
        params.add(size);params.add((page-1L)*size);
        var rows=store.db.query("""
            select y.id,y.voyage_no,concat(v.vessel_no,' · ',v.name),p.name,a.display_name,y.state,d.status,y.plan_start,y.plan_end,
            (select e.decision from audit_run e where e.voyage_id=y.id order by e.id desc limit 1),d.revision
            """+from+" order by y.id desc limit ? offset ?",(r,i)->new Row(r.getLong(1),r.getString(2),r.getString(3),
                r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getObject(8,LocalDateTime.class),
                r.getObject(9,LocalDateTime.class),r.getString(10),r.getInt(11)),params.toArray());
        return Result.ok(Map.of("items",rows,"total",total));
    }
    record Event(String actor,String action,String before,String after,String reason,LocalDateTime time,Long auditId){}
    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Result detail(Principal user,@PathVariable long id){
        var a=store.actor(user);
        var t=store.trip(a,id,false);
        var b=store.boat(a,t.vessel(),false);
        var db=store.db;
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("trip",t);result.put("boat",b.ship().name());result.put("actions",store.actions(a,t,b));
        result.put("events",db.query("""
            select a.display_name,e.action,e.old_state,e.new_state,e.reason,e.created_at,e.audit_id from voyage_event e
            join account a on a.id=e.actor_id where e.voyage_id=? order by e.id desc
            """,(r,i)->new Event(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                r.getObject(6,LocalDateTime.class),r.getObject(7,Long.class)),id));
        result.put("audits",db.query("select id,stage,facts from audit_run where voyage_id=? order by id desc",
            (r,i)->Map.of("id",r.getLong(1),"stage",r.getString(2),"facts",store.decode(r.getString(3),JsonNode.class)),id));
        result.put("forms",db.query("select revision,form_json from declaration where voyage_id=? order by revision desc",
            (r,i)->Map.of("revision",r.getInt(1),"form",store.decode(r.getString(2),JsonNode.class)),id));
        if(t.departed()!=null)result.put("members",db.query("select snapshot from voyage_crew where voyage_id=? order by crew_id",
            (r,i)->store.decode(r.getString(1),JsonNode.class).get("member"),id));
        else result.put("members",store.roster(t.vessel(),local(t.plan().start())).stream().filter(m->t.plan().crew().contains(m.id())).toList());
        if(t.arrived()!=null)result.put("arrival",arrivals.inspect(t));
        return Result.ok(result);
    }
}
