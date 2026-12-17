package cn.fishery.modules.emergency;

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
class EmergencyStore {
    final JdbcTemplate db;
    final ObjectMapper json;
    final Sessions sessions;
    final AuditService audit;
    final ParameterService settings;
    EmergencyStore(JdbcTemplate db,ObjectMapper json,Sessions sessions,AuditService audit,ParameterService settings){
        this.db=db;this.json=json;this.sessions=sessions;this.audit=audit;this.settings=settings;
    }
    static LocalDateTime now(){return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);}
    static ResponseStatusException bad(String message){return new ResponseStatusException(BAD_REQUEST,message);}
    static ResponseStatusException stale(){return new ResponseStatusException(CONFLICT,"状态或对象已变化，请刷新后重试");}
    static ResponseStatusException denied(){return new ResponseStatusException(NOT_FOUND,"记录不存在或超出管辖范围");}
    static String text(String value,int limit,String label){
        if(value==null||value.isBlank()||value.trim().length()>limit)throw bad(label+"须为 1 至 "+limit+" 个字符");
        return value.trim();
    }
    long user(Principal actor){
        var viewer=sessions.current(actor);
        if(!viewer.permissions().contains("emergency:manage"))throw new ResponseStatusException(FORBIDDEN,"无应急管理权限");
        return Long.parseLong(viewer.id());
    }
    String port(long user,long port){
        return db.queryForList("select p.code from port p join account_port ap on ap.port_id=p.id where p.id=? and ap.user_id=?",String.class,port,user)
            .stream().findFirst().orElseThrow(EmergencyStore::denied);
    }
    long id(){return db.queryForObject("select last_insert_id()",Long.class);}
    String encode(Object o){
        try{return json.writeValueAsString(o);}catch(Exception ex){throw new IllegalStateException(ex);}
    }
    JsonNode parse(String s){
        try{return json.readTree(s);}catch(Exception ex){throw new IllegalStateException(ex);}
    }
    List<Map<String,Object>> rows(String sql,Object... params){
        return db.query(sql,(r,i)->{
            Map<String,Object> row=new LinkedHashMap<>();
            for(int col=1;col<=r.getMetaData().getColumnCount();col++){
                String key=r.getMetaData().getColumnLabel(col).toLowerCase(Locale.ROOT);
                row.put(key,key.endsWith("_at")||key.equals("deadline")?r.getObject(col,LocalDateTime.class):r.getObject(col));
            }
            return row;
        },params);
    }
    void notify(long user,String type,String key,String title,String text,long ref,boolean enabled){
        String body=encode(Map.of("type",type,"title",title,"text",text,"key",String.valueOf(ref),"scope",""));
        String status=enabled?"SENT":"FAILED";
        var previous=db.queryForList("select status from notice where user_id=? and dedup=?",String.class,user,key);
        if(previous.isEmpty())db.update("insert into notice(user_id,dedup,body,status,attempts) values(?,?,?,?,1)",user,key,body,status);
        else if(previous.get(0).equals("FAILED"))
            db.update("update notice set status=?,attempts=attempts+1,version=version+1 where user_id=? and dedup=?",status,user,key);
    }
}
