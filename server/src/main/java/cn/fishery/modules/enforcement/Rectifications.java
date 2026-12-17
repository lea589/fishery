package cn.fishery.modules.enforcement;

import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.enforcement.EnforcementStore.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@RestController
@RequestMapping("/api/v1/enforcement/tasks")
public class Rectifications {
    private final EnforcementStore store;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    Rectifications(EnforcementStore store,PlatformTransactionManager manager){
        this.store=store;db=store.db;tx=new TransactionTemplate(manager);
    }
    record Issue(long vessel,Long violation,long assignee,String hazard,String requirement,LocalDateTime deadline){}
    @PostMapping
    @Transactional(isolation=Isolation.READ_COMMITTED)
    Result issue(Principal principal,@RequestBody Issue f){
        var a=store.actor(principal);
        var b=store.boat(a,f.vessel,true,true);
        var at=now();
        if(f.deadline==null||!f.deadline.truncatedTo(java.time.temporal.ChronoUnit.MILLIS).isAfter(at)||f.deadline.getYear()>9999)throw bad("期限须晚于下发时间");
        if(b.mine())throw bad("不能向本人管理的自有或代办船下发整改");
        if(f.assignee!=b.owner()||db.queryForList("""
            select a.id from account a join account_role ar on ar.user_id=a.id join role_permission rp on rp.role_id=ar.role_id
            join permission p on p.id=rp.permission_id where a.id=? and a.enabled=true and p.code in ('enforcement:read','enforcement:submit')
            group by a.id having count(distinct p.code)=2
            """,Long.class,f.assignee).isEmpty())throw bad("请选择具备整改权限的有效船东");
        if(f.violation!=null&&db.queryForList("select id from violation where vessel_id=? and id=? and status='ACTIVE'",Long.class,f.vessel,f.violation).isEmpty())throw denied();
        String description=text(f.hazard,500,"隐患")+" · "+text(f.requirement,2000,"整改要求");
        db.update("""
            insert into rectification(vessel_id,violation_id,assignee_id,requirement,deadline,status,created_at)
            values(?,?,?,?,?,'PENDING',?)
            """,f.vessel,f.violation,f.assignee,description,f.deadline,at);
        long id=store.id();
        step(id,a.id(),"ISSUE",description,null,null);
        store.notify(f.assignee,"ISSUE:"+id,"待整改任务",b.number()+" · 请在 "+f.deadline+" 前完成整改。","task",id);
        store.audit.write(a.id(),"RECT_ISSUE","rectification:"+id,Map.of(),f);
        return Result.ok(id);
    }
    private void step(long id,long user,String op,String detail,Long file,LocalDateTime completed){
        db.update("insert into rect_step(task_id,actor_id,action,detail,file_id,completed_at,created_at) values(?,?,?,?,?,?,?)",
            id,user,op,detail,file,completed,now());
    }
    private long vessel(long id){
        return db.queryForList("select vessel_id from rectification where id=?",Long.class,id).stream().findFirst().orElseThrow(EnforcementStore::denied);
    }
    @GetMapping("/{id}")
    Result history(Principal principal,@PathVariable long id){
        var a=store.actor(principal);
        var b=store.boat(a,vessel(id),false,false);
        return Result.ok(store.rows("""
            select s.*,a.display_name,f.file_name from rect_step s join account a on a.id=s.actor_id
            left join attachment f on f.id=s.file_id where s.task_id=? and (s.action<>'SAVE' or ?=1) order by s.id
            """,id,b.mine()&&a.submit()?1:0));
    }
    record Task(String status,int version,long owner,LocalDateTime created,LocalDateTime deadline){}
    Task lock(long id){
        return db.queryForObject("select status,version,assignee_id,created_at,deadline from rectification where id=? for update",
            (r,i)->new Task(r.getString(1),r.getInt(2),r.getLong(3),r.getObject(4,LocalDateTime.class),r.getObject(5,LocalDateTime.class)),id);
    }
    record Action(int version,String action,String detail,LocalDateTime completed,Proof proof,Long draft){}
    @PostMapping("/{id}")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    Result act(Principal principal,@PathVariable long id,@RequestBody Action f){
        var a=store.actor(principal);
        var b=store.boat(a,vessel(id),true,false);
        var t=lock(id);
        if(t.version!=f.version)throw stale();
        String op=text(f.action,16,"操作"),next,detail="确认接收";
        boolean review=Set.of("RETURN","CLOSE").contains(op);
        Long file=null;
        LocalDateTime completed=null;
        if(review){
            if(!b.managed()||b.mine()||a.id()==t.owner)throw denied();
            if(!t.status.equals("REVIEW"))throw stale();
            detail=text(f.detail,2000,"复查意见");
            next=op.equals("RETURN")?"WORKING":"CLOSED";
        }else{
            if(!b.mine()||!a.submit())throw denied();
            if(op.equals("ACCEPT")){
                if(!t.status.equals("PENDING"))throw stale();
                next="WORKING";
            }else{
                if(!t.status.equals("WORKING")||!Set.of("SAVE","SUBMIT").contains(op))throw stale();
                detail=text(f.detail,3000,"整改措施");
                if(f.proof!=null)file=store.save(f.proof,a.id());
                else if(f.draft!=null)file=db.queryForList("""
                    select file_id from rect_step where id=? and task_id=? and action='SAVE' and file_id is not null
                    and id>coalesce((select max(id) from rect_step where task_id=? and action='RETURN'),0)
                    """,Long.class,f.draft,id,id).stream().findFirst().orElseThrow(EnforcementStore::denied);
                completed=f.completed;
                if(completed!=null&&(completed.isAfter(now())||completed.isBefore(t.created)))throw bad("完成时间须在下发与当前时刻之间");
                next=op.equals("SAVE")?"WORKING":"REVIEW";
                if(next.equals("REVIEW")&&(file==null||completed==null))throw bad("提交须填写完成时间并上传证明");
            }
        }
        db.update("update rectification set status=?,closed_at=?,version=version+1 where id=?",next,next.equals("CLOSED")?now():null,id);
        step(id,a.id(),op,detail,file,completed);
        if(review)store.notify(t.owner,"REVIEW:"+id+":"+t.version,next.equals("CLOSED")?"整改已销号":"整改已退回",b.number()+" · "+detail,"task",id);
        if(next.equals("REVIEW"))for(long staff:store.staff(b.port()))store.notify(staff,"SUBMIT:"+id+":"+t.version,"整改待复查",b.number()+" 已提交材料","task",id);
        return store.audit.write(a.id(),"RECT_"+op,"rectification:"+id,Map.of("status",t.status),Map.of("status",next));
    }
    @Scheduled(fixedDelay=60000,initialDelay=60000)
    public void scan(){scanAt(now());}
    public void scanAt(LocalDateTime at){
        for(long id:db.queryForList("select id from rectification where status in ('PENDING','WORKING','REVIEW') and deadline<?",Long.class,at)){
            try{
                tx.executeWithoutResult(s->{
                    var t=lock(id);
                    if(!t.deadline.isBefore(at)||Set.of("CLOSED","CANCELLED").contains(t.status))return;
                    long port=db.queryForObject("select port_id from vessel where id=?",Long.class,vessel(id));
                    var users=new HashSet<>(store.staff(port));users.add(t.owner);
                    for(long user:users)store.notify(user,"LATE:"+id+":"+t.deadline,"整改逾期","任务 #"+id+" 已超过 "+t.deadline+"，请及时处理。","task",id);
                });
            }catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(getClass()).error("整改 {} 提醒失败",id,e);}
        }
    }
}
