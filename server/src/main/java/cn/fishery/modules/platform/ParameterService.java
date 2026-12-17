package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class ParameterService {
    record Spec(String key,String name,String unit,int initial,int min,int max,boolean perPort,String usage) {}
    record Payload(int value,String unit,String reason,boolean inherit) {}
    record Publish(String key,String scope,Integer value,LocalDateTime effective,String reason,Integer revision,boolean inherit) {}
    record Revision(String key,String scope,int revision,int value,String unit,LocalDateTime effective,
                    String editor,String reason,boolean inherit) {}
    record Row(Spec spec,int value,String source,int revision,Revision current,Revision pending) {}
    record Port(String code,String name) {}

    private static final List<Spec> SPECS=List.of(
        new Spec("fleet.page_size","渔船档案每页条数","条",8,5,100,false,"渔船档案"),
        new Spec("notice.page_size","消息中心每页条数","条",10,5,50,false,"消息中心"),
        new Spec("certificate.remind_days","证照到期提前提醒","天",30,1,365,true,"证照台账"),
        new Spec("track.offline_minutes","船位失联判定时长","分钟",5,1,1440,true,"船位监控"),
        new Spec("emergency.response_minutes","高等级应急首响时限","分钟",10,1,1440,true,"应急工单")
    );

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Sessions sessions;
    private final AuditService audit;
    private final NoticeService notices;
    public ParameterService(JdbcTemplate db,ObjectMapper json,NoticeService notices,Sessions sessions,AuditService audit) {
        this.db=db; this.json=json; this.sessions=sessions; this.audit=audit;
        this.notices=notices;
    }
    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(ChronoUnit.SECONDS);
    }
    private long require(Principal actor,boolean edit) {
        var viewer=sessions.current(actor);
        if(!viewer.permissions().contains("settings:read") || edit&&!viewer.permissions().contains("settings:write"))
            throw new ResponseStatusException(FORBIDDEN,"无参数管理权限");
        return Long.parseLong(viewer.id());
    }

    private Spec spec(String key) {
        return SPECS.stream().filter(s->s.key().equals(key)).findFirst()
                .orElseThrow(()->new ResponseStatusException(BAD_REQUEST,"未知参数"));
    }
    static final String VISIBLE_PORTS="""
            select p.code,p.name from port p
            where (exists(select 1 from account_port ap where ap.port_id=p.id and ap.user_id=?)
                or exists(select 1 from account_role ar join app_role r on ar.role_id=r.id
                          where ar.user_id=? and r.code='ADMIN'))
            """;

    private void checkScope(long user,String scope,boolean lock) {
        if("GLOBAL".equals(scope))return;
        if(scope==null || !scope.startsWith("PORT:") ||
            db.query(VISIBLE_PORTS+" and p.code=?"+(lock?" for update":""),(r,i)->r.getString(1),user,user,scope.substring(5))
              .stream().noneMatch(c->scope.equals("PORT:"+c)))
            throw new ResponseStatusException(BAD_REQUEST,"请选择有权管理的港口");
    }
    private Payload decode(String data) {
        try { return json.readValue(data,Payload.class); }
        catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalStateException("参数格式错误",ex);}
    }
    private String encode(Payload data) {
        try { return json.writeValueAsString(data); }
        catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalStateException(ex);}
    }

    private List<Revision> revisions(String key,String scope,LocalDateTime time) {
        // For the list only the latest submission and the active version are needed.
        String limit=time==null?"":"""
             and (s.revision=(select max(revision) from setting where config_key=? and scope_code=?)
               or s.revision=(select max(revision) from setting where config_key=? and scope_code=? and valid_from<=?))
            """;
        Object[] args=time==null?new Object[]{key,scope}:new Object[]{key,scope,key,scope,key,scope,time};
        return db.query("""
            select s.config_key,s.scope_code,s.revision,s.payload,s.valid_from,a.display_name
            from setting s join account a on a.id=s.editor_id
            where s.config_key=? and s.scope_code=?
            """+limit+" order by s.revision desc",(r,i)->{
                var p=decode(r.getString(4));
                return new Revision(r.getString(1),r.getString(2),r.getInt(3),p.value(),p.unit(),
                        r.getObject(5,LocalDateTime.class),r.getString(6),p.reason(),p.inherit());
            },args);
    }
    private Row resolve(Spec spec,String scope,LocalDateTime time) {
        var versions=revisions(spec.key(),scope,time);
        var latest=versions.isEmpty()?null:versions.get(0);
        var current=versions.stream().filter(v->!v.effective().isAfter(time)).findFirst().orElse(null);
        int value=spec.initial();
        String source="默认值";
        if(current!=null&&!current.inherit()) {
            value=current.value();
            source="GLOBAL".equals(scope)?"全局":"港口";
        } else if(!"GLOBAL".equals(scope)) {
            value=resolve(spec,"GLOBAL",time).value();
            source="继承全局";
        }
        return new Row(spec,value,source,latest==null?0:latest.revision(),current,
                latest!=null&&latest.effective().isAfter(time)?latest:null);
    }

    public int responseMinutes(String port){return resolve(spec("emergency.response_minutes"),"PORT:"+port,now()).value();}

    public int offlineMinutes(String port){return resolve(spec("track.offline_minutes"),"PORT:"+port,now()).value();}

    public int reminderDays(String portCode){
        return resolve(spec("certificate.remind_days"),"PORT:"+portCode,now()).value();
    }

    public int pageSize(String key) {
        var spec=spec(key);
        var values=db.queryForList("""
            select payload from setting where config_key=? and scope_code='GLOBAL'
            and valid_from<=? order by revision desc limit 1
            """,String.class,key,now());
        return values.isEmpty()?spec.initial():decode(values.get(0)).value();
    }

    @Transactional(readOnly=true)
    public Result list(Principal actor,String scope) {
        long uid=require(actor,false);
        checkScope(uid,scope,false);
        var time=now();
        var rows=SPECS.stream().filter(s->"GLOBAL".equals(scope)||s.perPort()).map(s->resolve(s,scope,time)).toList();
        var ports=db.query(VISIBLE_PORTS+" order by p.id",(r,i)->new Port(r.getString(1),r.getString(2)),uid,uid);
        return Result.ok(Map.of("items",rows,"ports",ports));
    }

    public Result history(Principal actor,String key,String scope) {
        long uid=require(actor,false);
        spec(key);
        checkScope(uid,scope,false);
        return Result.ok(revisions(key,scope,null));
    }

    @Transactional
    public Result publish(Principal actor,Publish input) {
        long uid=require(actor,true);
        var spec=spec(input.key());
        String scope=input.scope();
        checkScope(uid,scope,true);
        if(!spec.perPort()&&!"GLOBAL".equals(scope) || input.inherit()&&"GLOBAL".equals(scope))
            throw new ResponseStatusException(BAD_REQUEST,"该参数不支持此范围");
        if(input.reason()==null||input.reason().isBlank()||input.reason().length()>160)
            throw new ResponseStatusException(BAD_REQUEST,"请填写 1 至 160 字的变更原因");
        var time=now();
        LocalDateTime effective=input.effective()==null?time:input.effective().truncatedTo(ChronoUnit.SECONDS);
        if(effective.isBefore(time)||effective.getYear()>9999)
            throw new ResponseStatusException(BAD_REQUEST,"生效时间不能早于当前北京时间");
        var before=resolve(spec,scope,time);
        if(input.revision()==null||input.revision()!=before.revision())
            throw new ResponseStatusException(CONFLICT,"已有新版本，请刷新后操作");
        Integer value=input.inherit()?Integer.valueOf(resolve(spec,"GLOBAL",time).value()):input.value();
        if(value==null||value<spec.min()||value>spec.max())
            throw new ResponseStatusException(BAD_REQUEST,"参数值超出允许范围");
        int revision=before.revision()+1;
        var payload=new Payload(value,spec.unit(),input.reason().strip(),input.inherit());
        try {
            db.update("insert into setting(config_key,scope_code,revision,payload,valid_from,editor_id) values(?,?,?,?,?,?)",
                    spec.key(),scope,revision,encode(payload),effective,uid);
        } catch(DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT,"已有新版本，请刷新后操作");
        }
        notices.send(uid,new NoticeService.Body(NoticeService.Kind.SETTING,spec.name()+" · V"+revision+" 已发布",
                "适用范围："+scope+"。生效时间："+effective.toString().replace('T',' ')+"（北京时间）。",spec.key(),scope));
        return audit.write(uid,"SETTING_PUBLISH",spec.key()+"/"+scope,
            Map.of("value",before.value(),"revision",before.current()==null?0:before.current().revision()),
            Map.of("key",spec.key(),"scope",scope,"value",input.inherit()?"继承全局":value,
                    "unit",spec.unit(),"effective",effective.toString(),"revision",revision),payload.reason());
    }
}
