package cn.fishery.modules.license;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import static cn.fishery.modules.license.LicenseBook.*;

@Service
@EnableScheduling
public class LicenseReminders {
    private final LicenseBook book;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    LicenseReminders(LicenseBook book,ObjectMapper json,PlatformTransactionManager manager){
        this.book=book;this.db=book.db;this.json=json;
        tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    @Scheduled(cron="0 0 8 * * *",zone="Asia/Shanghai")
    public void daily(){
        for(var s:book.subjects(null,null,null)){
            try{tx.executeWithoutResult(status->refresh(s.type(),Long.parseLong(s.id())));}
            catch(RuntimeException ex){
                org.slf4j.LoggerFactory.getLogger(getClass()).error("证照提醒重算失败 {}",s.key(),ex);
            }
        }
    }

    // Call within the transaction changing this subject, or a per-subject scheduled transaction.
    public void refresh(String type,long id){
        String table=type.equals("V")?"vessel":"crew";
        db.queryForList("select id from "+table+" where id=? for update",Long.class,id);
        var subject=book.subjects(null,type,id).stream().findFirst().orElse(null);
        if(subject==null)return;
        var rows=book.rows(subject,book.now(),new HashMap<>());
        var recipients=db.queryForList("""
            select distinct ap.user_id from account_port ap join account a on a.id=ap.user_id
            join account_role ar on ar.user_id=a.id join role_permission rp on rp.role_id=ar.role_id
            join permission p on p.id=rp.permission_id
            where a.enabled=true and ap.port_id=? and p.code='license:read'
            """,Long.class,subject.portId());
        String prefix="LICENSE:"+subject.key()+":";
        Set<String> live=new HashSet<>();
        for(var row:rows){
            var d=row.doc();
            if(d==null)continue;
            if("已归档".equals(row.level())&&"VERIFIED".equals(d.status()))
                db.update("update certificate set status='ARCHIVED',version=version+1 where id=? and status='VERIFIED'",d.id());
            if(!Set.of("过期","临期","紧急").contains(row.level()))continue;
            String key=prefix+d.id()+":"+row.level();
            String label=db.queryForList("select name from dict_item where type_code='CERTIFICATE_KIND' and code=?",String.class,row.kind())
                    .stream().findFirst().orElse(row.kind());
            String body;
            try{
                body=json.writeValueAsString(Map.of("type","LICENSE","title",label+" · "+row.level(),
                        "text",subject.name()+" 的"+label+"到期日为 "+d.end()+"。请核对证照并及时换证。",
                        "key",d.id(),"scope",subject.key()));
            }catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalStateException(ex);}
            for(long user:recipients){
                live.add(user+"/"+key);
                db.update("""
                    insert into notice(user_id,dedup,body,status,attempts) values(?,?,?,'SENT',1)
                    on duplicate key update status='SENT'
                    """,user,key,body);
            }
        }
        var closed=db.query("select id,user_id,dedup from notice where status='SENT' and dedup like ?",
                (r,i)->live.contains(r.getLong(2)+"/"+r.getString(3))?null:r.getLong(1),prefix+"%");
        for(Long notice:closed)if(notice!=null)db.update("update notice set status='CLOSED',version=version+1 where id=?",notice);
    }
}
