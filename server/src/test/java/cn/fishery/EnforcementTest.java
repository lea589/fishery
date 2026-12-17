package cn.fishery;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.ResultActions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@Transactional
class EnforcementTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired cn.fishery.modules.compliance.VesselFacts facts;
    int fact(LocalDateTime at,String field){
        var ship=new cn.fishery.modules.compliance.VesselFacts.Ship(1,"演示船","机动渔船",java.math.BigDecimal.ONE,java.math.BigDecimal.ONE,"围网",0);
        return facts.collect(ship,at,null,1,null,"雷州湾").values().get(cn.fishery.modules.compliance.RuleEngine.Field.valueOf(field));
    }
    @Autowired cn.fishery.modules.enforcement.Rectifications jobs;
    MockHttpSession staff,owner,west;
    String base="/api/v1/enforcement",tasks=base+"/tasks",cases=base+"/violations";
    LocalDateTime now=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0);
    Map<String,String> proof=Map.of("name","材料.txt","content","YWJj");
    @BeforeEach void setup()throws Exception{
        int id=100;
        for(String code:List.of("enforcement:read","enforcement:manage","enforcement:submit","tracking:read","tracking:manage")){
            db.update("insert into permission(id,code,name) values(?,?,?)",id,code,code);
            if(id!=102)db.update("insert into role_permission(role_id,permission_id) values(1,?)",id);
            if(id==100||id==102)db.update("insert into role_permission(role_id,permission_id) values(2,?)",id);
            id++;
        }
        staff=login("staff");owner=login("owner");west=login("west");
        db.update("insert into penalty_kind(id,port_id,name,vessel_type,points,valid_from) values(1,1,'A','*',9,'2020-01-01'),(2,1,'B','*',3,'2020-01-01')");
        db.update("insert into doc_version(id,title,revision,status,valid_from,valid_to) values(1,'测试',1,'PUBLISHED','2020-01-01',null)");
        db.update("insert into chunk(id,doc_id,strategy,clause,content) values(1,1,'CLAUSE','教学','原文')");
    }
    ResultActions postAs(MockHttpSession actor,String url,String key,String body)throws Exception{
        var csrf=mvc.perform(get("/api/v1/csrf").session(actor)).andReturn();
        var token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(url).session(actor).header("X-CSRF-TOKEN",token).header("Idempotency-Key",key)
            .contentType("application/json").content(body));
    }


    ResultActions submit(String path,Object form)throws Exception{
        return postAs(staff,path,"test",json.writeValueAsString(form));
    }
    String data(ResultActions result,String path)throws Exception{
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).at("/data"+path).asText();
    }
    int count(String table){return db.queryForObject("select count(*) from "+table,Integer.class);}

    ResultActions owner(String path,Object body)throws Exception{return postAs(owner,path,"test",json.writeValueAsString(body));}
    Map<String,Object> form(int kind,LocalDateTime at){
        return Map.of("vessel",1,"kind",kind,"happened",at,"basis",1,"facts","演练","proof",proof);
    }
    @Test void scoreAndReversal()throws Exception{
        var old=now.minusYears(1);
        db.update("insert into voyage(id,vessel_id,port_id,state,voyage_no) values(1,1,1,'CLOSED','T09')");
        db.update("insert into alert(id,voyage_id,status,first_at,evidence) values(1,1,'OPEN',?,'{}')",old);
        String path="/api/v1/alerts/1/violations";
        submit(path,form(2,now)).andExpect(status().isBadRequest());
        owner(cases,form(1,old)).andExpect(status().isNotFound());
        submit(cases,form(1,old)).andExpect(status().isOk());
        db.update("update alert set status='CONFIRMED'");
        String id=data(submit(path,form(2,now)),"/id");
        assertEquals(id,data(submit(path,form(2,now)),"/id"));
        assertEquals(2,count("score_log"));
        assertEquals(12,fact(old,"points"));
        assertEquals(0,fact(now,"points"));
        assertEquals(1,count("notice where user_id=2 and dedup like 'ENFORCEMENT:LIMIT:%'"));
        assertEquals(12,db.queryForObject("select sum(delta) from score_log where period_year=?",Integer.class,old.getYear()));
        assertEquals(0,count("score_log where period_year="+now.getYear()));
        mvc.perform(get(cases+"/"+id).session(west)).andExpect(status().isNotFound());
        mvc.perform(get(base).session(staff)).andExpect(jsonPath("$.data.logs.length()").value(2));
        submit(cases+"/"+id+"/reverse",Map.of("reason","")).andExpect(status().isBadRequest());
        for(int i=0;i<2;i++)submit(cases+"/"+id+"/reverse",Map.of("reason","核实纠错")).andExpect(status().isOk());
        assertEquals(9,db.queryForObject("select sum(delta) from score_log where period_year=?",Integer.class,old.getYear()));
        assertEquals(1,count("score_log where reversal_id is not null"));
        assertEquals(9,fact(old,"points"));
    }
    @Test void typeAndFileChecks()throws Exception{
        var form=Map.of("port",1,"name","船型测试","points",6,"type","特殊船","start","2020-01-01");
        submit(base+"/kinds",form).andExpect(status().isOk());
        submit(base+"/kinds",form).andExpect(status().isBadRequest());
        long id=db.queryForObject("select max(id) from penalty_kind",Long.class);
        submit(cases,form((int)id,now)).andExpect(status().isBadRequest());
        submit(cases,form(1,now.plusDays(1))).andExpect(status().isBadRequest());
        var invalid=new HashMap<>(form(1,now));
        invalid.remove("proof");
        submit(cases,invalid).andExpect(status().isBadRequest());
        assertEquals(0,count("score_log"));
    }
    @Test void submissionsAndReview()throws Exception{
        var issue=Map.of("vessel",1,"assignee",2,"hazard","救生筏","requirement","送检","deadline",now.plusDays(1));
        String path=tasks+"/"+data(submit(tasks,issue),"");
        submit(tasks,issue).andExpect(status().isOk());
        assertEquals(2,fact(now.plusYears(1),"tasks"));
        jobs.scanAt(now.plusDays(2));jobs.scanAt(now.plusDays(2));
        assertEquals(2,count("notice where user_id=2 and dedup like 'ENFORCEMENT:LATE:%'"));
        owner(path,Map.of("version",0,"action","ACCEPT")).andExpect(status().isOk());
        owner(path,Map.of("version",0,"action","ACCEPT")).andExpect(status().isConflict());
        owner(path,Map.of("version",1,"action","SAVE","detail","草稿","proof",proof)).andExpect(status().isOk());
        var completed=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        long file=db.queryForObject("select file_id from rect_step where action='SAVE'",Long.class);
        mvc.perform(get(base+"/files/"+file).session(staff)).andExpect(status().isNotFound());
        mvc.perform(get(path).session(staff)).andExpect(jsonPath("$.data.length()").value(2));
        long draft=db.queryForObject("select id from rect_step where action='SAVE'",Long.class);
        owner(path,Map.of("version",2,"action","SUBMIT","detail","首次","completed",completed,"draft",draft)).andExpect(status().isOk());
        owner(path,Map.of("version",3,"action","CLOSE","detail","本人")).andExpect(status().isNotFound());
        submit(path,Map.of("version",3,"action","RETURN","detail","")).andExpect(status().isBadRequest());
        submit(path,Map.of("version",3,"action","RETURN","detail","补充")).andExpect(status().isOk());
        owner(path,Map.of("version",4,"action","SUBMIT","detail","再次","completed",completed,"draft",draft)).andExpect(status().isNotFound());
        owner(path,Map.of("version",4,"action","SUBMIT","detail","再次","completed",completed,"proof",proof)).andExpect(status().isOk());
        submit(path,Map.of("version",5,"action","CLOSE","detail","通过")).andExpect(status().isOk());
        mvc.perform(get(base+"/files/"+file).session(staff)).andExpect(status().isOk());
        assertEquals(1,fact(now,"tasks"));
        assertEquals(2,count("rect_step where action='SUBMIT'"));
        assertEquals(1,count("rectification where closed_at is null"));
        mvc.perform(get(path).session(west)).andExpect(status().isNotFound());
    }
}
