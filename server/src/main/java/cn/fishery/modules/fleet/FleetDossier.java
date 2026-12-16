package cn.fishery.modules.fleet;

import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static cn.fishery.modules.fleet.FleetAccess.*;

@RestController
@RequestMapping("/api/v1/vessels/{id}")
public class FleetDossier {
    private final JdbcTemplate db;
    private final FleetAccess access;
    private final AuditService audit;
    private final ObjectMapper json;
    FleetDossier(FleetAccess access,AuditService audit,ObjectMapper json){
        this.db=access.db;this.access=access;this.audit=audit;this.json=json;
    }

    private List<List<String>> rows(String sql,Object...args){
        return db.query(sql,(r,i)->{
            List<String> cells=new ArrayList<>();
            for(int n=1;n<=r.getMetaData().getColumnCount();n++)cells.add(Objects.toString(r.getString(n),"—"));
            return cells;
        },args);
    }
    record History(String time,String status,String port,com.fasterxml.jackson.databind.JsonNode facts){}
    record Delegate(Integer version,String userId,LocalDateTime end,String revokeId,String reason){}

    @GetMapping("/dossier")
    @Transactional(readOnly=true)
    public Result dossier(Principal actor,@PathVariable long id){
        var viewer=access.viewer(actor);
        long user=Long.parseLong(viewer.id());
        var v=access.read(user,id);
        boolean manages=access.manages(user,v.portId());
        var data=new LinkedHashMap<String,Object>();
        data.put("ship",v);
        data.put("manages",manages);
        data.put("zones",rows("select f.id,f.name,f.revision,case when "+VesselArchive.VALID_ZONE+
                " then '有效' else '失效' end,coalesce(cast(z.max_distance_m as char(20)),'') from vessel_zone z join fence f on f.id=z.fence_id where z.vessel_id=?",id));
        var history=db.query("""
            select h.effective_at,h.status,p.name,h.facts from vessel_history h join port p on p.id=h.port_id
            where h.vessel_id=? order by h.effective_at desc,h.id desc
            """,(r,i)->{
                try{
                    var facts=json.readTree(Objects.toString(r.getString(4),"{}"));
                    if(!manages&&facts.isObject())((com.fasterxml.jackson.databind.node.ObjectNode)facts)
                            .remove(List.of("operator","ownerId","owner","reason"));
                    return new History(r.getString(1),r.getString(2),r.getString(3),facts);
                }catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalStateException(ex);}
            },id);
        data.put("history",history);
        data.put("verified",history.stream().filter(h->"VESSEL_VERIFY".equals(h.facts().path("action").asText()))
                .map(History::time).findFirst().orElse(""));
        data.put("crew",rows("""
            select c.name,a.duty,a.start_at,a.end_at from assignment a join crew c on c.id=a.crew_id
            where a.vessel_id=? order by a.start_at desc
            """,id));
        data.put("certs",rows("""
            select coalesce(i.name,c.kind),c.revision,c.valid_from,c.expires_on,c.status,c.verified_at
            from certificate c left join dict_item i on i.type_code='CERTIFICATE_KIND' and i.code=c.kind
            where c.vessel_id=? order by c.kind,c.revision desc
            """,id));
        String voyageScope="""
             (y.applicant_id=? or exists(select 1 from account_port ap where ap.port_id=y.port_id and ap.user_id=?))
            """;
        data.put("voyages",rows("""
            select y.voyage_no,p.name,y.plan_start,y.plan_end,y.state from voyage y join port p on p.id=y.port_id
            where y.vessel_id=? and
            """+voyageScope+" order by y.id desc",id,user,user));
        data.put("violations",rows("""
            select e.id,e.kind,e.happened_at,y.voyage_no,e.status from violation e
            left join alert a on a.id=e.alert_id left join voyage y on y.id=coalesce(e.voyage_id,a.voyage_id)
            where e.vessel_id=? and (y.id is null or
            """+voyageScope+") order by e.happened_at desc",id,user,user));
        data.put("equipment",EquipmentLedger.list(db,id));
        if(manages&&viewer.permissions().contains("fleet:delegate"))
            data.put("delegates",rows("""
                select l.id,a.display_name,a.login,l.start_at,l.end_at from vessel_acl l join account a on a.id=l.user_id
                where l.vessel_id=? and l.start_at<=current_timestamp(3) and (l.end_at is null or l.end_at>current_timestamp(3))
                order by l.id desc
                """,id));
        return Result.ok(data);
    }

    @PostMapping("/delegates")
    @Transactional
    public Result delegate(Principal actor,@PathVariable long id,@RequestBody Delegate d){
        long user=access.require(actor,"delegate");
        var ship=access.lock(user,id,d.version());
        String reason=text(d.reason(),"原因",160);
        var now=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        if(d.revokeId()!=null){
            var agent=db.queryForList("select user_id from vessel_acl where id=? and vessel_id=?",String.class,d.revokeId(),id)
                    .stream().findFirst().orElseThrow(FleetAccess::missing);
            changed(db.update("""
                update vessel_acl set end_at=?,version=version+1 where id=? and vessel_id=? and start_at<?
                and (end_at is null or end_at>?)
                """,now,d.revokeId(),id,now,now)==1);
            return audit.write(user,"VESSEL_REVOKE","vessel:"+id,Map.of("agent",agent),Map.of(),reason);
        }
        if(d.end()==null||!d.end().isAfter(now)||d.end().getYear()>9999)throw invalid("截止时间须晚于当前北京时间");
        if(d.userId()==null||d.userId().equals(ship.ownerId())||d.userId().equals(String.valueOf(user))||
            !db.queryForList("""
                select a.id from account a join account_role ar on a.id=ar.user_id
                join role_permission rp on rp.role_id=ar.role_id join permission p on p.id=rp.permission_id
                where a.id=? and a.enabled=true and p.code='fleet:detail'
                """,String.class,d.userId()).contains(d.userId()))throw invalid("请选择有效代办人，船东及本人无需授权");
        if(!db.queryForList("""
            select id from vessel_acl where vessel_id=? and user_id=? and start_at<? and (end_at is null or end_at>?) for update
            """,Long.class,id,d.userId(),d.end(),now).isEmpty())throw invalid("该时段已有授权");
        db.update("insert into vessel_acl(vessel_id,user_id,start_at,end_at) values(?,?,?,?)",id,d.userId(),now,d.end());
        return audit.write(user,"VESSEL_DELEGATE","vessel:"+id,Map.of(),Map.of("agent",d.userId(),"end",d.end().toString()),reason);
    }
}
