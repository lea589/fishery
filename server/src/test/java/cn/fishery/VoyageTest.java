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
class VoyageTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    MockHttpSession owner,staff;
    String api="/api/v1/voyages",path;
    String plan;
    String time(int hours){return OffsetDateTime.now(ZoneOffset.ofHours(8)).plusHours(hours).withNano(0).toString();}
    @BeforeEach void setup()throws Exception{
        int i=90;
        for(String op:List.of("read","apply","approve","close","rule")){
            db.update("insert into permission(id,code,name) values(?,?,?)",i,op.equals("rule")?"rule:read":"voyage:"+op,op);
            if(!op.equals("apply"))db.update("insert into role_permission(role_id,permission_id) values(1,?)",i);
            if(i<92)db.update("insert into role_permission(role_id,permission_id) values(2,?)",i);
            i++;
        }
        db.update("insert into doc_version(id,title,revision,status,valid_from,valid_to) values(1,'测试',1,'PUBLISHED','2020-01-01',null)");
        db.update("insert into chunk(id,doc_id,strategy,clause,content) values(1,1,'CLAUSE','教学','原文')");
        db.update("""
            insert into rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
            values('R-002','捕捞许可',1,1,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"fishing","op":"LT","threshold":1}],"entry":"证照台账"}','换证',1,'PUBLISHED','2020-01-01')
            """);
        db.update("insert into certificate(vessel_id,kind,revision,status,verified_at,valid_from,expires_on) values(1,'FISHING',1,'VERIFIED',current_timestamp,'2020-01-01','2099-01-01')");
        for(int n=1;n<=2;n++){
            db.update("insert into crew(id,name) values(?,'测试船员')",n);
            db.update("insert into assignment(crew_id,vessel_id,duty,start_at) values(?,1,'船长','2020-01-01')",n);
        }
        staff=login("staff");owner=login("owner");
        plan=json.writeValueAsString(Map.of("vesselId",1,"departPort",1,"returnPort",1,"start",time(1),"end",time(4),
            "zone","雷州湾","operation","围网","crew",List.of(1),"contact","教学联系人"));
        var created=postAs(owner,api,"create",plan).andExpect(status().isOk()).andReturn();
        path=api+"/"+json.readTree(created.getResponse().getContentAsString()).at("/data/id").asText();
    }
    ResultActions postAs(MockHttpSession actor,String url,String key,String body)throws Exception{
        var csrf=mvc.perform(get("/api/v1/csrf").session(actor)).andReturn();
        var token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(url).session(actor).header("X-CSRF-TOKEN",token).header("Idempotency-Key",key)
            .contentType("application/json").content(body));
    }
    ResultActions act(MockHttpSession actor,String op,int version,String reason)throws Exception{
        var body=Map.of("action",op,"version",version,"actualTime",time(0),"actualPort",1,"reason",reason);
        return postAs(actor,path+"/actions",UUID.randomUUID().toString(),json.writeValueAsString(body));
    }
    void submit(int version,String expected)throws Exception{
        postAs(owner,path+"/submit","sub"+version,"{\"version\":"+version+"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.data.state").value(expected));
    }
    @Test void scopeReplayAndConflict()throws Exception{
        postAs(owner,api,"create",plan).andExpect(status().isOk());
        postAs(owner,api,"create",plan.replace("教学","新")).andExpect(status().isConflict());
        postAs(owner,api,"other",plan).andExpect(status().isConflict());
        mvc.perform(get(path).session(login("west"))).andExpect(status().isNotFound());
        mvc.perform(get(api).session(owner)).andExpect(jsonPath("$.data.total").value(1));
        submit(0,"PENDING");submit(0,"PENDING");
        db.update("insert into account_port(user_id,port_id) values(2,1)");
        db.update("insert into role_permission(role_id,permission_id) values(2,92)");
        act(owner,"APPROVE",1,"").andExpect(status().isForbidden());
        act(staff,"RETURN",1,"").andExpect(status().isBadRequest());
        act(owner,"WITHDRAW",1,"修订").andExpect(status().isOk());
        submit(2,"PENDING");
        assertEquals(2,db.queryForObject("select count(*) from declaration",Integer.class));
    }
    @Test void warningDuringVoyageBlocksDepartureEvenBeforeNotification()throws Exception{
        db.update("""
            insert into rule_version(code,name,revision,priority,decision,conditions,guidance,chunk_id,status,valid_from)
            values('R-008','橙色预警',1,80,'DENY','{"types":[],"logic":"ANY","terms":[{"field":"weather","op":"GE","threshold":3}],"entry":"气象事件"}','核对预警',1,'PUBLISHED','2020-01-01')
            """);
        submit(0,"PENDING");
        act(staff,"APPROVE",1,"").andExpect(status().isOk());
        var start=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusHours(2);
        db.update("""
            insert into weather(id,source_no,revision,kind,severity,start_at,end_at,area,body)
            values(27,'1:STORM',1,'台风',3,?,?,'{"ground":"雷州湾"}','教学演练')
            """,start,start.plusHours(1));
        db.update("insert into weather_scope(weather_id,port_id,issuer_id) values(27,1,1)");
        act(staff,"DEPART",2,"").andExpect(jsonPath("$.data.state").value("CORRECTION"))
            .andExpect(jsonPath("$.data.audit.decision").value("DENY"));
        assertEquals(0,db.queryForObject("select count(*) from voyage_crew",Integer.class));
    }
    @Test void approvalGuardAndRevocation()throws Exception{
        submit(0,"PENDING");
        act(staff,"APPROVE",1,"").andExpect(status().isOk());
        act(staff,"APPROVE",1,"").andExpect(status().isConflict());
        db.update("update certificate set status='REVOKED' where vessel_id=1");
        act(staff,"DEPART",2,"").andExpect(jsonPath("$.data.state").value("CORRECTION"))
            .andExpect(jsonPath("$.data.audit.decision").value("DENY"));
        act(owner,"REQUEST_REVIEW",3,"复核").andExpect(status().isForbidden());
        assertEquals(0,db.queryForObject("select count(*) from voyage_crew",Integer.class));
    }
    @Test void reviewRequiresNewCalculation()throws Exception{
        db.update("update rule_version set decision='LIMIT'");
        db.update("update certificate set status='REVOKED'");
        submit(0,"CORRECTION");
        act(owner,"REQUEST_REVIEW",1,"复核").andExpect(status().isOk());
        act(staff,"RECHECK",2,"资料未变").andExpect(jsonPath("$.data.state").value("CORRECTION"));
        act(owner,"REQUEST_REVIEW",3,"更新").andExpect(status().isOk());
        db.update("update certificate set status='VERIFIED'");
        act(staff,"RECHECK",4,"已补齐").andExpect(jsonPath("$.data.state").value("PENDING"));
    }
    @Test void changedDutyInvalidatesApplication()throws Exception{
        submit(0,"PENDING");
        db.update("update assignment set duty='普通船员' where crew_id=1");
        act(staff,"APPROVE",1,"").andExpect(jsonPath("$.data.state").value("CORRECTION"))
            .andExpect(jsonPath("$.data.audit.decision").value("LIMIT"));
    }
    @Test void submittedAndActualTimes()throws Exception{
        act(owner,"PRECHECK",0,"").andExpect(status().isOk());
        var response=mvc.perform(get(path).session(owner)).andReturn().getResponse();
        var data=json.readTree(response.getContentAsString()).at("/data");
        var planned=OffsetDateTime.parse(data.at("/trip/plan/start").asText());
        var checked=LocalDateTime.parse(data.at("/audits/0/facts/snapshot/departure").asText());
        assertEquals(planned.withOffsetSameInstant(ZoneOffset.ofHours(8)).toLocalDateTime(),checked);
        assertEquals(1,data.at("/audits/0/facts/snapshot/facts/values/crew").asInt());
        assertEquals(1,data.at("/audits/0/facts/manifest/members").size());
    }
    @Test void verifiedPortTrackAndRelease()throws Exception{
        submit(0,"PENDING");
        act(staff,"APPROVE",1,"").andExpect(status().isOk());
        act(staff,"DEPART",2,"").andExpect(status().isOk());
        act(owner,"ARRIVE",3,"").andExpect(status().isOk());
        db.update("""
            insert into fence(id,code,kind,revision,valid_from,geojson) values(9,'ZJ','PORT',1,'2020-01-01',
            '{"type":"Polygon","coordinates":[[[109,20],[111,20],[111,22],[109,22],[109,20]]]}')
            """);
        db.update("insert into track_point(voyage_id,sampled_at,lon,lat) select id,arrived_at,110,21 from voyage");
        act(staff,"CLOSE",4,"").andExpect(jsonPath("$.data.state").value("CLOSED"));
        postAs(owner,api,"next",plan).andExpect(status().isOk());
        act(staff,"CLOSE",5,"").andExpect(status().isForbidden());
    }
    @Test void draftAndCancellationGuards()throws Exception{
        act(owner,"CANCEL",0,"").andExpect(status().isBadRequest());
        act(owner,"CANCEL",0,"取消计划").andExpect(jsonPath("$.data.state").value("CANCELLED"));
        postAs(owner,path+"/submit","after","{\"version\":1}").andExpect(status().isForbidden());
        postAs(owner,api,"bad-time",json.writeValueAsString(((com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(plan)).put("end",time(-1)))).andExpect(status().isBadRequest());
    }
    @Test void closePreservesAlertAndRoster()throws Exception{
        submit(0,"PENDING");
        act(staff,"APPROVE",1,"").andExpect(status().isOk());
        act(staff,"DEPART",2,"").andExpect(jsonPath("$.data.state").value("AT_SEA"));
        assertEquals(1,db.queryForObject("select count(*) from voyage_crew",Integer.class));
        db.update("delete from assignment");
        db.update("insert into alert(id,voyage_id,status) select 8,id,'OPEN' from voyage");
        act(owner,"ARRIVE",3,"").andExpect(status().isOk());
        act(staff,"REJECT_ARRIVAL",4,"核实").andExpect(status().isOk());
        act(owner,"ARRIVE",5,"").andExpect(status().isOk());
        act(staff,"CLOSE",6,"").andExpect(status().isBadRequest());
        act(staff,"CLOSE",6,"已人工核对").andExpect(jsonPath("$.data.state").value("CLOSED"));
        mvc.perform(get(path).session(owner)).andExpect(jsonPath("$.data.arrival.alerts").value(1))
            .andExpect(jsonPath("$.data.members[0].id").value(1)).andExpect(jsonPath("$.data.actions").isEmpty());
    }
}
