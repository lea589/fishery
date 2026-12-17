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
class TrackingTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired cn.fishery.modules.tracking.TrackingEngine engine;
    MockHttpSession staff;
    LocalDateTime start=LocalDateTime.now(ZoneId.of("Asia/Shanghai")).minusHours(1).withNano(0);
    String api="/api/v1/tracking";
    @BeforeEach void setup()throws Exception{
        int id=100;
        for(String op:List.of("read","manage","publish")){
            db.update("insert into permission(id,code,name) values(?,?,?)",id,"tracking:"+op,op);
            db.update("insert into role_permission(role_id,permission_id) values(1,?)",id++);
        }
        db.update("insert into voyage(id,voyage_no,vessel_id,port_id,state,departed_at) values(1,'TEST',1,1,'AT_SEA',?)",start);
        staff=login("staff");
        postAs(staff,api+"/1/device","bind","{}").andExpect(status().isOk());
    }
    ResultActions postAs(MockHttpSession actor,String url,String key,String body)throws Exception{
        var csrf=mvc.perform(get("/api/v1/csrf").session(actor)).andReturn();
        var token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(url).session(actor).header("X-CSRF-TOKEN",token).header("Idempotency-Key",key)
            .contentType("application/json").content(body));
    }

    ResultActions send(int i,double lon,LocalDateTime at)throws Exception{
        var point=Map.of("msgNo","n"+i,"deviceNo","SIM-1","lon",lon,"lat",20.5,"sampledAt",at.atOffset(ZoneOffset.ofHours(8)));
        return postAs(staff,"/api/v1/positions/batch","p"+i,json.writeValueAsString(Map.of("source","SIM","points",List.of(point))));
    }
    int count(String condition){return db.queryForObject("select count(*) from alert where "+condition,Integer.class);}
    @Test void boundaryAndHandling()throws Exception{
        String fence="""
            {"code":"A","kind":"BAN","name":"禁区","start":"2020-01-01T00:00:00","shape":{"type":"Polygon",
            "coordinates":[[[110,20],[111,20],[111,21],[110,21],[110,20]]]}}
            """;
        postAs(staff,api+"/fences","bad",fence.replace("[111,20],[111,21]","[111,21],[111,20]")).andExpect(status().isBadRequest());
        postAs(staff,api+"/fences","add",fence).andExpect(status().isOk());
        int n=0;
        for(double x:new double[]{109,110,110.5,112,110.5}){
            send(++n,x,start.plusSeconds(n)).andExpect(jsonPath("$.data.accepted").value(1));
            assertEquals(n==1?0:n==5?2:1,count("kind='BAN'"));
        }
        send(5,110.5,start.plusSeconds(5)).andExpect(jsonPath("$.data.duplicates").value(1));
        assertEquals(1,count("occurrences=2 and recovered_at is not null"));
        var path=api+"/1/alerts/"+db.queryForObject("select max(id) from alert",Long.class);
        postAs(staff,path,"claim",json.writeValueAsString(Map.of("action","CLAIM"))).andExpect(status().isOk());
        postAs(staff,path,"again",json.writeValueAsString(Map.of("action","CLAIM"))).andExpect(status().isConflict());
        mvc.perform(get(api+"/1").session(login("west"))).andExpect(status().isNotFound());
        mvc.perform(get(api+"/1").session(staff)).andExpect(jsonPath("$.data.points.length()").value(5));
        assertEquals(2,count("1=1"));
    }
    @Test void accessAndVersions()throws Exception{
        db.update("insert into role_permission(role_id,permission_id) values(2,100)");
        var owner=login("owner");
        mvc.perform(get(api+"/1").session(owner)).andExpect(status().isOk());
        postAs(owner,api+"/1/device","owner","{}").andExpect(status().isForbidden());
        postAs(login("west"),api+"/1/device","west","{}").andExpect(status().isForbidden());
        String form="""
            {"code":"YJ","name":"围栏","kind":"PORT","start":"2025-01-01T00:00:00",
            "shape":{"type":"Polygon","coordinates":[[[110,20],[111,20],[111,21],[110,20]]]}}
            """;
        postAs(staff,api+"/fences","port",form).andExpect(status().isForbidden());
        String local=form.replace("YJ","ZJ");
        postAs(staff,api+"/fences","v1",local).andExpect(status().isOk());
        postAs(staff,api+"/fences","duplicate",local).andExpect(status().isConflict());
        postAs(staff,api+"/fences","v2",local.replace("2025","2026")).andExpect(status().isOk());
        assertEquals(1,db.queryForObject("select count(*) from fence where valid_to is null and revision=2",Integer.class));
    }
    @Test void workAndCoast()throws Exception{
        db.update("""
            insert into fence(id,code,name,kind,revision,valid_from,geojson) values
            (20,'W','作业区','WORK',1,'2020-01-01','{"type":"Polygon","coordinates":[[[110,20],[111,20],[111,21],[110,21],[110,20]]]}'),
            (21,'C','海岸线','COAST',1,'2020-01-01','{"type":"LineString","coordinates":[[110,20],[110,21]]}')
            """);
        db.update("insert into vessel_zone(vessel_id,fence_id,max_distance_m) values(1,20,1000)");
        send(1,110,start).andExpect(jsonPath("$.data.accepted").value(1));
        assertEquals(0,count("1=1"));
        send(2,109.98,start.plusSeconds(1)).andExpect(jsonPath("$.data.accepted").value(1));
        assertEquals(1,count("kind='BOUNDARY'"));
        assertEquals(1,count("kind='DISTANCE'"));
        send(3,110.001,start.plusSeconds(2)).andExpect(jsonPath("$.data.accepted").value(1));
        assertEquals(2,count("recovered_at is not null"));
        db.update("update voyage set state='CLOSED' where id=1");
        send(4,109,start.plusSeconds(3)).andExpect(jsonPath("$.data.rejected").value(1));
        assertEquals(2,count("1=1"));
    }
    @Test void mapRequiresTrackingAccess()throws Exception{
        mvc.perform(get(api+"/amap").session(login("owner"))).andExpect(status().isForbidden());
        mvc.perform(get(api+"/amap").session(staff)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.key").isString()).andExpect(jsonPath("$.data.secret").doesNotExist());
        mvc.perform(get(api+"/amap/v3/log/init").session(login("owner"))).andExpect(status().isForbidden());
    }
    @Test void signal()throws Exception{
        var t=engine.lock(1);
        engine.checkOffline(t,start.plusSeconds(300));
        assertEquals(0,count("1=1"));
        engine.checkOffline(t,start.plusSeconds(330));
        engine.checkOffline(t,start.plusSeconds(360));
        send(1,109,start.plusSeconds(20)).andExpect(jsonPath("$.data.accepted").value(1));
        send(2,110,start.plusSeconds(10)).andExpect(jsonPath("$.data.accepted").value(1));
        assertEquals(1,count("recovered_at is null and occurrences=2"));
        send(3,110,LocalDateTime.now(ZoneId.of("Asia/Shanghai")).minusSeconds(1)).andExpect(jsonPath("$.data.accepted").value(1));
        assertEquals(1,count("recovered_at is not null and status='OPEN'"));
        send(4,181,start).andExpect(jsonPath("$.data.rejected").value(1));
        send(5,110,start.plusDays(1)).andExpect(jsonPath("$.data.rejected").value(1));
        assertEquals(2,db.queryForObject("select count(*) from point_error",Integer.class));
    }
}
