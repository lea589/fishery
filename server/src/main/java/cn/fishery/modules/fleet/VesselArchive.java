package cn.fishery.modules.fleet;

import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.fleet.FleetAccess.*;

@RestController
@RequestMapping("/api/v1/vessels")
@Transactional
public class VesselArchive {
    private final cn.fishery.modules.license.LicenseReminders reminders;
    private final FleetAccess access;
    private final JdbcTemplate db;
    private final AuditService audit;
    private final ObjectMapper json;
    VesselArchive(FleetAccess access,AuditService audit,ObjectMapper json,cn.fishery.modules.license.LicenseReminders reminders){
        this.reminders=reminders;
        this.access=access;this.db=access.db;this.audit=audit;this.json=json;
    }

    record Draft(String number,String name,String ownerId,String portId,String registryId,String type,
                 BigDecimal length,BigDecimal tonnage,BigDecimal power,String operation,String ground,
                 Set<String> zones,Map<String,BigDecimal> distances,Integer version,String reason){}
    record Action(Integer version,String action,String portId,String reason){}
    record Export(String keyword,String status,String type,String operation,String port){}
    static final String VALID_ZONE="""
         f.kind in ('WORK','FISHING','FISHING_AREA','WORK_ZONE','作业区')
         and f.valid_from<=current_timestamp(3) and (f.valid_to is null or f.valid_to>current_timestamp(3))
        """;
    private static final String OWNER="""
        select distinct a.id,a.display_name,a.login from account a join account_role ar on ar.user_id=a.id
        join app_role r on r.id=ar.role_id where a.enabled=true and r.code='OWNER'
        """;
    private List<Choice> choices(String sql,Object...args){
        return db.query(sql,(r,i)->new Choice(r.getString(1),r.getString(2),r.getString(3)),args);
    }
    @GetMapping("/catalog")
    Result catalog(Principal actor){
        var viewer=access.viewer(actor);
        var p=viewer.permissions();
        var result=new HashMap<String,Object>();
        if(p.contains("fleet:create")||p.contains("fleet:edit")||p.contains("fleet:transfer")){
            result.put("ports",choices("select id,name,code from port order by id"));
            result.put("managed",choices("select p.id,p.name,p.code from port p join account_port a on a.port_id=p.id where a.user_id=?",viewer.id()));
        }
        if(p.contains("fleet:create")||p.contains("fleet:edit")){
            result.put("owners",choices(OWNER+" order by a.id"));
            result.put("zones",choices("select f.id,f.name,concat(f.code,' V',f.revision) from fence f where "+VALID_ZONE));
        }
        if(p.contains("fleet:delegate")){
            result.put("agents",choices("""
                select distinct a.id,a.display_name,a.login from account a join account_role ar on a.id=ar.user_id
                join role_permission rp on rp.role_id=ar.role_id join permission p on p.id=rp.permission_id
                where a.enabled=true and p.code='fleet:detail' order by a.id
                """));
        }
        return Result.ok(result);
    }
    private void dictionary(String group,String code,String previous){
        if(code==null||code.isBlank()||code.length()>32)throw invalid("请选择有效的字典项");
        if(code.equals(previous))return;
        if(!db.queryForList("""
                select i.code from dict_item i join dict_type t on t.code=i.type_code
                where i.type_code=? and i.code=? and i.enabled=true and t.enabled=true for update
                """,String.class,group,code).contains(code))throw invalid("字典项已停用或不存在，请重新选择");
    }
    private void decimal(BigDecimal n,String name,boolean zero){
        if(n==null||n.signum()<0||!zero&&n.signum()==0||n.scale()>2||n.compareTo(new BigDecimal("99999999999.99"))>0)
            throw invalid(name+(zero?"不能小于零":"须大于零")+"，最多 11 位整数和 2 位小数");
    }
    private void validate(Draft d,Vessel old){
        dictionary("VESSEL_TYPE",d.type(),old==null?null:old.type());
        dictionary("OPERATION_TYPE",d.operation(),old==null?null:old.operation());
        decimal(d.length(),"船长",false);
        decimal(d.tonnage(),"总吨位",false);
        decimal(d.power(),"主机功率","非机动渔船".equals(d.type()));
        if((old==null||!old.ownerId().equals(d.ownerId()))&&
                (d.ownerId()==null||choices(OWNER+" and a.id=?",d.ownerId()).stream().noneMatch(o->o.id().equals(d.ownerId()))))
            throw invalid("请选择已启用的船东");
        if(d.registryId()==null||db.queryForList("select id from port where id=? for update",Long.class,d.registryId()).isEmpty()||!d.registryId().matches("[1-9][0-9]{0,18}"))
            throw invalid("请选择有效船籍港");
        if(d.zones()==null)throw invalid("请提交核定作业区");
        if(d.distances()!=null)for(var entry:d.distances().entrySet()){
            var limit=entry.getValue();
            if(!d.zones().contains(entry.getKey())||limit!=null&&(limit.signum()<=0||limit.scale()>2||limit.precision()-limit.scale()>11))
                throw invalid("离岸上限须为正数，最多两位小数");
        }
        for(String zone:d.zones()){
            if(!db.queryForList("select f.id from fence f where "+VALID_ZONE+" and f.id=? for update",String.class,zone).contains(zone))
                throw invalid("作业区版本已失效，请重新选择");
        }
    }
    private Map<String,Object> snapshot(long id){
        var row=db.queryForMap("""
            select v.vessel_no,v.name,v.vessel_type,v.operation_type,v.ground,v.length_m,v.tonnage,v.power_kw,
            v.status,v.version,a.display_name,p.name port_name,r.name registry_name,v.owner_id,v.port_id,v.registry_id
            from vessel v join account a on a.id=v.owner_id join port p on p.id=v.port_id join port r on r.id=v.registry_id where v.id=?
            """,id);
        String[] keys={"number","name","type","operation","ground","lengthM","tonnage","powerKw","status","version","owner","port","registry","ownerId","portId","registryId"};
        Map<String,Object> facts=new LinkedHashMap<>();
        int i=0;
        for(Object value:row.values()){
            String key=keys[i++];
            facts.put(key,key.endsWith("Id")?value.toString():value);
        }
        facts.put("zones",db.queryForList("""
            select concat(f.code,' V',f.revision,case when z.max_distance_m is null then '' else concat(' · 离岸上限 ',z.max_distance_m,' 米') end) from vessel_zone z join fence f on f.id=z.fence_id where z.vessel_id=? order by f.id
            """,String.class,id));
        return facts;
    }
    private Result record(long user,long id,String action,Map<String,Object> before,String reason){
        var after=snapshot(id);
        var facts=new LinkedHashMap<>(after);
        facts.put("action",action);facts.put("reason",reason);facts.put("operator",String.valueOf(user));
        LocalDateTime time=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var prev=db.queryForObject("select max(effective_at) from vessel_history where vessel_id=?",LocalDateTime.class,id);
        if(prev!=null&&!prev.isBefore(time))time=prev.plusNanos(1000000);
        try{
            db.update("insert into vessel_history(vessel_id,port_id,status,facts,effective_at) values(?,?,?,?,?)",
                    id,after.get("portId"),after.get("status"),json.writeValueAsString(facts),time);
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
        var log=audit.write(user,action,"vessel:"+id,before,after,reason);
        return new Result("OK","",Map.of("id",String.valueOf(id),"version",after.get("version")),log.requestId());
    }

    @PostMapping
    public Result create(Principal actor,@RequestBody Draft input){return save(actor,null,input);}
    @PostMapping("/{id}")
    public Result edit(Principal actor,@PathVariable long id,@RequestBody Draft input){return save(actor,id,input);}

    private Result save(Principal actor,Long id,Draft d){
        boolean create=id==null;
        long user=access.require(actor,create?"create":"edit");
        Vessel old=create?null:access.lock(user,id,d.version());
        if(create)access.requirePort(user,d.portId());
        else if(!old.portId().equals(d.portId()))throw invalid("变更监管港请使用转港操作");
        String number=text(text(d.number(),"船号",48).toUpperCase(Locale.ROOT),"船号",48);
        String name=text(d.name(),"船名",80),ground=text(d.ground(),"核定渔场",80);
        String reason=create?"新建档案":text(d.reason(),"变更原因",160);
        validate(d,old);
        boolean limitChanged=false;
        if(old!=null&&d.distances()!=null)for(var entry:d.distances().entrySet()){
            var previous=db.queryForObject("select max(max_distance_m) from vessel_zone where vessel_id=? and fence_id=?",BigDecimal.class,id,entry.getKey());
            var value=entry.getValue();
            if(previous==null?value!=null:value==null||previous.compareTo(value)!=0)limitChanged=true;
        }
        if(old!=null && !limitChanged && old.number().equals(number)&&old.name().equals(name)&&old.ground().equals(ground)
                &&old.ownerId().equals(d.ownerId())&&old.registryId().equals(d.registryId())&&old.type().equals(d.type())
                &&old.operation().equals(d.operation())&&old.length().compareTo(d.length())==0
                &&old.tonnage().compareTo(d.tonnage())==0&&old.power().compareTo(d.power())==0
                &&d.zones().equals(new HashSet<>(db.queryForList("select fence_id from vessel_zone where vessel_id=?",String.class,id))))
            throw invalid("档案内容没有变化，无需重新核验");
        Map<String,Object> before=create?Map.of():snapshot(id);
        try{
            if(create){
                db.update("""
                    insert into vessel(vessel_no,name,owner_id,port_id,registry_id,vessel_type,length_m,tonnage,power_kw,operation_type,ground,status)
                    values(?,?,?,?,?,?,?,?,?,?,?,'PENDING')
                    """,number,name,d.ownerId(),d.portId(),d.registryId(),d.type(),d.length(),d.tonnage(),d.power(),d.operation(),ground);
                id=db.queryForObject("select id from vessel where vessel_no=?",Long.class,number);
            }else{
                changed(db.update("""
                    update vessel set vessel_no=?,name=?,owner_id=?,registry_id=?,vessel_type=?,length_m=?,tonnage=?,power_kw=?,
                    operation_type=?,ground=?,status=case when status='ACTIVE' then 'PENDING' else status end,version=version+1 where id=? and version=?
                    """,number,name,d.ownerId(),d.registryId(),d.type(),d.length(),d.tonnage(),d.power(),d.operation(),ground,id,d.version())==1);
                if(!old.ownerId().equals(d.ownerId()))db.update("""
                    update rectification set assignee_id=?,version=version+1
                    where vessel_id=? and status in ('PENDING','WORKING','REVIEW')
                    """,d.ownerId(),id);
            }
        }catch(DuplicateKeyException e){throw new ResponseStatusException(CONFLICT,"船号已存在，请核对登记信息");}
        for(String zone:db.queryForList("select fence_id from vessel_zone where vessel_id=?",String.class,id)){
            if(!d.zones().contains(zone))db.update("delete from vessel_zone where vessel_id=? and fence_id=?",id,zone);
        }
        for(String zone:d.zones())db.update("""
            insert into vessel_zone(vessel_id,fence_id) select ?,? where not exists
            (select 1 from vessel_zone where vessel_id=? and fence_id=?)
            """,id,zone,id,zone);
        long savedId=id;
        if(d.distances()!=null)d.distances().forEach((zone,limit)->
            db.update("update vessel_zone set max_distance_m=? where vessel_id=? and fence_id=?",limit,savedId,zone));
        return record(user,id,create?"VESSEL_CREATE":"VESSEL_EDIT",before,reason);
    }

    @PostMapping("/{id}/actions")
    public Result action(Principal actor,@PathVariable long id,@RequestBody Action a){
        String action=text(a.action(),"操作",20);
        boolean transfer=action.equals("TRANSFER");
        long user=access.require(actor,transfer?"transfer":"verify");
        var ship=access.lock(user,id,a.version());
        String reason=text(a.reason(),"原因",160);
        var before=snapshot(id);
        String port=ship.portId();
        String status=switch(action){
            case "VERIFY" -> "PENDING".equals(ship.status())?"ACTIVE":null;
            case "DISABLE" -> "ACTIVE".equals(ship.status())?"INACTIVE":null;
            case "REOPEN" -> "INACTIVE".equals(ship.status())?"PENDING":null;
            case "CANCEL" -> "CANCELLED";
            case "TRANSFER" -> ship.status();
            default -> null;
        };
        if(status==null)throw invalid("当前档案状态不允许此操作");
        if(transfer){
            if(a.portId()==null||a.portId().equals(port)||!db.queryForList("select id from port where id=? for update",String.class,a.portId()).contains(a.portId()))
                throw invalid("请选择其他有效监管港");
            port=a.portId();
        }
        if(action.equals("CANCEL")&&!db.queryForList("select id from voyage where vessel_id=? and state='AT_SEA' for update",Long.class,id).isEmpty())
            throw invalid("在海船舶不能注销");
        if(action.equals("VERIFY")){
            if(ship.power().signum()==0&&!"非机动渔船".equals(ship.type()))throw invalid("请先核对主机功率");
            if(!db.queryForList("select z.fence_id from vessel_zone z join fence f on f.id=z.fence_id where z.vessel_id=? and not ("+VALID_ZONE+")",Long.class,id).isEmpty())
                throw invalid("请先更新已失效的作业区");
        }
        changed(db.update("update vessel set status=?,port_id=?,version=version+1 where id=? and version=?",status,port,id,a.version())==1);
        if(action.equals("CANCEL")){
            db.update("""
                update vessel_acl set end_at=current_timestamp(3),version=version+1
                where vessel_id=? and start_at<current_timestamp(3) and (end_at is null or end_at>current_timestamp(3))
                """,id);
        }
        if(transfer)reminders.refresh("V",id);
        return record(user,id,"VESSEL_"+action,before,reason);
    }

    private String csv(String value){
        String cell=value.strip();
        if(!cell.isEmpty()&&"=+-@".indexOf(cell.charAt(0))>=0)cell="'"+cell;
        return "\""+cell.replace("\"","\"\"")+"\"";
    }
    @PostMapping("/export")
    public Result export(Principal actor,@RequestBody Export f){
        long user=access.require(actor,"export");
        String port=Objects.toString(f.port(),"");
        if(!port.matches("[0-9]{0,18}"))throw invalid("监管港无效");
        var rows=access.mapper.export(user,Objects.toString(f.keyword(),"").strip(),Objects.toString(f.status(),""),
                Objects.toString(f.type(),""),Objects.toString(f.operation(),""),port);
        StringBuilder out=new StringBuilder("船号,船名,监管港,作业方式,总吨位,档案状态\r\n");
        Map<String,String> labels=new HashMap<>();
        db.query("select type_code,code,name from dict_item",r->{labels.put(r.getString(1)+":"+r.getString(2),r.getString(3));});
        for(var row:rows)out.append(String.join(",",csv(row.number()),csv(row.name()),csv(row.port()),
                csv(labels.getOrDefault("OPERATION_TYPE:"+row.operation(),row.operation())),row.tonnage().toPlainString(),
                csv(labels.getOrDefault("VESSEL_STATUS:"+row.status(),row.status())))).append("\r\n");
        var log=audit.write(user,"VESSEL_EXPORT","vessel",Map.of(),Map.of("count",rows.size()),"导出授权档案列表");
        return new Result("OK","",out.toString(),log.requestId());
    }
}
