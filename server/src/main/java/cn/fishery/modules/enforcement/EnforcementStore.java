package cn.fishery.modules.enforcement;

import cn.fishery.modules.platform.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class EnforcementStore {
    final JdbcTemplate db;
    final AuditService audit;
    private final Sessions sessions;
    private final ObjectMapper json;
    EnforcementStore(JdbcTemplate db,AuditService audit,Sessions sessions,ObjectMapper json){
        this.db=db;this.audit=audit;this.sessions=sessions;this.json=json;
    }
    static LocalDateTime now(){return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);}
    static ResponseStatusException bad(String msg){return new ResponseStatusException(BAD_REQUEST,msg);}
    static ResponseStatusException denied(){return new ResponseStatusException(NOT_FOUND,"无权访问或记录不存在");}
    static ResponseStatusException stale(){return new ResponseStatusException(CONFLICT,"状态已变化，请刷新后重试");}
    static String text(String s,int max,String label){
        if(s==null||s.isBlank()||s.trim().length()>max)throw bad(label+"须为 1 至 "+max+" 字");
        return s.trim();
    }
    record Actor(long id,boolean manage,boolean submit,boolean tracking){}
    Actor actor(Principal p){
        var viewer=sessions.current(p);
        var permissions=viewer.permissions();
        if(!permissions.contains("enforcement:read"))throw new ResponseStatusException(FORBIDDEN,"无查看权限");
        return new Actor(Long.parseLong(viewer.id()),permissions.contains("enforcement:manage"),permissions.contains("enforcement:submit"),
            permissions.contains("tracking:read")&&permissions.contains("tracking:manage"));
    }
    static final String ACCESS="""
        select v.id,v.vessel_no,v.name,v.port_id,v.vessel_type,v.owner_id,a.display_name,
        (?=1 and exists(select 1 from account_port ap where ap.user_id=? and ap.port_id=v.port_id)) managed,
        (v.owner_id=? or exists(select 1 from vessel_acl x where x.vessel_id=v.id and x.user_id=?
        and x.start_at<=current_timestamp(3) and (x.end_at is null or x.end_at>current_timestamp(3)))) mine
        from vessel v join account a on a.id=v.owner_id
        """;
    record Boat(long id,String number,String name,long port,String type,long owner,String ownerName,boolean managed,boolean mine){}
    List<Boat> boats(Actor a,Long id,boolean lock){
        var params=new ArrayList<Object>(List.of(a.manage?1:0,a.id,a.id,a.id));
        if(id!=null)params.add(id);
        return db.query(ACCESS+(id==null?" order by v.id":" where v.id=?")+(lock?" for update":""),
            (r,i)->new Boat(r.getLong(1),r.getString(2),r.getString(3),r.getLong(4),r.getString(5),r.getLong(6),
            r.getString(7),r.getBoolean(8),r.getBoolean(9)),params.toArray()).stream().filter(b->b.managed||b.mine).toList();
    }
    Boat boat(Actor a,long id,boolean lock,boolean manage){
        return boats(a,id,lock).stream().filter(b->!manage||b.managed).findFirst().orElseThrow(EnforcementStore::denied);
    }
    long id(){return db.queryForObject("select last_insert_id()",Long.class);}
    String encode(Object data){
        try{return json.writeValueAsString(data);}catch(Exception e){throw new IllegalStateException(e);}
    }
    List<Map<String,Object>> rows(String sql,Object... args){
        return db.query(sql,(r,i)->{
            Map<String,Object> row=new LinkedHashMap<>();
            for(int col=1;col<=r.getMetaData().getColumnCount();col++){
                String key=r.getMetaData().getColumnLabel(col).toLowerCase(Locale.ROOT);
                row.put(key,key.endsWith("_at")||key.equals("deadline")?r.getObject(col,LocalDateTime.class):
                    Set.of("snapshot","evidence").contains(key)?r.getString(col):r.getObject(col));
            }
            return row;
        },args);
    }
    void notify(long user,String dedup,String title,String message,String scope,long key){
        String token="ENFORCEMENT:"+dedup;
        if(!db.queryForList("select id from notice where user_id=? and dedup=?",Long.class,user,token).isEmpty())return;
        db.update("insert into notice(user_id,dedup,body,status,attempts) values(?,?,?,'SENT',1)",user,token,
            encode(Map.of("type","ENFORCEMENT","title",title,"text",message,"scope",scope,"key",String.valueOf(key))));
    }
    List<Long> staff(long port){
        return db.queryForList("""
            select distinct a.id from account a join account_port ap on ap.user_id=a.id
            join account_role ar on ar.user_id=a.id join role_permission rp on rp.role_id=ar.role_id
            join permission p on p.id=rp.permission_id where a.enabled=true and ap.port_id=? and p.code='enforcement:manage'
            """,Long.class,port);
    }
    record Proof(String name,String content){}
    long save(Proof proof,long user){
        if(proof==null)throw bad("请上传证明材料");
        String name=text(proof.name,255,"文件名");
        byte[] bytes;
        try{bytes=Base64.getDecoder().decode(Objects.toString(proof.content,""));}catch(IllegalArgumentException e){throw bad("附件编码错误");}
        if(bytes.length==0||bytes.length>3145728)throw bad("附件须在 3 MB 以内");
        try{
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)","enforcement/"+UUID.randomUUID(),name,hash,user);
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        long file=id();
        db.update("insert into enforcement_file(attachment_id,content) values(?,?)",file,bytes);
        return file;
    }
}
