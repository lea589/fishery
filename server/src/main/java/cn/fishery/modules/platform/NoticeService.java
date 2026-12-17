package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class NoticeService {
    enum Kind { ACCOUNT, ACCESS, SETTING, LICENSE, VOYAGE, TRACKING, WEATHER, INCIDENT, ENFORCEMENT }
    record Body(Kind type,String title,String text,String key,String scope) {}
    record Item(String id,Body body,String created,String readAt,String confirmedAt,boolean canOpen) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final AuditService audit;

    NoticeService(JdbcTemplate db,ObjectMapper json,AuditService audit) {
        this.db=db;
        this.json=json;
        this.audit=audit;
    }

    void account(long user,String title,boolean confirm) {
        send(user,new Body(confirm?Kind.ACCESS:Kind.ACCOUNT,title,confirm?
            "请在个人中心核对当前角色和管辖港，核对后点击确认知悉。":"请在个人中心查看账号信息。如有疑问，请联系管理员。",null,null));
    }

    void send(long user,Body body) {
        try {
            db.update("insert into notice(user_id,dedup,body,status,attempts) values(?,?,?,'SENT',1)",
                    user,body.type()+":"+UUID.randomUUID(),json.writeValueAsString(body));
        } catch(JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }

    private Body decode(String data) {
        try {return json.readValue(data,Body.class);}
        catch(JsonProcessingException ex) {throw new IllegalStateException(ex);}
    }

    long unread(String user) {
        return db.queryForObject("select count(*) from notice where user_id=? and status='SENT' and read_at is null",
                Long.class,user);
    }

    @Transactional(readOnly=true)
    public Result list(Sessions.Viewer viewer,Kind type,Boolean unread,LocalDate start,LocalDate end,int page,int size) {
        AccountRepository.validatePage(page,size);
        if(start!=null&&end!=null&&start.isAfter(end))
            throw new ResponseStatusException(BAD_REQUEST,"开始日期不能晚于结束日期");
        String where=" from notice where user_id=? and status='SENT'";
        List<Object> args=new ArrayList<>();
        args.add(viewer.id());
        if(type!=null){where+=" and dedup like ?";args.add(type+":%");}
        if(unread!=null)where+=unread?" and read_at is null":" and read_at is not null";
        if(start!=null){where+=" and created_at>=?";args.add(start.atStartOfDay());}
        if(end!=null){where+=" and created_at<?";args.add(end.plusDays(1).atStartOfDay());}
        long total=db.queryForObject("select count(*)"+where,Long.class,args.toArray());
        args.add(size);
        args.add((long)(page-1)*size);
        Set<String> scopes=new HashSet<>();
        if(viewer.permissions().contains("settings:read")){
            scopes.add("GLOBAL");
            scopes.addAll(db.query(ParameterService.VISIBLE_PORTS,(r,i)->"PORT:"+r.getString(1),viewer.id(),viewer.id()));
        }
        var items=db.query("select id,body,created_at,read_at,confirmed_at"+where+" order by id desc limit ? offset ?",(r,i)->{
            var body=decode(r.getString(2));
            return new Item(r.getString(1),body,r.getString(3),r.getString(4),r.getString(5),
                    body.type()==Kind.ENFORCEMENT?viewer.permissions().contains("enforcement:read"):
                    body.type()==Kind.WEATHER?false:
                    body.type()==Kind.INCIDENT?viewer.permissions().contains("emergency:manage"):
                    body.type()==Kind.TRACKING?viewer.permissions().contains("tracking:read"):
                    body.type()==Kind.VOYAGE?viewer.permissions().contains("voyage:read"):
                    body.type()==Kind.LICENSE?viewer.permissions().contains("license:read"):body.type()!=Kind.SETTING||scopes.contains(body.scope()));
        },args.toArray());
        return Result.ok(Map.of("items",items,"total",total,"unread",unread(viewer.id())));
    }

    @Transactional
    public Result mark(String user,long id,boolean confirm) {
        var body=db.queryForList("select body from notice where user_id=? and id=? and status='SENT' for update",
                String.class,user,id).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"消息不存在"));
        if(confirm&&!Set.of(Kind.ACCESS,Kind.WEATHER).contains(decode(body).type()))
            throw new ResponseStatusException(BAD_REQUEST,"该消息无需确认");
        String field=confirm?"confirmed_at":"read_at";
        int changed=db.update("update notice set "+field+"=current_timestamp(3),version=version+1 where id=? and user_id=? and "+field+" is null",id,user);
        if(confirm&&changed==1)return audit.write(Long.parseLong(user),"NOTICE_CONFIRM","notice:"+id,
                Map.of("confirmed","待确认"),Map.of("confirmed","已确认"));
        return Result.ok(null);
    }
}
