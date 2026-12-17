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
class EmergencyTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired cn.fishery.modules.emergency.Incidents incidents;
    @Autowired cn.fishery.modules.emergency.WeatherMatch matcher;
    MockHttpSession staff,owner,west;
    String weather="/api/v1/emergency/weather",jobs="/api/v1/emergency/incidents";
    LocalDateTime now=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0);

    @BeforeEach void setup()throws Exception{
        db.update("insert into permission(id,code,name) values(100,'emergency:manage','监管')");
        db.update("insert into role_permission(role_id,permission_id) values(1,100)");
        staff=login("staff");owner=login("owner");west=login("west");
        for(int i=1;i<=2;i++){
            db.update("""
                insert into voyage(id,voyage_no,port_id,vessel_id,applicant_id,state,plan_start,plan_end,plan,departed_at)
                values(?,?,1,?,2,'AT_SEA',?,?,?,?)
                """,i,"A"+i,i,now.minusHours(1),now.plusDays(1),
                json.writeValueAsString(Map.of("zone",i==1?"北区":"雷州湾","contact","示范船东")),now.minusHours(1));
        }
        db.update("insert into track_point(voyage_id,lon,lat,sampled_at) values(1,110,20.5,?),(2,109,20,?)",now,now.minusMinutes(10));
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
    String publish(int revision)throws Exception{
        return weather+"/"+data(submit(weather,Map.of("source","TEST","port",1,"revision",revision,"severity",3,"kind","台风",
            "ground","雷州湾","shape",Map.of("type","Polygon","coordinates",new int[][][]{{{110,20},{111,20},{111,21},{110,21},{110,20}}}),
            "start",now.plusHours(1),"end",now.plusHours(4),"body","测试")),"");
    }
    int count(String table){return db.queryForObject("select count(*) from "+table,Integer.class);}
    @Test void targetedAndVersioned()throws Exception{
        String path=publish(1);
        mvc.perform(get(path).session(west)).andExpect(status().isNotFound());
        mvc.perform(get(weather).session(owner)).andExpect(status().isForbidden());
        var result=mvc.perform(get(path).session(staff)).andExpect(jsonPath("$.data.targets.length()").value(2))
            .andExpect(jsonPath("$.data.targets[1].reason").value("报备渔场命中 · 位置待核实"));
        String token=data(result,"/token");
        for(int i=0;i<2;i++)submit(path+"/send",Map.of("token",token)).andExpect(status().isOk());
        assertEquals(2,count("notice where user_id=2 and dedup like 'WEATHER:%'"));
        long id=db.queryForObject("select min(id) from notice where user_id=2",Long.class);
        String confirm="/api/v1/access/notices/"+id+"/confirm";
        postAs(staff,confirm,"x","{}").andExpect(status().isNotFound());
        postAs(owner,confirm,"x","{}").andExpect(status().isOk());
        assertEquals(1,count("notice where confirmed_at is not null"));
        String update=publish(2);
        submit(path+"/send",Map.of("token",token)).andExpect(status().isConflict());
        assertEquals(1,matcher.applicable(2,1,now,now.plusHours(2),"雷州湾").size());
        assertTrue(matcher.applicable(2,1,now,now.plusHours(1),"雷州湾").isEmpty());
        db.update("update voyage set state='CLOSED'");
        for(int i=0;i<2;i++)submit(update+"/release",Map.of()).andExpect(status().isOk());
        assertEquals(2,count("notice where dedup like 'WEATHER:CLEAR:%'"));
        assertTrue(matcher.applicable(2,1,now,now.plusHours(2),"雷州湾").isEmpty());
        submit(publish(3)+"/release",Map.of()).andExpect(status().isOk());
        assertEquals(2,count("notice where dedup like 'WEATHER:CLEAR:%'"));
    }
    @Test void staleAndRetry()throws Exception{
        String path=publish(1);
        String token=data(mvc.perform(get(path).session(staff)),"/token");
        db.update("update voyage set state='RETURNED' where id=1");
        submit(path+"/send",Map.of("token",token)).andExpect(status().isConflict());
        for(boolean enabled:List.of(false,true)){
            db.update("update account set enabled=? where id=2",enabled);
            token=data(mvc.perform(get(path).session(staff)),"/token");
            submit(path+"/send",Map.of("token",token)).andExpect(status().isOk());
        }
        assertEquals(1,count("notice where attempts=2 and status='SENT'"));
    }
    @Test void alertScopeAndDeadlines()throws Exception{
        db.update("insert into alert(id,voyage_id,status,kind,first_at) values(21,1,'OPEN','OFFLINE',?)",now);
        var form=new HashMap<String,Object>(Map.of("vessel",2,"location","北区","summary","测试","severity",2,"handler",1,"alert",21));
        submit(jobs,form).andExpect(status().isNotFound());
        form.put("vessel",1);
        form.put("handler",3);
        submit(jobs,form).andExpect(status().isBadRequest());
        form.put("handler",1);
        String path=jobs+"/"+data(submit(jobs,form),"");
        submit(jobs,form).andExpect(status().isConflict());
        assertEquals(30,db.queryForObject("select timestampdiff(minute,reported_at,deadline) from incident",Integer.class));
        db.update("insert into account_port(user_id,port_id) values(3,1)");
        postAs(west,path,"a",json.writeValueAsString(Map.of("version",0,"action","RESPOND","detail","非本人")))
            .andExpect(status().isConflict());
        db.update("update incident set reported_at=?,deadline=?",now.minusHours(1),now.minusMinutes(30));
        submit(path,Map.of("version",0,"action","RESPOND","detail","迟到响应")).andExpect(status().isOk());
        assertEquals(1,count("incident_step where action='ESCALATE'"));
        form.remove("alert");form.put("severity",1);
        submit(jobs,form).andExpect(status().isOk());
        assertEquals(1,count("incident where timestampdiff(minute,reported_at,deadline)=60"));
    }
    @Test void invalidAreaAndPlannedOverlap()throws Exception{
        submit(weather,Map.of("source","BAD","port",1,"revision",1,"severity",3,"kind","台风",
            "shape",Map.of("type","Polygon","coordinates",new int[][][]{{{110,20},{111,21},{111,20},{110,21},{110,20}}}),
            "start",now,"end",now.plusHours(1),"body","测试")).andExpect(status().isBadRequest());
        db.update("update voyage set state='APPROVED',departed_at=null where id=2");
        var path=publish(1);
        mvc.perform(get(path).session(staff)).andExpect(jsonPath("$.data.targets[1].group").value("PLAN"))
            .andExpect(jsonPath("$.data.recipients.length()").value(1));
    }
    @Test void polygonIntersectsDeclaredWorkZone()throws Exception{
        db.update("""
            insert into fence(id,code,name,revision,kind,geojson,valid_from) values(10,'W','湾区',1,'WORK',
            '{"type":"Polygon","coordinates":[[[110,20],[112,20],[112,21],[110,21],[110,20]]]}','2020-01-01')
            """);
        db.update("insert into vessel_zone(vessel_id,fence_id) values(2,10)");
        db.update("update voyage set plan=? where id=2",json.writeValueAsString(Map.of("zone","W V1 · 湾区")));
        var path=publish(1);
        mvc.perform(get(path).session(staff)).andExpect(jsonPath("$.data.targets.length()").value(2));
        assertEquals(1,matcher.applicable(2,1,now,now.plusHours(2),"W V1 · 湾区").size());
        assertTrue(matcher.applicable(2,1,now,now.plusHours(2),"其他渔场").isEmpty());
    }
    @Test void escalationAndArchive()throws Exception{
        String path=jobs+"/"+data(submit(jobs,Map.of("vessel",1,"location","海湾","summary","失去动力","severity",3,"handler",1)),"");
        var deadline=db.queryForObject("select deadline from incident",LocalDateTime.class);
        incidents.scanAt(deadline);
        assertEquals(0,count("incident_step where action='ESCALATE'"));
        for(int i=0;i<2;i++)incidents.scanAt(deadline.plusSeconds(1));
        assertEquals(1,count("incident_step where action='ESCALATE'"));
        assertEquals(1,count("notice where user_id=5 and dedup like 'INCIDENT:ESCALATE:%'"));
        mvc.perform(get(path).session(west)).andExpect(status().isNotFound());
        int version=0;
        for(String action:List.of("RESPOND","FINISH","ARCHIVE","CORRECT")){
            submit(path,Map.of("version",version++,"action",action,"detail","记录","result","已排除")).andExpect(status().isOk());
        }
        submit(path,Map.of("version",4,"action","RESPOND","detail","修改")).andExpect(status().isConflict());
        assertEquals(1,count("incident where status='ARCHIVED' and responded_at is not null"));
        mvc.perform(get(path).session(staff)).andExpect(jsonPath("$.data.length()").value(6));
    }
}
