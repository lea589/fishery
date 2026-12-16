package cn.fishery.modules.fleet;

import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import java.security.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.fleet.FleetAccess.*;

@RestController
@RequestMapping("/api/v1/vessels/{id}/equipment")
public class EquipmentLedger {
    private final JdbcTemplate db;
    private final FleetAccess access;
    private final AuditService audit;
    EquipmentLedger(FleetAccess access,AuditService audit){
        this.db=access.db;this.access=access;this.audit=audit;
    }
    record Row(String id,String code,String category,int quantity,int available,int usable,LocalDate expires,
               String verifier,String fileName,int version){}
    record Proof(String name,String content){}
    record Edit(Integer shipVersion,Long equipmentId,Integer version,String code,String category,
                java.math.BigDecimal quantity,java.math.BigDecimal available,LocalDate expires,Proof proof,String reason){}
    static List<Row> list(JdbcTemplate db,long id){
        return db.query("""
            select e.id,e.code,e.category,e.quantity,e.available,
              case when e.expires_on<current_date then 0 else e.available end,e.expires_on,a.display_name,f.file_name,e.version
            from equipment e join account a on a.id=e.verifier_id left join attachment f on f.id=e.file_id
            where e.vessel_id=? order by e.id desc
            """,(r,i)->new Row(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getInt(5),r.getInt(6),
                    r.getObject(7,LocalDate.class),r.getString(8),r.getString(9),r.getInt(10)),id);
    }
    private long document(Proof proof,long user){
        String name=text(proof.name(),"凭证名称",255);
        byte[] bytes;
        try{bytes=Base64.getDecoder().decode(Objects.toString(proof.content(),""));}
        catch(IllegalArgumentException e){throw invalid("凭证内容无效");}
        if(bytes.length==0||bytes.length>3145728)throw invalid("凭证大小应在 3 MB 以内");
        String key="equipment/"+UUID.randomUUID();
        try{
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)",key,name,hash,user);
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        long file=db.queryForObject("select id from attachment where object_key=?",Long.class,key);
        db.update("insert into equipment_document(attachment_id,content) values(?,?)",file,bytes);
        return file;
    }
    private int amount(java.math.BigDecimal value){
        if(value==null||value.signum()<0||value.scale()>0||value.compareTo(java.math.BigDecimal.valueOf(Integer.MAX_VALUE))>0)
            throw invalid("设备数量须为非负整数");
        return value.intValueExact();
    }
    private Map<String,Object> auditFields(Row row){
        return Map.of("code",row.code(),"category",row.category(),"quantity",row.quantity(),"available",row.available(),
                "expires",Objects.toString(row.expires(),"—"),"verifier",row.verifier(),"proof",row.fileName()!=null?"已上传":"无");
    }
    @Transactional
    @PostMapping
    public Result save(Principal actor,@PathVariable long id,@RequestBody Edit d){
        long user=access.require(actor,"equipment");
        access.lock(user,id,d.shipVersion());
        String category=text(d.category(),"设备类别",48);
        if(!Set.of("救生","消防","通信","导航").contains(category))throw invalid("请选择设备类别");
        int quantity=amount(d.quantity()),available=amount(d.available());
        if(available>quantity)throw invalid("可用数不能超过总数");
        String code=text(d.code(),"设备编号",48).toUpperCase(Locale.ROOT);
        if(d.expires()!=null&&(d.expires().getYear()<1000||d.expires().getYear()>9999))throw invalid("检验到期日无效");
        boolean create=d.equipmentId()==null;
        String reason=create?"登记设备":text(d.reason(),"变更原因",160);
        Object before=create?Map.of():auditFields(list(db,id).stream().filter(e->e.id().equals(d.equipmentId().toString()))
                .findFirst().orElseThrow(FleetAccess::missing));
        Long file=d.proof()==null?null:document(d.proof(),user);
        try{
            if(create)db.update("""
                insert into equipment(vessel_id,code,category,quantity,available,expires_on,verifier_id,file_id) values(?,?,?,?,?,?,?,?)
                """,id,code,category,quantity,available,d.expires(),user,file);
            else changed(db.update("""
                update equipment set code=?,category=?,quantity=?,available=?,expires_on=?,verifier_id=?,file_id=coalesce(?,file_id),
                version=version+1 where id=? and vessel_id=? and version=?
                """,code,category,quantity,available,d.expires(),user,file,d.equipmentId(),id,d.version())==1);
        }catch(DuplicateKeyException e){throw new ResponseStatusException(CONFLICT,"该船已登记此设备编号");}
        var after=list(db,id).stream().filter(e->e.code().equals(code)).findFirst().orElseThrow();
        return audit.write(user,create?"EQUIPMENT_CREATE":"EQUIPMENT_EDIT","vessel:"+id+"/equipment:"+after.id(),before,auditFields(after),reason);
    }
    @GetMapping("/{equipment}/document")
    @Transactional(readOnly=true)
    public Result download(Principal actor,@PathVariable long id,@PathVariable long equipment){
        access.read(Long.parseLong(access.viewer(actor).id()),id);
        return Result.ok(db.query("""
            select a.file_name,d.content from equipment e join attachment a on a.id=e.file_id
            join equipment_document d on d.attachment_id=a.id where e.id=? and e.vessel_id=?
            """,(r,i)->new Proof(r.getString(1),Base64.getEncoder().encodeToString(r.getBytes(2))),equipment,id)
                .stream().findFirst().orElseThrow(FleetAccess::missing));
    }
}
