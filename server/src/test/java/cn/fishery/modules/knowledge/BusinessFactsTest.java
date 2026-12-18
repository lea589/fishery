package cn.fishery.modules.knowledge;

import java.security.Principal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.knowledge.BusinessQuery.Topic.*;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:facts;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
@Transactional
class BusinessFactsTest {
    @Autowired BusinessFacts facts;
    @Autowired JdbcTemplate db;
    final Principal staff=()->"staff",owner=()->"owner",west=()->"west";

    @BeforeEach void grant(){
        int n=180;
        for(String code:List.of("knowledge:chat","voyage:read","tracking:read","rule:read","rule:check",
            "enforcement:read","enforcement:manage","emergency:manage")){
            db.update("insert into permission(id,code,name) values(?,?,?)",n,code,code);
            db.update("insert into role_permission(role_id,permission_id) values(1,?)",n);
            if(n<183||code.equals("enforcement:read"))db.update("insert into role_permission(role_id,permission_id) values(2,?)",n);
            n++;
        }
    }
    BusinessQuery query(BusinessQuery.Topic... topics){return new BusinessQuery(1,List.of(topics),false,"");}

    @Test void switchAndResolve(){
        var choices=facts.choices(owner);
        assertEquals(3,choices.size());
        assertEquals(2,BusinessQuery.plan("粤湛渔02119的证照",1L,1L,choices).vessel());
        assertEquals(0,BusinessQuery.plan("粤阳渔02128的证照",null,1L,choices).vessel());
        assertTrue(BusinessQuery.plan("它上次为什么没通过",null,1L,choices).topics().contains(AUDIT));
        assertEquals(0,BusinessQuery.plan("换另一艘船",null,1L,choices).vessel());
        assertNull(BusinessQuery.plan("出航前检查哪些救生设备？",null,null,choices));
        assertThrows(ResponseStatusException.class,()->facts.read(west,query(PROFILE)));
        assertThrows(ResponseStatusException.class,()->facts.read(owner,query(CHECK)));
        assertThrows(ResponseStatusException.class,()->facts.read(owner,query(WEATHER)));
    }
    @Test void snapshotsFollowFrozenPortAndIgnoreTrials(){
        db.update("insert into voyage(id,vessel_id,port_id,voyage_no,state) values(41,1,2,'T41','CORRECTION')");
        String snapshot="""
            {"consistent":true,"snapshot":{"report":{"hits":[{"outcome":"HIT","rule":{"name":"配备",
            "clause":"模拟 V1 第一条","content":"原文甲","guidance":"补充"},"evidence":["少 2 件"]}]}}}
            """;
        db.update("insert into audit_run(id,voyage_id,stage,facts,decision,checked_at) values(7,41,'SUBMIT',?,'DENY',current_timestamp)",snapshot);
        db.update("insert into audit_run(id,voyage_id,stage,facts,decision,checked_at) values(8,41,'PRECHECK','{}','ALLOW',current_timestamp)");
        db.update("insert into voyage_event(voyage_id,action,reason) values(41,'RETURN','请补正 13800000000')");
        var hidden=facts.read(staff,query(AUDIT));
        assertFalse(hidden.toString().contains("原文甲"));
        assertTrue(facts.visible(staff,hidden));
        var result=facts.read(west,query(AUDIT));
        assertTrue(result.toString().contains("原文甲"));
        assertTrue(result.toString().contains("审核 #7"));
        assertTrue(result.toString().contains("模拟 V1"));
        assertTrue(result.toString().contains("人工退回：请补正 ***"));
        assertTrue(facts.visible(west,result));
        assertFalse(facts.visible(staff,result));
        assertTrue(facts.read(owner,query(VOYAGE)).toString().contains("T41"));
    }
    @Test void noWritesAndMinimalProjection(){
        db.update("insert into assignment(vessel_id,crew_id,duty,start_at) values(1,22,'船长','2020-01-01')");
        db.update("insert into equipment(vessel_id,category,quantity,available) values(1,'救生',3,2)");
        db.update("insert into equipment(vessel_id,category,quantity,available,expires_on) values(1,'消防',3,3,'2020-01-01')");
        db.update("insert into violation(id,vessel_id,kind,status) values(71,1,'测试','OPEN')");
        db.update("insert into score_log(violation_id,period_year,delta) values(71,?,4),(71,?,-4)",
            Knowledge.now().getYear(),Knowledge.now().getYear());
        var s=facts.read(staff,query(PROFILE,CREW,EQUIPMENT,CERTIFICATE,CHECK,PENALTY,TASK,WEATHER,TRACK));
        assertTrue(s.toString().contains("船长 · 1 人"));
        assertTrue(s.toString().contains("可用 2"));
        assertTrue(s.toString().contains("消防 · 数量 3 · 可用 0"));
        assertTrue(s.toString().contains("缺证"));
        assertTrue(s.toString().contains("含冲销） 0 分"));
        assertEquals(0,db.queryForObject("select count(*) from compliance_preview",Integer.class));
        assertEquals(0,db.queryForObject("select count(*) from audit_run",Integer.class));
        assertTrue(facts.visible(staff,s));
    }
    @Test void expiresAndRechecks(){
        db.update("insert into vessel_acl(vessel_id,user_id,start_at) values(1,3,'2020-01-01')");
        var snapshot=facts.read(west,query(EQUIPMENT));
        assertTrue(facts.visible(west,snapshot));
        db.update("update vessel_acl set end_at=current_timestamp where vessel_id=1");
        assertFalse(facts.visible(west,snapshot));
    }
    @Test void trackRequiresScopeAndPermission(){
        db.update("insert into voyage(id,vessel_id,port_id,voyage_no,state,departed_at) values(51,1,2,'T51','AT_SEA',current_timestamp)");
        db.update("insert into track_point(voyage_id,lon,lat,sampled_at) values(51,111.12342,22.12345,current_timestamp)");
        db.update("insert into alert(voyage_id,kind,status,last_at) values(51,'OFFLINE','OPEN',current_timestamp)");
        assertFalse(facts.read(staff,query(TRACK)).toString().contains("111.123"));
        var before=facts.read(owner,query(TRACK));
        assertTrue(before.toString().contains("111.123"));
        assertTrue(before.toString().contains("OFFLINE"));
        db.update("delete from role_permission where role_id=2 and permission_id=182");
        assertFalse(facts.visible(owner,before));
    }
}
