package cn.fishery.modules.compliance;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.compliance.RuleEngine.*;

@Service
class RuleCatalog {
    final JdbcTemplate db;
    final ObjectMapper json;
    RuleCatalog(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}
    static ResponseStatusException bad(String message){return new ResponseStatusException(BAD_REQUEST,message);}
    static ResponseStatusException conflict(){return new ResponseStatusException(CONFLICT,"规则已发生变化，请刷新后重试");}
    String encode(Object value){
        try{return json.writeValueAsString(value);}catch(Exception ex){throw new IllegalStateException(ex);}
    }
    <T> T decode(String value,Class<T> type){
        try{return json.readValue(value,type);}catch(Exception ex){throw new IllegalStateException("无法读取规则快照",ex);}
    }
    record Clause(long id,String title,String content,LocalDate start,LocalDate end){}
    List<Clause> clauses(){
        return db.query("""
            select c.id,concat(d.title,' V',d.revision,' · ',c.clause),c.content,d.valid_from,d.valid_to
            from chunk c join doc_version d on d.id=c.doc_id
            where d.status='PUBLISHED' and c.strategy='CLAUSE' order by c.id
            """,(r,i)->new Clause(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,LocalDate.class),r.getObject(5,LocalDate.class)));
    }
    List<String> types(){
        return db.queryForList("select code from dict_item where type_code='VESSEL_TYPE' and enabled=true order by sort_order",String.class);
    }
    List<Rule> list(){
        return db.query("""
            select r.*,concat(d.title,' V',d.revision,' · ',c.clause) basis,c.content
            from rule_version r join chunk c on c.id=r.chunk_id join doc_version d on d.id=c.doc_id
            order by r.code,r.revision desc
            """,(r,i)->new Rule(r.getLong("id"),r.getString("code"),r.getString("name"),r.getInt("revision"),
            r.getInt("priority"),r.getString("decision"),decode(r.getString("conditions"),Conditions.class),
            r.getString("guidance"),r.getLong("chunk_id"),r.getString("basis"),r.getString("content"),
            r.getString("status"),r.getObject("valid_from",LocalDateTime.class).toLocalDate(),
            r.getObject("valid_to",LocalDateTime.class)==null?null:r.getObject("valid_to",LocalDateTime.class).toLocalDate(),r.getInt("version")));
    }
    void lock(){
        // Serialize version allocation, overlap checks and publication across application instances.
        db.queryForObject("select id from permission where code='rule:read' for update",Long.class);
    }
    void validateRule(Rule rule){
        if(rule.code()==null||!rule.code().matches("R-[0-9]{3,8}")||rule.name()==null||rule.name().isBlank()||rule.name().length()>96
                ||rule.priority()<1||rule.priority()>9999||!Set.of("DENY","LIMIT").contains(Objects.toString(rule.decision(),""))
                ||rule.guidance()==null||rule.guidance().isBlank()||rule.guidance().length()>255)
            throw bad("检查编号 R-数字（3 至 8 位）、名称、优先级、结论和整改提示");
        if(rule.start()==null||rule.start().getYear()<1000||rule.start().getYear()>9999||
                rule.end()!=null&&(!rule.start().isBefore(rule.end())||rule.end().getYear()>9999))
            throw bad("失效日须晚于生效日，失效日当天不再生效");
        try{validate(rule.conditions());}catch(IllegalArgumentException ex){throw bad(ex.getMessage());}
        if(!types().containsAll(rule.conditions().types()))throw bad("适用船型已停用或不存在");
        if(clauses().stream().noneMatch(c->c.id()==rule.chunk()&&!c.content().isBlank()&&!rule.start().isBefore(c.start())
                &&(c.end()==null||rule.end()!=null&&!rule.end().isAfter(c.end()))))
            throw bad("请绑定覆盖整个生效区间的已发布条款");
    }
    List<Hit> test(Rule r){
        validateRule(r);
        try{return trials(r);}catch(IllegalArgumentException ex){throw bad(ex.getMessage());}
    }
    Rule find(long id){
        return list().stream().filter(r->r.id()==id).findFirst().orElseThrow(()->bad("规则版本不存在"));
    }
    int save(Rule input){
        lock();
        validateRule(input);
        if(input.id()>0){
            var old=find(input.id());
            if(!old.status().equals("DRAFT")||!old.code().equals(input.code())||old.version()!=input.version())throw conflict();
            db.update("""
                update rule_version set name=?,priority=?,decision=?,conditions=?,guidance=?,chunk_id=?,valid_from=?,valid_to=?,version=version+1
                where id=?
                """,input.name(),input.priority(),input.decision(),encode(input.conditions()),input.guidance(),input.chunk(),
                    input.start(),input.end(),input.id());
            return old.revision();
        }
        var versions=list().stream().filter(r->r.code().equals(input.code())).toList();
        if(versions.stream().anyMatch(r->r.status().equals("DRAFT")))throw bad("同编号已有草稿，请编辑现有草稿");
        int next=versions.stream().mapToInt(Rule::revision).max().orElse(0)+1;
        db.update("""
            insert into rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from,valid_to)
            values(?,?,?,?,?,?,?,?,'DRAFT',?,?)
            """,input.code(),input.name(),next,input.priority(),input.decision(),encode(input.conditions()),input.guidance(),
                input.chunk(),input.start(),input.end());
        return next;
    }
    Rule transition(long id,int version,boolean publish){
        lock();
        Rule r=find(id);
        if(r.version()!=version||!r.status().equals(publish?"DRAFT":"PUBLISHED"))throw conflict();
        if(publish){
            test(r);
            if(list().stream().anyMatch(x->x.code().equals(r.code())&&x.status().equals("PUBLISHED")&&
                    (r.end()==null||x.start().isBefore(r.end()))&&(x.end()==null||r.start().isBefore(x.end()))))
                throw bad("与同编号已发布版本生效期重叠，请调整日期或先停用原版本");
        }
        db.update("update rule_version set status=?,version=version+1 where id=?",publish?"PUBLISHED":"DISABLED",id);
        return r;
    }
}
