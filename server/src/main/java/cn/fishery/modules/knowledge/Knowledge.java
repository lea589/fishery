package cn.fishery.modules.knowledge;

import cn.fishery.modules.platform.*;
import com.fasterxml.jackson.databind.*;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class Knowledge {
    final JdbcTemplate db;
    final ObjectMapper json;
    final AuditService audit;
    final Sessions sessions;
    Knowledge(JdbcTemplate db,ObjectMapper json,AuditService audit,Sessions sessions){
        this.db=db;this.json=json;this.audit=audit;this.sessions=sessions;
    }
    static LocalDateTime now(){return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0);}
    static ResponseStatusException bad(String s){return new ResponseStatusException(BAD_REQUEST,s);}
    static ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"无权访问或记录不存在");}
    static ResponseStatusException stale(){return new ResponseStatusException(CONFLICT,"状态已变化，请刷新后重试");}
    static String text(String s,int size){
        if(s==null||s.isBlank()||s.strip().length()>size)throw bad("请输入 1 至 "+size+" 字");
        return s.strip();
    }
    record User(long id,List<String> permissions){
        boolean can(String code){return permissions.contains(code);}
    }
    User user(Principal p,String... rights){
        var v=sessions.current(p);
        if(Arrays.stream(rights).noneMatch(r->v.permissions().contains("knowledge:"+r)))
            throw new ResponseStatusException(FORBIDDEN,"无此权限");
        return new User(Long.parseLong(v.id()),v.permissions());
    }
    String encode(Object o){
        try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException(e);}
    }
    JsonNode parse(String s){
        try{return json.readTree(s);}catch(Exception e){throw new IllegalStateException(e);}
    }
    long id(){return db.queryForObject("select last_insert_id()",Long.class);}
    List<Map<String,Object>> rows(String sql,Object... args){
        return db.query(sql,(r,i)->{
            var row=new LinkedHashMap<String,Object>();
            for(int n=1;n<=r.getMetaData().getColumnCount();n++)
                row.put(r.getMetaData().getColumnLabel(n).toLowerCase(Locale.ROOT),r.getObject(n));
            return row;
        },args);
    }
}
