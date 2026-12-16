package cn.fishery.modules.license;

import cn.fishery.modules.platform.*;
import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.license.LicenseBook.*;

@RestController
@RequestMapping("/api/v1/certificates")
@Transactional(isolation=Isolation.READ_COMMITTED)
public class Licenses {
    private final Sessions sessions;
    private final AuditService audit;
    private final LicenseBook book;
    private final LicenseFiles files;
    private final LicenseReminders reminders;
    private final JdbcTemplate db;
    Licenses(Sessions sessions,AuditService audit,LicenseBook book,LicenseFiles files,LicenseReminders reminders){
        this.sessions=sessions;this.audit=audit;this.book=book;this.files=files;this.reminders=reminders;this.db=book.db;
    }
    record Add(String type,long subject,String kind,Integer latest,String serial,String issuer,LocalDate start,LocalDate end,
               LicenseFiles.Scope scope,LicenseFiles.Proof proof){}
    record Action(String reason){}
    record Filter(String subject,String keyword,String kind,String level,LocalDate start,LocalDate end,
                  String focus,Boolean history,Integer page,Integer size){}
    private long user(Principal actor,String action){
        var v=sessions.current(actor);
        if(!v.permissions().contains("license:read")||!v.permissions().contains("license:"+action))
            throw new ResponseStatusException(FORBIDDEN,"无此项证照权限");
        return Long.parseLong(v.id());
    }
    private static ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"未找到可访问的证照或主体");}
    private static ResponseStatusException invalid(String msg){return new ResponseStatusException(BAD_REQUEST,msg);}
    private static ResponseStatusException conflict(){return new ResponseStatusException(CONFLICT,"证照版本已变更，请刷新后操作");}
    private Subject subject(long user,String type,long id,boolean lock){
        if(!"V".equals(type)&&!"C".equals(type))throw invalid("请选择船舶或船员");
        if(lock)db.queryForList("select id from "+(type.equals("V")?"vessel":"crew")+" where id=? for update",Long.class,id);
        return book.subjects(user,type,id).stream().findFirst().orElseThrow(Licenses::missing);
    }
    private Subject owner(long user,long cert,boolean lock){
        var key=db.query("select vessel_id,crew_id from certificate where id=?",
                (r,i)->r.getObject(1)==null?"C"+r.getLong(2):"V"+r.getLong(1),cert)
                .stream().findFirst().orElseThrow(Licenses::missing);
        return subject(user,key.substring(0,1),Long.parseLong(key.substring(1)),lock);
    }

    @GetMapping("/options")
    Result options(Principal actor){
        var subjects=book.subjects(user(actor,"read"),null,null);
        var kinds=db.query("""
            select i.code,i.name,i.enabled and t.enabled from dict_item i join dict_type t on t.code=i.type_code
            where i.type_code='CERTIFICATE_KIND' order by i.sort_order
            """,(r,i)->Map.of("code",r.getString(1),"name",r.getString(2),"enabled",r.getBoolean(3)));
        return Result.ok(Map.of("subjects",subjects,"kinds",kinds,"duties",LicenseFiles.DUTIES,"grades",LicenseFiles.GRADES,
                "operations",db.queryForList("""
                    select i.code from dict_item i join dict_type t on t.code=i.type_code
                    where i.type_code='OPERATION_TYPE' and i.enabled=true and t.enabled=true order by i.sort_order
                    """,String.class)));
    }
    private static boolean has(String value){return value!=null&&!value.isBlank();}
    @GetMapping
    @Transactional(readOnly=true)
    public Result list(Principal actor,@ModelAttribute Filter f){
        long uid=user(actor,"read");
        int page=f.page()==null?1:f.page(),size=f.size()==null?10:f.size();
        if(page<1||size<1||size>100)throw invalid("分页参数无效");
        if(f.start()!=null&&f.end()!=null&&f.start().isAfter(f.end()))throw invalid("开始日期不能晚于结束日期");
        var now=book.now();
        var result=new ArrayList<Row>();
        Map<String,Integer> limits=new HashMap<>();
        for(var s:book.subjects(uid,null,null)){
            if(has(f.subject())&&!s.key().equals(f.subject()))continue;
            for(var row:book.rows(s,now,limits)){
                var doc=row.doc();
                if(has(f.focus())&&(doc==null||!doc.id().equals(f.focus())))continue;
                if(!has(f.focus())&&!Boolean.TRUE.equals(f.history())&&!has(f.level())&&row.level().equals("已归档"))continue;
                if(has(f.level())&&!row.level().equals(f.level())||has(f.kind())&&!row.kind().equals(f.kind()))continue;
                if(has(f.keyword())&&!(s.name()+" "+(doc==null?"":doc.serial())).toLowerCase(Locale.ROOT)
                        .contains(f.keyword().strip().toLowerCase(Locale.ROOT)))continue;
                if(f.start()!=null&&(doc==null||doc.end().isBefore(f.start()))||f.end()!=null&&(doc==null||doc.end().isAfter(f.end())))continue;
                result.add(row);
            }
        }
        result.sort(Comparator.comparing((Row r)->r.doc()==null?null:r.doc().end(),Comparator.nullsLast(Comparator.naturalOrder())));
        int from=(int)Math.min(result.size(),(page-1L)*size);
        return Result.ok(Map.of("items",result.subList(from,Math.min(result.size(),from+size)),"total",result.size(),"today",now.toLocalDate()));
    }

    @PostMapping
    public Result add(Principal actor,@RequestBody Add input){
        long uid=user(actor,"write");
        var s=subject(uid,input.type(),input.subject(),true);
        String kind=input.kind();
        if(kind==null||!s.kinds().contains(kind)||db.queryForList("""
            select i.code from dict_item i join dict_type t on t.code=i.type_code
            where i.type_code='CERTIFICATE_KIND' and i.code=? and i.enabled=true and t.enabled=true
            """,String.class,kind).isEmpty())throw invalid("证照类型与主体不符或已停用");
        if(!has(input.serial())||input.serial().length()>80||!has(input.issuer())||input.issuer().length()>120)
            throw invalid("请填写证照编号及签发机构");
        if(input.start()==null||input.end()==null||input.start().getYear()<1000||input.end().getYear()>9999||input.end().isBefore(input.start()))
            throw invalid("请检查有效期，到期日不能早于生效日");
        var versions=book.docs(s).stream().filter(d->d.kind().equals(kind)).toList();
        int latest=versions.stream().mapToInt(Doc::revision).max().orElse(0);
        if(!Objects.equals(latest,input.latest()))throw conflict();
        if(versions.stream().anyMatch(d->"PENDING".equals(d.status())))throw invalid("已有待核验版本，请先处理");
        var scope="COMPETENCY".equals(kind)?input.scope():null;
        if("COMPETENCY".equals(kind))files.validate(scope);
        long file=files.upload(input.proof(),uid);
        db.update("insert into certificate("+column(s)+",kind,serial_no,issuer,revision,valid_from,expires_on,scope_json,file_id,status) "+
                "values(?,?,?,?,?,?,?,?,?,'PENDING')",s.id(),kind,input.serial().strip(),input.issuer().strip(),latest+1,input.start(),input.end(),files.encode(scope),file);
        reminders.refresh(s.type(),input.subject());
        return audit.write(uid,latest==0?"LICENSE_ADD":"LICENSE_RENEW","certificate:"+s.key()+"/"+kind,
                Map.of("revision",latest),Map.of("revision",latest+1,"expires",input.end().toString(),"status","未核验"));
    }

    @PostMapping("/{id}/{action:verify|revoke}")
    public Result change(Principal actor,@PathVariable long id,@PathVariable String action,@RequestBody Action input){
        long uid=user(actor,"verify");
        var s=owner(uid,id,true);
        var docs=book.docs(s);
        var doc=docs.stream().filter(d->d.id().equals(String.valueOf(id))).findFirst().orElseThrow(Licenses::missing);
        boolean verify=action.equals("verify");
        if(!"PENDING".equals(doc.status())&&(verify||!"VERIFIED".equals(doc.status())))throw conflict();
        if(verify&&docs.stream().anyMatch(d->d.kind().equals(doc.kind())&&d.revision()>doc.revision()&&d.verified()!=null))throw conflict();
        if(!has(input.reason())||input.reason().length()>160)throw invalid("请填写核验或撤销原因");
        if(verify&&"COMPETENCY".equals(doc.kind()))files.validate(doc.scope());
        // A withdrawn draft or future version never superseded the current certificate.
        boolean effective=doc.verified()!=null&&!doc.start().isAfter(book.now().toLocalDate());
        String status=verify?"VERIFIED":effective?"REVOKED":"WITHDRAWN";
        db.update("update certificate set status=?,version=version+1"+(verify?",verified_at=current_timestamp(3)":"")+" where id=?",status,id);
        reminders.refresh(s.type(),Long.parseLong(s.id()));
        return audit.write(uid,verify?"LICENSE_VERIFY":"LICENSE_REVOKE","certificate:"+id,Map.of("status",doc.status()),
                Map.of("status",status,"revision",doc.revision()),input.reason().strip());
    }

    @PostMapping("/{id}/file")
    public Result file(Principal actor,@PathVariable long id){
        long uid=user(actor,"file");
        owner(uid,id,false);
        var proof=db.query("""
            select a.file_name,d.content from certificate c join attachment a on a.id=c.file_id
            join crew_document d on d.attachment_id=a.id where c.id=?
            """,(r,i)->new LicenseFiles.Proof(r.getString(1),Base64.getEncoder().encodeToString(r.getBytes(2))),id)
            .stream().findFirst().orElseThrow(Licenses::missing);
        var log=audit.write(uid,"LICENSE_FILE","certificate:"+id,Map.of(),Map.of());
        return new Result("OK","",proof,log.requestId());
    }
}
