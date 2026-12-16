package cn.fishery.modules.license;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

@Component
public class LicenseFiles {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    LicenseFiles(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}
    private static ResponseStatusException invalid(String reason){return new ResponseStatusException(BAD_REQUEST,reason);}
    public static final List<String> DUTIES=List.of("船长","大副","二副","三副","轮机长","大管轮","二管轮","三管轮","普通船员");
    public static final List<String> GRADES=List.of("一等","二等","三等","四等","五等","普通船员");
    public record Scope(String duty,String grade,BigDecimal tonnage,BigDecimal power,Set<String> operations){}
    public record Proof(String name,String content){}
    public Scope parse(String value){
        if(value==null)return null;
        try{return json.readValue(value,Scope.class);}
        catch(JsonProcessingException ex){return null;}
    }
    public String encode(Scope value){
        if(value==null)return null;
        try{return json.writeValueAsString(value);}
        catch(JsonProcessingException ex){throw new IllegalStateException(ex);}
    }
    public long upload(Proof proof,long user){
        if(proof==null)throw invalid("请上传核验凭证");
        String name=Objects.toString(proof.name(),"").strip();
        if(name.isEmpty()||name.length()>255)throw invalid("文件名无效");
        byte[] bytes;
        try{bytes=Base64.getDecoder().decode(Objects.toString(proof.content(),""));}
        catch(IllegalArgumentException e){throw invalid("文件读取失败");}
        if(bytes.length==0||bytes.length>3145728)throw invalid("凭证不能为空且不能超过 3 MB");
        String key="certificate/"+UUID.randomUUID();
        try{
            var sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)",key,name,sha,user);
        }catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
        long file=db.queryForObject("select id from attachment where object_key=?",Long.class,key);
        db.update("insert into crew_document(attachment_id,content) values(?,?)",file,bytes);
        return file;
    }
    public void validate(Scope s){
        if(s==null||s.duty()==null||s.grade()==null||!DUTIES.contains(s.duty())||!GRADES.contains(s.grade()))
            throw invalid("请选择证书职务和等级");
        if("普通船员".equals(s.duty())!="普通船员".equals(s.grade()))throw invalid("普通船员职务和等级须对应");
        if(s.tonnage()==null||s.tonnage().signum()<=0||s.power()==null||s.power().signum()<0)
            throw invalid("请填写有效的吨位和功率上限");
        if(s.operations()==null||s.operations().isEmpty()||!new HashSet<>(db.queryForList("""
            select i.code from dict_item i join dict_type t on i.type_code=t.code
            where i.type_code='OPERATION_TYPE' and i.enabled=true and t.enabled=true
            """,String.class)).containsAll(s.operations()))throw invalid("请选择有效作业方式");
    }

}
