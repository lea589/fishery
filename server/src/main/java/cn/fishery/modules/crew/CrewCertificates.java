package cn.fishery.modules.crew;

import cn.fishery.modules.license.*;
import cn.fishery.modules.license.LicenseFiles.*;

import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.crew.CrewAccess.*;

@RestController
@RequestMapping("/api/v1/crew/{id}/certificates")
public class CrewCertificates {
    static final List<String> DUTIES=LicenseFiles.DUTIES;
    static final List<String> GRADES=LicenseFiles.GRADES;
    record Input(String kind,String serial,String issuer,LocalDate start,LocalDate end,Scope scope,Proof proof){}
    record Certificate(String id,String kind,String serial,String issuer,LocalDate start,LocalDate end,int revision,
                       String status,Scope scope,boolean checked){
        boolean applicable(LocalDate date){
            return !start.isAfter(date)&&("REVOKED".equals(status)||("VERIFIED".equals(status)&&checked));
        }
    }
    private final CrewAccess access;
    private final JdbcTemplate db;
    private final LicenseFiles files;
    private final LicenseReminders reminders;
    private final AuditService audit;
    CrewCertificates(CrewAccess access,LicenseFiles files,LicenseReminders reminders,AuditService audit){
        this.access=access;this.db=access.db;this.files=files;this.reminders=reminders;this.audit=audit;
    }
    List<Certificate> list(long crew){
        return db.query("""
            select id,kind,serial_no,issuer,valid_from,expires_on,revision,status,scope_json,verified_at<=current_timestamp(3) from certificate
            where crew_id=? and kind in ('COMPETENCY','INSURANCE') order by verified_at desc,id desc
            """,(r,i)->new Certificate(r.getString(1),r.getString(2),r.getString(3),r.getString(4),
                r.getObject(5,LocalDate.class),r.getObject(6,LocalDate.class),r.getInt(7),r.getString(8),files.parse(r.getString(9)),r.getBoolean(10)),crew);
    }
    @PostMapping
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Result certify(Principal actor,@PathVariable long id,@RequestBody Input input){
        long user=access.user(actor,"certify");
        access.registered(user,id,true);
        String kind=text(input.kind(),48,"证照类型");
        if(!List.of("COMPETENCY","INSURANCE").contains(kind)||db.queryForList("""
            select i.code from dict_item i join dict_type t on t.code=i.type_code
            where i.type_code='CERTIFICATE_KIND' and i.code=? and i.enabled=true and t.enabled=true
            """,String.class,kind).isEmpty())throw invalid("证照类型不可用");
        String serial=text(input.serial(),80,"证照编号"),issuer=text(input.issuer(),120,"签发机构");
        if(input.start()==null||input.end()==null||input.end().isBefore(input.start())||
           input.start().getYear()<1000||input.end().getYear()>9999)throw invalid("请检查有效期，到期日不能早于生效日");
        Scope scope=null;
        if(kind.equals("COMPETENCY")){scope=input.scope();files.validate(scope);}
        if(!db.queryForList("select id from certificate where crew_id=? and kind=? and status='PENDING'",Long.class,id,kind).isEmpty())
            throw invalid("请先在证照台账处理同类型待核验版本");
        int revision=db.queryForObject("select coalesce(max(revision),0)+1 from certificate where crew_id=? and kind=?",Integer.class,id,kind);
        long file=files.upload(input.proof(),user);
        db.update("""
            insert into certificate(crew_id,kind,serial_no,issuer,revision,valid_from,expires_on,scope_json,file_id,status,verified_at)
            values(?,?,?,?,?,?,?,?,?,'VERIFIED',current_timestamp(3))
            """,id,kind,serial,issuer,revision,input.start(),input.end(),files.encode(scope),file);
        reminders.refresh("C",id);
        return audit.write(user,"CREW_CERT","crew:"+id,Map.of(),Map.of("kind",kind,"revision",revision,"expires",input.end().toString()));
    }

    @PostMapping("/{cert}/file")
    @Transactional
    public Result file(Principal actor,@PathVariable long id,@PathVariable long cert){
        long user=access.user(actor,"certify");
        access.registered(user,id,false);
        var proof=db.query("""
            select a.file_name,d.content from certificate c join attachment a on a.id=c.file_id
            join crew_document d on d.attachment_id=c.file_id where c.id=? and c.crew_id=?
            """,(r,i)->new Proof(r.getString(1),Base64.getEncoder().encodeToString(r.getBytes(2))),cert,id)
            .stream().findFirst().orElseThrow(CrewAccess::missing);
        var log=audit.write(user,"CREW_FILE","certificate:"+cert,Map.of(),Map.of());
        return new Result("OK","",proof,log.requestId());
    }
}
