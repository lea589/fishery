package cn.fishery.modules.crew;

import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.crew.CrewAccess.*;

@RestController
@RequestMapping("/api/v1/assignments")
@Transactional(isolation=Isolation.READ_COMMITTED)
public class Assignments {
    record Bind(long crew,long vessel,String duty,LocalDateTime start,LocalDateTime end){}
    record Close(Integer version,LocalDateTime end,String reason){}
    record Ship(String status,BigDecimal tonnage,BigDecimal power,String operation){}
    record Job(String crew,String vessel,String duty,LocalDateTime start,LocalDateTime end,int version){}
    private final CrewAccess access;
    private final CrewCertificates certificates;
    private final AuditService audit;
    private final JdbcTemplate db;
    Assignments(CrewAccess access,CrewCertificates certificates,AuditService audit){
        this.access=access;this.certificates=certificates;this.audit=audit;this.db=access.db;
    }
    private Ship ship(long user,long vessel){
        return db.query("""
            select v.status,v.tonnage,v.power_kw,v.operation_type from vessel v
            join account_port ap on ap.port_id=v.port_id where v.id=? and ap.user_id=? for update
            """,(r,i)->new Ship(r.getString(1),r.getBigDecimal(2),r.getBigDecimal(3),r.getString(4)),vessel,user)
            .stream().findFirst().orElseThrow(CrewAccess::missing);
    }
    private void match(Ship ship,Bind b){
        var date=b.start().toLocalDate();
        var docs=certificates.list(b.crew());
        List<String> errors=new ArrayList<>();
        for(String kind:List.of("COMPETENCY","INSURANCE")){
            var doc=docs.stream().filter(d->kind.equals(d.kind())&&d.applicable(date)).findFirst().orElse(null);
            if(doc==null||!"VERIFIED".equals(doc.status())||doc.end().isBefore(date)){
                errors.add("上船日缺少有效"+("COMPETENCY".equals(kind)?"适任证书":"保险凭证"));
                continue;
            }
            if(kind.equals("INSURANCE"))continue;
            var scope=doc.scope();
            if(scope==null){errors.add("证书未登记适任范围");continue;}
            if(!b.duty().equals(scope.duty()))errors.add("证书职务为"+scope.duty()+"，不匹配"+b.duty());
            // Prototype teaching tiers, not a regulatory determination.
            int tier=b.duty().equals("普通船员")?5:ship.tonnage().compareTo(BigDecimal.valueOf(150))>=0?1:
                    ship.tonnage().compareTo(BigDecimal.valueOf(80))>=0?2:3;
            int level=scope.grade()==null?-1:CrewCertificates.GRADES.indexOf(scope.grade());
            if(level<0||level>tier)errors.add("证书等级不足，教学规则要求"+CrewCertificates.GRADES.get(tier)+"及以上");
            if(scope.tonnage()==null||scope.tonnage().compareTo(ship.tonnage())<0)errors.add("总吨位 "+ship.tonnage()+" 超出证书范围");
            if(scope.power()==null||scope.power().compareTo(ship.power())<0)errors.add("功率 "+ship.power()+" 千瓦超出证书范围");
            if(scope.operations()==null||!scope.operations().contains(ship.operation()))errors.add("作业方式不含"+ship.operation());
        }
        if(!errors.isEmpty())throw invalid(String.join("；",errors));
    }
    private static boolean valid(LocalDateTime time){
        return time!=null&&time.getYear()>=1000&&time.getYear()<=9999&&time.getNano()%1000000==0;
    }
    @PostMapping
    public Result bind(Principal actor,@RequestBody Bind b){
        long user=access.user(actor,"assign");
        if(!valid(b.start())||b.end()!=null&&(!valid(b.end())||!b.end().isAfter(b.start())))
            throw invalid("请填写上船时间，下船时间须晚于上船时间");
        if(b.duty()==null||!CrewCertificates.DUTIES.contains(b.duty()))throw invalid("请选择职务");
        var ship=ship(user,b.vessel());
        if(!ship.status().equals("ACTIVE"))throw invalid("请选用在册船舶");
        access.registered(user,b.crew(),true);
        var args=new ArrayList<Object>(List.of(b.crew(),b.start()));
        String overlap="select id from assignment where crew_id=? and (end_at is null or end_at>?)";
        if(b.end()!=null){overlap+=" and start_at<?";args.add(b.end());}
        if(!db.queryForList(overlap+" for update",Long.class,args.toArray()).isEmpty())
            throw invalid("与已有任职时间重叠，请先办理下船或调整时间");
        match(ship,b);
        db.update("insert into assignment(vessel_id,crew_id,duty,start_at,end_at) values(?,?,?,?,?)",
                b.vessel(),b.crew(),b.duty(),b.start(),b.end());
        return audit.write(user,"CREW_BIND","crew:"+b.crew(),Map.of(),Map.of("vesselId",String.valueOf(b.vessel()),
                "duty",b.duty(),"start",b.start().toString(),"end",Objects.toString(b.end(),"未定")));
    }

    @PostMapping("/{id}/close")
    public Result close(Principal actor,@PathVariable long id,@RequestBody Close input){
        long user=access.user(actor,"assign");
        var job=db.query("""
            select a.crew_id,a.vessel_id,a.duty,a.start_at,a.end_at,a.version from assignment a
            join vessel v on v.id=a.vessel_id join account_port ap on ap.port_id=v.port_id
            where a.id=? and ap.user_id=? for update
            """,(r,i)->new Job(r.getString(1),r.getString(2),r.getString(3),r.getObject(4,LocalDateTime.class),
                    r.getObject(5,LocalDateTime.class),r.getInt(6)),id,user).stream().findFirst().orElseThrow(CrewAccess::missing);
        var now=LocalDateTime.now(ZONE);
        String reason=text(input.reason(),160,"下船原因");
        if(!valid(input.end())||!input.end().isAfter(job.start())||input.end().isAfter(now))throw invalid("下船时间须晚于上船时间，且不能晚于当前时间");
        if(job.end()!=null&&(!job.end().isAfter(now)||!input.end().isBefore(job.end())))throw invalid("任职已结束或下船时间超出任职区间");
        check(db.update("update assignment set end_at=?,version=version+1 where id=? and version=?",input.end(),id,input.version())==1);
        return audit.write(user,"CREW_CLOSE","assignment:"+id,Map.of("end",Objects.toString(job.end(),"未定")),
                Map.of("end",input.end().toString(),"vesselId",job.vessel(),"duty",job.duty()),reason);
    }
}
