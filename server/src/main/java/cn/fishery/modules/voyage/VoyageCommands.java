package cn.fishery.modules.voyage;

import cn.fishery.modules.compliance.*;
import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.voyage.VoyageStore.*;

@Service
public class VoyageCommands {
    private final VoyageStore store;
    private final JdbcTemplate db;
    private final ComplianceService engine;
    private final VesselFacts facts;
    private final ArrivalCheck arrivals;
    private final AuditService audit;
    VoyageCommands(VoyageStore store,ComplianceService engine,VesselFacts facts,ArrivalCheck arrivals,AuditService audit){
        this.store=store;this.db=store.db;this.engine=engine;this.facts=facts;this.arrivals=arrivals;this.audit=audit;
    }
    record Command(Integer version,String action,Plan plan,String reason,String remark,OffsetDateTime actualTime,Long actualPort){}
    record Replay(String digest,String response){}
    private String digest(Object input){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(store.encode(input).getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    private static final Set<String> ACTIONS=Set.of("PRECHECK","APPROVE","DEPART","ARRIVE","RETURN","WITHDRAW",
            "CANCEL","CLOSE","REJECT_ARRIVAL","REQUEST_REVIEW","RECHECK");
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result execute(Principal principal,long id,String route,String key,Command cmd){
        Actor actor=store.actor(principal);
        if(key==null||!key.matches("[A-Za-z0-9._:-]{1,96}"))throw bad("请提供有效请求编号");
        String op=switch(route){
            case "create"->"CREATE";case "edit"->"EDIT";case "submit"->"SUBMIT";default->cmd.action();
        };
        if(op==null||route.equals("actions")&&!ACTIONS.contains(op))throw bad("未知的航次动作");
        if(route.equals("create")&&cmd.plan()==null)throw bad("请填写航次计划");
        String permission=switch(op){
            case "APPROVE","RETURN","RECHECK","DEPART"->"approve";
            case "REJECT_ARRIVAL","CLOSE"->"close";
            case "CANCEL"->actor.can("apply")?"apply":"approve";
            default->"apply";
        };
        if(!actor.can(permission))throw new ResponseStatusException(FORBIDDEN,"无此项航次权限");
        String path="POST /voyages/"+id+"/"+route;
        String hash=digest(cmd);
        var b=store.boat(actor,route.equals("create")?cmd.plan().vesselId():store.vessel(id),true);
        Trip trip=route.equals("create")?null:store.trip(actor,id,true);
        if(trip==null&&(!actor.can("apply")||!b.mine()))throw new ResponseStatusException(FORBIDDEN,"仅可为本人或授权船舶报备");
        db.update("delete from request_record where user_id=? and route=? and token=? and expires_at<=current_timestamp",actor.id(),path,key);
        db.update("""
            insert into request_record(user_id,route,token,digest,expires_at) values(?,?,?,?,?)
            on duplicate key update digest=digest
            """,actor.id(),path,key,hash,now().plusHours(24));
        var replay=db.queryForObject("select digest,response from request_record where user_id=? and route=? and token=? for update",
            (r,i)->new Replay(r.getString(1),r.getString(2)),actor.id(),path,key);
        if(!hash.equals(replay.digest()))throw new ResponseStatusException(CONFLICT,"同一请求编号不能用于不同内容");
        if(replay.response()!=null)return store.decode(replay.response(),Result.class);
        Result result;
        if(trip==null)result=create(actor,b,cmd.plan());
        else{
            if(!Objects.equals(trip.version(),cmd.version()))throw stale();
            if(!store.actions(actor,trip,b).contains(op))throw new ResponseStatusException(FORBIDDEN,"当前身份或航次状态不允许该操作");
            result=change(actor,trip,b,op,cmd);
        }
        db.update("update request_record set response=? where user_id=? and route=? and token=?",store.encode(result),actor.id(),path,key);
        return result;
    }
    private Result create(Actor a,Boat b,Plan p){
        store.checkPlan(b,p);
        if(!db.queryForList("select id from voyage where vessel_id=? and state not in ('CLOSED','CANCELLED')",Long.class,p.vesselId()).isEmpty())
            throw new ResponseStatusException(CONFLICT,"该船已有未结束航次，请先处理原航次");
        String number="HC"+now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"))+"-"+UUID.randomUUID().toString().substring(0,8).toUpperCase(Locale.ROOT);
        db.update("""
            insert into voyage(voyage_no,vessel_id,port_id,depart_port_id,return_port_id,applicant_id,plan_start,plan_end,plan,state)
            values(?,?,?,?,?,?,?,?,?,'DRAFT')
            """,number,p.vesselId(),b.port(),p.departPort(),p.returnPort(),a.id(),local(p.start()),local(p.end()),store.encode(p));
        return finish(a,store.trip(a,store.lastId(),false),"CREATE","NEW","",null);
    }
    private Result change(Actor a,Trip t,Boat b,String op,Command cmd){
        String state=t.state(),status=t.status();
        long declaration=t.declaration();
        String reason=Objects.toString(op.equals("SUBMIT")?cmd.remark():cmd.reason(),"").strip();
        if(reason.length()>160)throw bad("说明请控制在 160 字以内");
        if(Set.of("RETURN","WITHDRAW","CANCEL","REJECT_ARRIVAL","REQUEST_REVIEW","RECHECK").contains(op)&&reason.isBlank())
            throw bad("请填写操作原因");
        var time=cmd.actualTime()==null?null:local(cmd.actualTime());
        if(Set.of("DEPART","ARRIVE").contains(op)&&(time==null||time.isAfter(now())||time.getYear()<1000||time.getNano()!=0))
            throw bad("实际时间不能为空或晚于当前时间");
        ComplianceService.Receipt receipt=null;
        switch(op){
            case "EDIT" -> {
                var p=cmd.plan();
                store.checkPlan(b,p);
                db.update("update voyage set plan=?,plan_start=?,plan_end=?,depart_port_id=?,return_port_id=? where id=?",
                    store.encode(p),local(p.start()),local(p.end()),p.departPort(),p.returnPort(),t.id());
                if("LIMIT".equals(status))status="CORRECTION";
            }
            case "PRECHECK","SUBMIT","RECHECK","APPROVE","DEPART" -> {
                var p=t.plan();
                var at=op.equals("DEPART")?time:local(p.start());
                boolean submit=op.equals("SUBMIT"),pre=op.equals("PRECHECK");
                if((submit||pre)&&at.isBefore(now()))throw bad("请更新计划，预计出港时间不得早于当前时间");
                if(p.crew().isEmpty())throw bad("请先编辑航次并选择出航人员");
                if(op.equals("DEPART")){
                    var approved=db.queryForObject("select max(created_at) from voyage_event where voyage_id=? and action='APPROVE' and new_state='APPROVED'",LocalDateTime.class,t.id());
                    if(approved==null||time.isBefore(approved.withNano(0)))throw bad("出港时间不能早于批准时间");
                }
                var selected=new TreeSet<>(p.crew());
                for(long person:selected)db.queryForList("select id from crew where id=? for update",Long.class,person);
                var roster=store.roster(t.vessel(),at).stream().filter(m->selected.contains(m.id())).toList();
                boolean valid=roster.size()==selected.size()&&"ACTIVE".equals(b.status())&&p.operation().equals(b.ship().operation())
                        &&store.zones(b,at).contains(p.zone());
                if(!submit&&!pre){
                    var form=store.decode(db.queryForObject("select form_json from declaration where id=?",String.class,declaration),
                            com.fasterxml.jackson.databind.JsonNode.class);
                    for(var item:form.path("members")){
                        if(roster.stream().noneMatch(m->m.id()==item.path("id").asLong()&&m.assignment()==item.path("assignment").asLong()
                                &&m.duty().equals(item.path("duty").asText())))valid=false;
                    }
                }
                if(!valid&&(submit||pre))throw bad("船舶、作业区或人员任职已变更，请更新报备计划");
                if(submit){
                    db.update("insert into declaration(voyage_id,revision,form_json,status,submitted_at) values(?,?,?,'PENDING',current_timestamp(3))",t.id(),t.revision()+1,
                        store.encode(Map.of("plan",p,"members",roster,"applicant",a.id(),"remark",reason)));
                    declaration=store.lastId();
                    db.update("update voyage set applicant_id=? where id=?",a.id(),t.id());
                }
                try{
                    // Serialize warning publication/release with final departure checks.
                    db.queryForList("select id from permission where code='emergency:manage' for update");
                    var input=facts.collect(b.ship(),at,selected,t.port(),local(p.end()),p.zone());
                    receipt=engine.record(t.id(),pre?null:declaration,op,b.ship().name(),b.ship().version(),at,input,Map.of("plan",p,"members",roster),valid);
                }catch(RuntimeException ex){
                    throw new ResponseStatusException(SERVICE_UNAVAILABLE,"核验服务异常，航次未变更",ex);
                }
                String decision=receipt.snapshot().report().decision();
                if("ERROR".equals(decision))throw new ResponseStatusException(SERVICE_UNAVAILABLE,"未完成核验，请检查规则和资料");
                if(!pre){
                    if(!valid||!decision.equals("ALLOW")){
                        state="CORRECTION";status=valid?decision:"CORRECTION";
                        if(!valid)reason="船舶、作业区或人员任职已变化，请补正。"+reason;
                    }else if(op.equals("DEPART")){
                        state=status="AT_SEA";
                        db.update("update voyage set departed_at=? where id=?",at,t.id());
                        for(var m:roster)db.update("insert into voyage_crew(voyage_id,crew_id,duty,snapshot) values(?,?,?,?)",
                            t.id(),m.id(),m.duty(),store.encode(Map.of("member",m,"audit",receipt.id())));
                    }else if(op.equals("APPROVE"))state=status="APPROVED";
                    else state=status="PENDING";
                }
            }
            case "REQUEST_REVIEW" -> status="REVIEW";
            case "WITHDRAW","RETURN" -> {state="CORRECTION";status=op;}
            case "CANCEL" -> state=status="CANCELLED";
            case "ARRIVE" -> {
                if(cmd.actualPort()==null||time.isBefore(t.departed()))throw bad("请选择回港港口，时间不得早于出港");
                store.port(cmd.actualPort());
                db.update("update voyage set arrived_at=?,actual_port_id=? where id=?",time,cmd.actualPort(),t.id());
                reason="实际回港 "+time+" · 港口 #"+cmd.actualPort()+" "+reason;
                state=status="RETURNED";
            }
            case "REJECT_ARRIVAL" -> {
                db.update("update voyage set arrived_at=null,actual_port_id=null where id=?",t.id());
                state=status="AT_SEA";
            }
            case "CLOSE" -> {
                var finding=arrivals.inspect(t);
                if(!finding.exceptions().isEmpty()&&reason.isBlank())throw bad("存在轨迹、港口或告警异常，请填写核销说明");
                reason=finding.track()+" · 未结告警 "+finding.alerts()+" 条。"+reason;
                db.update("update alert set recovered_at=?,version=version+1 where voyage_id=? and kind='OFFLINE' and recovered_at is null",now(),t.id());
                db.update("update device_binding set end_at=? where vessel_id=? and device_no=? and end_at is null and start_at<?",now(),t.vessel(),"SIM-"+t.id(),now());
                state=status="CLOSED";
            }
            default -> throw bad("不支持的操作");
        }
        if(declaration>0&&!op.equals("PRECHECK")&&(declaration!=t.declaration()||!Objects.equals(status,t.status())))
            db.update("update declaration set status=?,version=version+1 where id=?",status,declaration);
        if(db.update("update voyage set state=?,version=version+1 where id=? and version=? and state=?",state,t.id(),t.version(),t.state())!=1)
            throw stale();
        return finish(a,store.trip(a,t.id(),false),op,t.state(),reason,receipt);
    }

    private Result finish(Actor a,Trip t,String action,String old,String reason,ComplianceService.Receipt receipt){
        db.update("insert into voyage_event(voyage_id,actor_id,action,old_state,new_state,reason,audit_id) values(?,?,?,?,?,?,?)",
            t.id(),a.id(),action,old,t.state(),reason,receipt==null?null:receipt.id());
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("id",String.valueOf(t.id()));data.put("state",t.state());data.put("version",t.version());data.put("revision",t.revision());
        if(receipt!=null){
            var report=receipt.snapshot().report();
            data.put("auditId",receipt.id());
            data.put("audit",Map.of("id",receipt.id(),"decision",report.decision(),"hits",report.hits()));
        }
        var log=audit.write(a.id(),"VOYAGE_"+action,"voyage:"+t.id(),Map.of("state",old),Map.of(
            "state",t.state(),"version",t.version(),"revision",t.revision(),"auditId",receipt==null?0:receipt.id()),reason);
        if(!Set.of("CREATE","EDIT","PRECHECK").contains(action)){
            var users=db.queryForList("""
                select distinct a.id from account a join account_role ar on ar.user_id=a.id
                join role_permission rp on rp.role_id=ar.role_id join permission p on p.id=rp.permission_id
                where a.enabled=true and a.id<>? and p.code='voyage:read'
                and (a.id=(select owner_id from vessel where id=?) or (a.id=? and exists(
                select 1 from vessel_acl ac where ac.user_id=a.id and ac.vessel_id=? and ac.start_at<=current_timestamp(3)
                and (ac.end_at is null or ac.end_at>current_timestamp(3)))) or exists(
                select 1 from account_port ap where ap.port_id=? and ap.user_id=a.id))
                """,Long.class,a.id(),t.vessel(),t.applicant(),t.vessel(),t.port());
            String body=store.encode(Map.of("type","VOYAGE","title","航次进度更新","text",t.number()+" 有新的办理记录，请查看航次详情。",
                "key",String.valueOf(t.id()),"scope",""));
            for(long user:users)db.update("insert into notice(user_id,dedup,body,status,attempts) values(?,?,?,'SENT',1)",
                    user,"VOYAGE:"+t.id()+":"+t.version(),body);
        }
        return new Result("OK","",data,log.requestId());
    }
}
