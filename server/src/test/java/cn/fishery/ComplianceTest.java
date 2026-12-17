package cn.fishery;

import cn.fishery.modules.compliance.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.ResultActions;
import static cn.fishery.modules.compliance.RuleEngine.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class ComplianceTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired ComplianceService service;
    MockHttpSession staff;
    static final String API="/api/v1/rules";
    LocalDateTime departure=LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1).atTime(9,0);
    @BeforeEach void setup()throws Exception{
        int i=80;
        for(String name:List.of("read","check","edit","publish")){
            db.update("insert into permission(id,code,name) values(?,?,?)",i,"rule:"+name,name);
            db.update("insert into role_permission(role_id,permission_id) values(1,?)",i++);
        }
        db.update("insert into doc_version(id,title,revision,status,valid_from,valid_to) values(1,'模拟',1,'PUBLISHED','2020-01-01',null)");
        db.update("insert into chunk(id,doc_id,strategy,clause,content) values(1,1,'CLAUSE','模拟条款','测试原文')");
        staff=login("staff");
    }
    ResultActions send(String path,String body)throws Exception{
        var csrf=mvc.perform(get("/api/v1/csrf").session(staff)).andReturn();
        String token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(API+path).session(staff).header("X-CSRF-TOKEN",token).contentType("application/json").content(body));
    }
    String draft(String code,String field,int threshold){
        return """
            {"code":"%s","name":"测试规则","decision":"DENY","priority":10,"guidance":"补齐资料","chunk":1,
            "start":"2021-01-01","conditions":{"types":[],"logic":"ANY","entry":"证照台账",
            "terms":[{"field":"%s","op":"LT","threshold":%d}]}}
            """.formatted(code,field,threshold);
    }
    String reason="""
        {"version":0,"reason":"测试"}
        """;
    long save(String input)throws Exception{
        send("/draft",input).andExpect(status().isOk());
        return db.queryForObject("select max(id) from rule_version",Long.class);
    }
    @Test void publishing()throws Exception{
        String a=draft("R-001","inspection",1);
        mvc.perform(get(API).session(login("owner"))).andExpect(status().isForbidden());
        send("/trial",a).andExpect(jsonPath("$.data[0].outcome").value("HIT")).andExpect(jsonPath("$.data[1].outcome").value("PASS"));
        send("/draft",a.replace("inspection","arbitrary")).andExpect(status().isBadRequest());
        send("/draft",a.replace("2021","2019")).andExpect(status().isBadRequest());
        send("/draft",a.replace("\"threshold\":1","\"threshold\":1.5")).andExpect(status().isBadRequest());
        long id=save(a);
        send("/"+id+"/publish",reason).andExpect(status().isOk());
        send("/"+id+"/publish",reason).andExpect(status().isConflict());
        long next=save(a);
        send("/"+next+"/publish",reason).andExpect(status().isBadRequest());
        send("/"+id+"/disable",reason.replace("0","1")).andExpect(status().isOk());
        send("/"+next+"/publish",reason).andExpect(status().isOk());
        long invalid=save(draft("R-099","crew",0));
        send("/"+invalid+"/publish",reason).andExpect(status().isBadRequest());
        assertEquals("DISABLED",db.queryForObject("select status from rule_version where id=?",String.class,id));
    }
    @Test void t04()throws Exception{
        var first=save(draft("R-001","inspection",1));
        var second=save(draft("R-003","crew",5).replace("DENY","LIMIT"));
        for(long id:List.of(first,second))send("/"+id+"/publish",reason).andExpect(status().isOk());
        db.update("insert into declaration(id,voyage_id,revision) values(1,11,3)");
        db.update("insert into certificate(vessel_id,kind,status,revision,verified_at,valid_from,expires_on) values(1,'INSPECTION','VERIFIED',1,current_timestamp,?,?)",
            departure.minusYears(1).toLocalDate(),departure.minusDays(1).toLocalDate());
        String body=json.writeValueAsString(Map.of("vessel",1,"departure",departure));
        for(String expected:List.of("DENY","LIMIT","ALLOW")){
            send("/preview",body).andExpect(status().isOk()).andExpect(jsonPath("$.data.snapshot.report.decision").value(expected));
            if(expected.equals("DENY"))db.update("update certificate set expires_on=? where vessel_id=1",departure.toLocalDate());
            if(expected.equals("LIMIT"))for(int i=1;i<=5;i++)
                db.update("insert into assignment(crew_id,vessel_id,duty,start_at) values(?,1,'普通船员',?)",i,departure);
        }
        mvc.perform(get(API+"/history/1").session(staff)).andExpect(jsonPath("$.data[2].snapshot.report.hits[0].outcome").value("HIT"))
            .andExpect(jsonPath("$.data[2].snapshot.report.hits[1].outcome").value("HIT"));
        mvc.perform(get(API+"/history/1").session(login("west"))).andExpect(status().isNotFound());
        var result=service.record(11,1L,"SUBMIT","船",1,departure,new Facts("机动渔船",Map.of(Field.inspection,0,Field.crew,4),List.of()));
        assertEquals("DENY",result.snapshot().report().decision());
        assertEquals(2,db.queryForObject("select count(*) from audit_hit where audit_id=? and outcome='HIT'",Integer.class,result.id()));
        assertEquals("ERROR",service.record(11,1L,"SUBMIT","船",1,departure,new Facts("机动渔船",Map.of(Field.crew,4),List.of())).snapshot().report().decision());
    }
    @Test void nestedConditionsAndNoShortCircuit()throws Exception{
        var both=draft("R-100","crew",5).replace("ANY","ALL")
            .replace("}]","},{\"field\":\"captain\",\"op\":\"LT\",\"threshold\":1}]");
        var id=save(both);
        send("/"+id+"/publish",reason).andExpect(status().isOk());
        var pass=service.record(1,null,"PRECHECK","船",1,departure,new Facts("机动渔船",Map.of(Field.crew,4,Field.captain,1),List.of()));
        assertEquals("ALLOW",pass.snapshot().report().decision());
        var missing=service.record(1,null,"PRECHECK","船",1,departure,new Facts("机动渔船",Map.of(Field.crew,5),List.of()));
        assertEquals("ERROR",missing.snapshot().report().decision());
        assertEquals(2,missing.snapshot().report().hits().get(0).evidence().size());
    }
    @Test void emptySetBlocks(){
        assertEquals("ERROR",run(List.of(),null).decision());
    }
}
