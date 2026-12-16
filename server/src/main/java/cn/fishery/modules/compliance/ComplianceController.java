package cn.fishery.modules.compliance;

import cn.fishery.modules.platform.*;
import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.compliance.RuleEngine.*;
import static cn.fishery.modules.compliance.RuleCatalog.*;
import static cn.fishery.modules.compliance.ComplianceService.*;

@RestController
@RequestMapping("/api/v1/rules")
@Transactional(isolation=Isolation.READ_COMMITTED)
public class ComplianceController {
    private final RuleCatalog rules;
    private final Sessions sessions;
    private final AuditService audit;
    private final VesselFacts vessels;
    private final ComplianceService engine;
    ComplianceController(RuleCatalog rules,Sessions sessions,AuditService audit,VesselFacts vessels,ComplianceService engine){
        this.rules=rules;this.sessions=sessions;this.audit=audit;this.vessels=vessels;this.engine=engine;
    }
    private long user(Principal actor,String action){
        var u=sessions.current(actor);
        if(!u.permissions().contains("rule:read")||!u.permissions().contains("rule:"+action))
            throw new ResponseStatusException(FORBIDDEN,"无此项规则权限");
        return Long.parseLong(u.id());
    }
    @GetMapping
    public Result list(Principal actor){
        long uid=user(actor,"read");
        return Result.ok(Map.of("rules",rules.list(),"types",rules.types(),"entries",ENTRIES,"clauses",rules.clauses(),
                "ships",sessions.current(actor).permissions().contains("rule:check")?vessels.ships(uid):List.of(),
                "today",LocalDate.now(ZoneId.of("Asia/Shanghai")),
                "fields",Arrays.stream(Field.values()).map(f->Map.of("code",f.name(),"label",f.label,"unit",f.unit,"max",f.max)).toList()));
    }
    // Do not let JSON numeric coercion truncate a threshold or turn an ordinal into an operator.
    private Rule parse(com.fasterxml.jackson.databind.JsonNode body){
        for(var term:body.path("conditions").path("terms")){
            var n=term.path("threshold");
            if(!n.isIntegralNumber()||!n.canConvertToInt()||!term.path("field").isTextual()||!term.path("op").isTextual())
                throw bad("请使用预定义字段、比较符和整数阈值");
        }
        if(!body.path("priority").isIntegralNumber())throw bad("优先级必须是整数");
        try{return rules.json.treeToValue(body,Rule.class);}
        catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw bad("规则字段或数据类型无效");}
    }
    @PostMapping("/trial")
    public Result trial(Principal actor,@RequestBody com.fasterxml.jackson.databind.JsonNode body){
        user(actor,"read");
        return Result.ok(rules.test(parse(body)));
    }
    @PostMapping("/draft")
    public Result save(Principal actor,@RequestBody com.fasterxml.jackson.databind.JsonNode body){
        long uid=user(actor,"edit");
        var input=parse(body);
        int revision=rules.save(input);
        return audit.write(uid,"RULE_DRAFT",input.code()+"/"+revision,Map.of(),Map.of("name",input.name(),"revision",revision));
    }
    record Action(int version,String reason){}
    @PostMapping("/{id}/{action:publish|disable}")
    public Result publish(Principal actor,@PathVariable long id,@PathVariable String action,@RequestBody Action body){
        long uid=user(actor,"publish");
        if(body.reason()==null||body.reason().isBlank()||body.reason().length()>200)throw bad("请输入操作原因（200 字以内）");
        boolean publish=action.equals("publish");
        var r=rules.transition(id,body.version(),publish);
        return audit.write(uid,publish?"RULE_PUBLISH":"RULE_DISABLE",r.code()+"/"+r.revision(),
            Map.of("status",r.status()),Map.of("status",publish?"PUBLISHED":"DISABLED","id",id),body.reason().strip());
    }
    record Check(long vessel,LocalDateTime departure){}
    private VesselFacts.Ship ship(long uid,long vessel){
        return vessels.ships(uid).stream().filter(s->s.id()==vessel).findFirst()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"未找到管辖范围内的船舶"));
    }
    @PostMapping("/preview")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Result preview(Principal actor,@RequestBody Check body){
        if(body.departure()==null||body.departure().getYear()>9999||body.departure().isBefore(LocalDateTime.now(ZoneId.of("Asia/Shanghai"))))
            throw bad("预计出港时间须晚于当前时间");
        long uid=user(actor,"check");
        var s=ship(uid,body.vessel());
        var snapshot=engine.evaluate(s.name(),s.version(),body.departure(),vessels.collect(s,body.departure()));
        rules.db.update("insert into compliance_preview(vessel_id,actor_id,checked_at,snapshot) values(?,?,?,?)",
            s.id(),uid,snapshot.checked(),rules.encode(snapshot));
        long id=rules.db.queryForObject("select last_insert_id()",Long.class);
        audit.write(uid,"RULE_CHECK","preview:"+id,Map.of(),Map.of("vessel",s.id(),"decision",snapshot.report().decision()));
        return Result.ok(new Receipt(id,snapshot));
    }
    @GetMapping("/history/{vessel}")
    @Transactional(isolation=Isolation.REPEATABLE_READ,readOnly=true)
    public Result history(Principal actor,@PathVariable long vessel){
        ship(user(actor,"check"),vessel);
        return Result.ok(rules.db.query("select id,snapshot from compliance_preview where vessel_id=? order by id desc limit 30",
            (r,i)->new Receipt(r.getLong(1),rules.decode(r.getString(2),Snapshot.class)),vessel));
    }
}
