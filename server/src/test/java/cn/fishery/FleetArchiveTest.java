package cn.fishery;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.mock.web.MockHttpSession;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class FleetArchiveTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    private static final String API="/api/v1/vessels";
    @BeforeEach void grant(){
        int id=20;
        for(String key:"create edit verify transfer delegate equipment export".split(" ")){
            db.update("insert into permission(id,code,name,parent_id) values(?,?,?,4)",id,"fleet:"+key,key);
            db.update("insert into role_permission(role_id,permission_id) values(1,?)",id++);
        }
    }

    @Test void filterPorts() throws Exception {
        var staff=login("staff");
        mvc.perform(get(API+"/ports").session(staff)).andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get(API+"?port=2").session(staff)).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(API+"?port=1&keyword=南海").session(staff)).andExpect(jsonPath("$.data.total").value(1));
    }

    private org.springframework.test.web.servlet.ResultActions postFleet(MockHttpSession session,String path,String body)throws Exception{
        var csrf=mvc.perform(get("/api/v1/csrf").session(session)).andReturn();
        var token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(API+path).session(session).header("X-CSRF-TOKEN",token).contentType("application/json").content(body));
    }
    private static final String FORM="""
        {"number":"  test-abc  ","name":"海星","type":"机动渔船","ownerId":"2","portId":"1","registryId":"2",
         "length":20.50,"tonnage":10,"power":18,"operation":"围网","ground":"湾区","zones":[],"version":0,"reason":"校正"}
        """;
    @Test void changeOwnerTransfersOpenTasksOnly()throws Exception{
        db.update("update account set enabled=true where id=4");
        db.update("insert into rectification(vessel_id,assignee_id,status) values(1,2,'WORKING'),(1,2,'CLOSED')");
        postFleet(login("staff"),"/1",FORM.replace("\"ownerId\":\"2\"","\"ownerId\":\"4\"")).andExpect(status().isOk());
        org.junit.jupiter.api.Assertions.assertEquals(1,db.queryForObject(
            "select count(*) from rectification where assignee_id=4 and status='WORKING' and version=1",Integer.class));
        org.junit.jupiter.api.Assertions.assertEquals(1,db.queryForObject(
            "select count(*) from rectification where assignee_id=2 and status='CLOSED' and version=0",Integer.class));
    }
    @Test void lifecycle()throws Exception{
        var staff=login("staff");
        postFleet(login("owner"),"",FORM).andExpect(status().isForbidden());
        postFleet(staff,"",FORM.replace("18,","0,")).andExpect(status().isBadRequest());
        var created=postFleet(staff,"",FORM).andExpect(status().isOk()).andReturn();
        String id=json.readTree(created.getResponse().getContentAsString()).at("/data/id").asText();
        postFleet(staff,"",FORM.replace("test-abc","TEST-ABC")).andExpect(status().isConflict());
        postFleet(staff,"/"+id,FORM.replace("海星","海星二号")).andExpect(status().isOk());
        postFleet(staff,"/"+id,FORM).andExpect(status().isConflict());
        postFleet(staff,"/"+id+"/actions","""
            {"version":1,"action":"VERIFY","reason":"核验资料"}
            """).andExpect(status().isOk());
        postFleet(staff,"/"+id+"/actions","""
            {"version":2,"action":"TRANSFER","portId":"2","reason":"转港"}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"/"+id).session(staff)).andExpect(status().isNotFound());
        mvc.perform(get(API+"/"+id).session(login("west"))).andExpect(jsonPath("$.data.number").value("TEST-ABC"))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        org.junit.jupiter.api.Assertions.assertEquals(4,db.queryForObject("select count(*) from vessel_history where vessel_id=?",Integer.class,id));
    }
    @Test void atSeaAndExport()throws Exception{
        var staff=login("staff");
        db.update("insert into voyage(id,vessel_id,port_id,state,voyage_no) values(31,1,1,'AT_SEA','SEA')");
        postFleet(staff,"/1/actions","""
            {"action":"CANCEL","version":0,"reason":"测试"}
            """).andExpect(status().isBadRequest());
        postFleet(staff,"/export","""
            {"port":"2"}
            """).andExpect(jsonPath("$.data").value("船号,船名,监管港,作业方式,总吨位,档案状态\r\n"));
    }

    @Test void equipmentProofAndExpiration()throws Exception{
        var staff=login("staff");
        String body="""
            {"shipVersion":0,"code":"R1","category":"救生","quantity":5,"available":4,"expires":"2025-01-01",
             "proof":{"name":"proof.txt","content":"YWJj"}}
            """;
        postFleet(staff,"/1/equipment",body).andExpect(status().isOk());
        postFleet(staff,"/1/equipment",body).andExpect(status().isConflict());
        postFleet(staff,"/1/equipment",body.replace(":4,",":6,")).andExpect(status().isBadRequest());
        var response=mvc.perform(get(API+"/1/dossier").session(staff)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.equipment[0].usable").value(0)).andReturn();
        String id=json.readTree(response.getResponse().getContentAsString()).at("/data/equipment/0/id").asText();
        String url=API+"/1/equipment/"+id+"/document";
        mvc.perform(get(url).session(login("owner"))).andExpect(jsonPath("$.data.content").value("YWJj"));
        mvc.perform(get(url).session(login("west"))).andExpect(status().isNotFound());
    }

    @Test void delegationIsScoped()throws Exception{
        var staff=login("staff");
        var west=login("west");
        String grant="""
            {"version":0,"userId":"3","end":"2099-01-01T00:00:00","reason":"代办"}
            """;
        postFleet(staff,"/1/delegates",grant).andExpect(status().isOk());
        postFleet(staff,"/1/delegates",grant).andExpect(status().isBadRequest());
        mvc.perform(get(API+"/1/dossier").session(west)).andExpect(jsonPath("$.data.manages").value(false));
        postFleet(west,"/1",FORM).andExpect(status().isForbidden());
        var id=db.queryForObject("select id from vessel_acl where vessel_id=1 and user_id=3",String.class);
        postFleet(staff,"/1/delegates","""
            {"version":0,"revokeId":"%s","reason":"收回"}
            """.formatted(id)).andExpect(status().isOk());
        mvc.perform(get(API+"/1").session(west)).andExpect(status().isNotFound());
    }

    @Test void unchangedArchiveAndLifecycle() throws Exception {
        var staff=login("staff");
        var created=postFleet(staff,"",FORM).andExpect(status().isOk()).andReturn();
        String id=json.readTree(created.getResponse().getContentAsString()).at("/data/id").asText();
        int version=0;
        for(String action:java.util.List.of("VERIFY","DISABLE","REOPEN","VERIFY","CANCEL")){
            postFleet(staff,"/"+id+"/actions","""
                {"version":%d,"action":"%s","reason":"档案状态测试"}
                """.formatted(version++,action)).andExpect(status().isOk());
            if(version==1)postFleet(staff,"/"+id,FORM.replace(":0,",":1,")).andExpect(status().isBadRequest());
        }
        mvc.perform(get(API+"/"+id+"/dossier").session(staff))
            .andExpect(jsonPath("$.data.ship.status").value("CANCELLED"))
            .andExpect(jsonPath("$.data.history.length()").value(6))
            .andExpect(jsonPath("$.data.verified").isNotEmpty());
        postFleet(staff,"/"+id,FORM.replace(":0,",":5,")).andExpect(status().isBadRequest());
    }

    @Test void publishedZonesAndHistoricalVoyage() throws Exception {
        var staff=login("staff");
        db.update("insert into fence(id,code,name,revision,kind,valid_from,valid_to) values(8,'Z','测试区',1,'WORK','2020-01-01',null)");
        var zoned=FORM.replace("[]","[8],\"distances\":{\"8\":5000}");
        postFleet(staff,"/1",zoned).andExpect(status().isOk());
        org.junit.jupiter.api.Assertions.assertEquals(5000,db.queryForObject("select max_distance_m from vessel_zone where vessel_id=1 and fence_id=8",Integer.class));
        db.update("update fence set valid_to='2021-01-01' where id=8");
        postFleet(staff,"",zoned.replace("test-abc","NEW-TEST")).andExpect(status().isBadRequest());
        db.update("insert into voyage(id,vessel_id,port_id,state,voyage_no) values(53,1,1,'CLOSED','OLD')");
        postFleet(staff,"/1/actions","""
            {"version":1,"action":"TRANSFER","portId":"2","reason":"变更监管港"}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"/1/dossier").session(login("west")))
            .andExpect(jsonPath("$.data.voyages.length()").value(0))
            .andExpect(jsonPath("$.data.zones[0][3]").value("失效"));
        Assertions.assertEquals(1,db.queryForObject("select port_id from voyage where id=53",Integer.class));
    }

    @Test void disabledOwnerCanBeRetainedOnly() throws Exception {
        var staff=login("staff");
        db.update("update account set enabled=false where id=2");
        postFleet(staff,"",FORM).andExpect(status().isBadRequest());
        postFleet(staff,"/1",FORM).andExpect(status().isOk());
        mvc.perform(get(API+"/1").session(staff)).andExpect(jsonPath("$.data.ownerId").value("2"));
    }

    @Test void dashboardTracksVerificationAndTransfer() throws Exception {
        db.update("insert into permission(id,code,name) values(15,'analytics:read','统计')");
        db.update("insert into role_permission(role_id,permission_id) values(1,15)");
        var staff=login("staff");
        var west=login("west");
        var result=postFleet(staff,"",FORM).andExpect(status().isOk()).andReturn();
        String id=json.readTree(result.getResponse().getContentAsString()).at("/data/id").asText();
        String url="/api/v1/dashboard?metric=FLEET";
        mvc.perform(get(url).session(staff)).andExpect(jsonPath("$.data.items[?(@.number=='TEST-ABC')]").isEmpty());
        postFleet(staff,"/"+id+"/actions","""
            {"version":0,"action":"VERIFY","reason":"核验"}
            """).andExpect(status().isOk());
        mvc.perform(get(url).session(staff)).andExpect(jsonPath("$.data.items[?(@.number=='TEST-ABC')]").isNotEmpty());
        postFleet(staff,"/"+id+"/actions","""
            {"version":1,"action":"TRANSFER","reason":"转港","portId":"2"}
            """).andExpect(status().isOk());
        mvc.perform(get(url).session(staff)).andExpect(jsonPath("$.data.items[?(@.number=='TEST-ABC')]").isEmpty());
        mvc.perform(get(url).session(west)).andExpect(jsonPath("$.data.items[?(@.number=='TEST-ABC')]").isNotEmpty());
    }
}
