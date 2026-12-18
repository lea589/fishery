package cn.fishery.modules.compliance;

import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static cn.fishery.modules.compliance.RuleEngine.*;

@Service
public class ComplianceService {
    private final RuleCatalog rules;
    ComplianceService(RuleCatalog rules){this.rules=rules;}
    public record Snapshot(String ship,int version,LocalDateTime departure,LocalDateTime checked,String ruleSet,
                           Facts facts,Report report){}
    public record Receipt(long id,Snapshot snapshot){}
    public Report inspect(VesselFacts facts,long user,long vessel,LocalDateTime at){
        var ship=facts.ships(user).stream().filter(s->s.id()==vessel).findFirst()
            .orElseThrow(()->RuleCatalog.bad("无法预检该船"));
        return evaluate(ship.name(),ship.version(),at,facts.collect(ship,at)).report();
    }
    Snapshot evaluate(String ship,int version,LocalDateTime departure,Facts facts){
        var day=departure.toLocalDate();
        var active=rules.list().stream().filter(r->r.status().equals("PUBLISHED")&&!day.isBefore(r.start())
                &&(r.end()==null||day.isBefore(r.end()))).toList();
        String hash;
        try{
            var bytes=rules.encode(active).getBytes(StandardCharsets.UTF_8);
            hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        }catch(java.security.NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
        return new Snapshot(ship,version,departure,LocalDateTime.now(ZoneId.of("Asia/Shanghai")),hash,facts,run(active,facts));
    }

    // M05 supplies the locked voyage, selected roster facts and expected or actual departure.
    @Transactional(propagation=Propagation.MANDATORY)
    public Receipt record(long voyage,Long declaration,String stage,String ship,int version,LocalDateTime departure,Facts facts){
        return record(voyage,declaration,stage,ship,version,departure,facts,Map.of(),true);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public Receipt record(long voyage,Long declaration,String stage,String ship,int version,LocalDateTime departure,
                          Facts facts,Map<String,Object> manifest,boolean consistent){
        if(!Set.of("PRECHECK","SUBMIT","APPROVE","DEPART","RECHECK").contains(stage)
                ||declaration==null&&!stage.equals("PRECHECK"))throw RuleCatalog.bad("审核阶段或申请修订号无效");
        rules.lock();
        var db=rules.db;
        Integer revision=declaration==null?null:db.queryForObject(
                "select revision from declaration where id=? and voyage_id=? for update",Integer.class,declaration,voyage);
        var snapshot=evaluate(ship,version,departure,facts);
        if(!consistent&&"ALLOW".equals(snapshot.report().decision())){
            snapshot=new Snapshot(ship,version,departure,snapshot.checked(),snapshot.ruleSet(),facts,
                    new Report("LIMIT",snapshot.report().hits()));
        }
        var input=new LinkedHashMap<String,Object>();
        input.put("manifest",manifest);
        input.put("consistent",consistent);
        input.put("revision",revision);
        input.put("snapshot",snapshot);
        db.update("""
            insert into audit_run(voyage_id,declaration_id,stage,rule_set,checked_at,facts,decision)
            values(?,?,?,?,?,?,?)
            """,voyage,declaration,stage,snapshot.ruleSet(),snapshot.checked(),rules.encode(input),snapshot.report().decision());
        long id=db.queryForObject("select last_insert_id()",Long.class);
        for(var h:snapshot.report().hits())
            db.update("insert into audit_hit(audit_id,rule_id,outcome,evidence) values(?,?,?,?)",id,h.rule().id(),h.outcome(),rules.encode(h));
        return new Receipt(id,snapshot);
    }
}
