package cn.fishery;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.mock.web.MockHttpSession;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class CrewTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;

    private static final String API="/api/v1";
    private MockHttpSession staff;
    private String path;
    private String id;
    private static final String FORM="""
        {"name":"测试船员","number":"ab12345678","docType":"海员证","phone":"13800001111","port":1}
        """;
    private static final String DOC="""
        {"kind":"COMPETENCY","issuer":"测试机构","serial":"TEST01","start":"2024-01-01","end":"2099-12-31",
         "proof":{"name":"proof.txt","content":"YWJj"},
         "scope":{"duty":"船长","grade":"二等","tonnage":100,"power":150,"operations":["围网","刺网"]}}
        """;

    @BeforeEach void setup()throws Exception{
        int p=40;
        for(String k:"read write assign certify export".split(" ")){
            db.update("insert into permission(id,code,name) values(?,?,?)",p,"crew:"+k,k);
            db.update("insert into role_permission(role_id,permission_id) values(1,?)",p++);
        }
        staff=login("staff");
        var result=send(staff,"/crew",FORM).andExpect(status().isOk()).andReturn();
        id=json.readTree(result.getResponse().getContentAsString()).path("data").asText();
        path="/crew/"+id;
    }
    private org.springframework.test.web.servlet.ResultActions send(MockHttpSession s,String url,String body)throws Exception{
        var csrf=mvc.perform(get(API+"/csrf").session(s)).andReturn();
        var token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(API+url).session(s).header("X-CSRF-TOKEN",token).contentType("application/json").content(body));
    }
    private void documents(String proof)throws Exception{
        send(staff,path+"/certificates",proof).andExpect(status().isOk());
        send(staff,path+"/certificates",DOC.replace("COMPETENCY","INSURANCE")).andExpect(status().isOk());
    }
    private String bind(String start,String end){
        return """
            {"crew":%s,"vessel":1,"duty":"船长","start":"%sT08:00:00","end":"%sT08:00:00"}
            """.formatted(id,start,end);
    }
    @Test void identityAndPorts() throws Exception{
        send(staff,"/crew",FORM.replace("ab123","AB123")).andExpect(status().isConflict());
        send(staff,"/crew/search","""
            {"number":"AB12345678"}
            """).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].number").value("****5678"));
        send(staff,"/crew/export","{}").andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("13800001111"))));
        var west=login("west");
        send(west,"/crew/search","{}").andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(API+path).session(west)).andExpect(status().isNotFound());
        send(staff,path+"/reveal","{}").andExpect(status().isForbidden());
        db.update("insert into permission(id,code,name) values(49,'crew:sensitive','专项')");
        db.update("insert into role_permission(role_id,permission_id) values(1,49)");
        send(staff,path+"/reveal","""
            {"reason":"校对资料"}
            """).andExpect(jsonPath("$.data.number").value("AB12345678"));
        Assertions.assertEquals(1,db.queryForObject("select count(*) from operation_log where action='CREW_REVEAL'",Integer.class));
    }
    @Test void mismatch()throws Exception{
        documents(DOC.replace("船长","大副").replace("二等","五等").replace("100,","10,").replace("150,","20,").replace("围网","钓具"));
        var res=send(staff,"/assignments",bind("2025-01-01","2025-01-02")).andExpect(status().isBadRequest()).andReturn();
        var message=json.readTree(res.getResponse().getContentAsString()).path("message").asText();
        for(String field:java.util.List.of("职务","等级","吨位","功率","作业方式"))Assertions.assertTrue(message.contains(field),message);
    }
    @Test void timeBoundaries()throws Exception{
        documents(DOC);
        send(staff,"/assignments",bind("2025-01-01","2025-01-02")).andExpect(status().isOk());
        send(staff,"/assignments",bind("2025-01-02","2025-01-03")).andExpect(status().isOk());
        send(staff,"/assignments",bind("2025-01-01","2025-01-05")).andExpect(status().isBadRequest());
        send(staff,"/assignments",bind("2025-01-01","2025-01-01")).andExpect(status().isBadRequest());
        mvc.perform(get(API+path).session(staff)).andExpect(jsonPath("$.data.jobs.length()").value(2));
    }
    @Test void closePreservesSnapshot()throws Exception{
        documents(DOC);
        send(staff,"/assignments",bind("2025-01-01","2099-01-01")).andExpect(status().isOk());
        var job=db.queryForObject("select id from assignment where crew_id=?",Long.class,id);
        db.update("insert into voyage_crew(voyage_id,crew_id,snapshot) values(42,?,'frozen')",id);
        send(staff,"/assignments/"+job+"/close","""
            {"end":"2025-01-02T09:00:00","reason":"轮换","version":0}
            """).andExpect(status().isOk());
        Assertions.assertEquals("frozen",db.queryForObject("select snapshot from voyage_crew where voyage_id=42",String.class));
        mvc.perform(get(API+path).session(staff)).andExpect(jsonPath("$.data.jobs[0].state").value("已下船"));
    }

    @Test void revokedReplacementAndFutureProof()throws Exception{
        documents(DOC);
        send(staff,path+"/certificates",DOC.replace("TEST01","NEXT").replace("2024-01-01","2088-01-01"))
            .andExpect(status().isOk());
        send(staff,"/assignments",bind("2025-02-01","2025-02-02")).andExpect(status().isOk());
        send(staff,path+"/certificates",DOC.replace("COMPETENCY","INSURANCE").replace("TEST01","NEW"))
            .andExpect(status().isOk());
        db.update("update certificate set status='REVOKED' where crew_id=? and serial_no='NEW'",id);
        send(staff,"/crew/search","{}").andExpect(jsonPath("$.data.items[0].insurance").isEmpty());
        send(staff,"/assignments",bind("2025-02-02","2025-02-03")).andExpect(status().isBadRequest());
    }

    @Test void transferAndEarlyClose()throws Exception{
        documents(DOC);
        send(staff,"/assignments",bind("2025-01-01","2099-01-01")).andExpect(status().isOk());
        db.update("update vessel set port_id=2 where id=1");
        var west=login("west");
        var job=db.queryForObject("select id from assignment where crew_id=?",Long.class,id);
        mvc.perform(get(API+path).session(west)).andExpect(jsonPath("$.data.member.registered").value(false));
        send(staff,"/assignments/"+job+"/close","{}").andExpect(status().isNotFound());
        send(west,"/assignments/"+job+"/close","""
            {"end":"2025-02-01T11:00:00","reason":"转港轮换","version":0}
            """).andExpect(status().isOk());
        mvc.perform(get(API+path).session(west)).andExpect(status().isNotFound());
    }
}
