package cn.fishery;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.mock.web.MockHttpSession;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class LicenseTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;

    private static final String API="/api/v1/certificates";
    private MockHttpSession staff;
    private org.springframework.test.web.servlet.ResultActions send(MockHttpSession s,String url,String body)throws Exception{
        var csrf=mvc.perform(get("/api/v1/csrf").session(s)).andReturn();
        var token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post(API+url).session(s).header("X-CSRF-TOKEN",token).contentType("application/json").content(body));
    }

    @Autowired cn.fishery.modules.license.LicenseReminders reminders;
    java.time.LocalDate today=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
    @BeforeEach void setup()throws Exception{
        int i=70;
        for(String op:java.util.List.of("read","write","verify","file")){
            db.update("insert into permission(id,code,name) values(?,?,?)",i,"license:"+op,op);
            db.update("insert into role_permission(role_id,permission_id) values(1,?)",i++);
        }
        staff=login("staff");
    }
    String form(int revision,int days){
        return """
            {"subject":1,"type":"V","kind":"INSPECTION","serial":"TEST","issuer":"机构","latest":%d,
             "start":"%s","end":"%s","proof":{"name":"file.txt","content":"YWJj"}}
            """.formatted(revision,today.minusYears(1),today.plusDays(days));
    }
    long latest(){return db.queryForObject("select max(id) from certificate where vessel_id=1",Long.class);}
    String reason="""
        {"reason":"核对原件"}
        """;
    @Test void thresholdsAndDedup()throws Exception{
        send(staff,"",form(0,31)).andExpect(status().isOk());
        send(staff,"/"+latest()+"/verify",reason).andExpect(status().isOk());
        int[] days={31,30,8,7,0,-1};
        String[] levels={"正常","临期","临期","紧急","紧急","过期"};
        int[] expected={0,1,1,2,2,3};
        for(int i=0;i<days.length;i++){
            db.update("update certificate set expires_on=? where id=?",today.plusDays(days[i]),latest());
            reminders.refresh("V",1);
            reminders.refresh("V",1);
            mvc.perform(get(API).param("subject","V1").param("kind","INSPECTION").session(staff))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].level").value(levels[i]));
            Assertions.assertEquals(expected[i],db.queryForObject("select count(*) from notice where dedup like 'LICENSE:%'",Integer.class));
        }
    }
    @Test void withdrawnRenewalDoesNotReplaceCurrent()throws Exception{
        send(staff,"",form(0,5)).andExpect(status().isOk());
        long old=latest();
        send(staff,"/"+old+"/verify",reason).andExpect(status().isOk());
        send(staff,"",form(1,90).replace(today.minusYears(1).toString(),today.plusDays(1).toString())).andExpect(status().isOk());
        send(staff,"/"+latest()+"/verify",reason).andExpect(status().isOk());
        send(staff,"/"+latest()+"/revoke",reason).andExpect(status().isOk());
        db.update("update certificate set valid_from=? where id=?",today,latest());
        reminders.daily();
        reminders.daily();
        Assertions.assertEquals("WITHDRAWN",db.queryForObject("select status from certificate where id=?",String.class,latest()));
        Assertions.assertEquals("VERIFIED",db.queryForObject("select status from certificate where id=?",String.class,old));
        Assertions.assertEquals(1,db.queryForObject("select count(*) from notice where status='SENT' and dedup like 'LICENSE:V1:%'",Integer.class));
    }
    @Test void portOverrideAppliesToLedger()throws Exception{
        change(login("admin"),"settings","""
            {"key":"certificate.remind_days","scope":"PORT:ZJ","revision":0,"value":45,"reason":"延长提前量"}
            """).andExpect(status().isOk());
        send(staff,"",form(0,40)).andExpect(status().isOk());
        send(staff,"/"+latest()+"/verify",reason).andExpect(status().isOk());
        mvc.perform(get(API).param("subject","V1").param("kind","INSPECTION").session(staff))
            .andExpect(jsonPath("$.data.items[0].level").value("临期"));
    }
    @RepeatedTest(10) void replacement()throws Exception{
        send(staff,"",form(0,5)).andExpect(status().isOk());
        long old=latest();
        send(staff,"/"+old+"/verify",reason).andExpect(status().isOk());
        send(staff,"",form(0,30)).andExpect(status().isConflict());
        send(staff,"",form(1,60)).andExpect(status().isOk());
        send(staff,"/"+latest()+"/verify",reason).andExpect(status().isOk());
        Assertions.assertEquals("ARCHIVED",db.queryForObject("select status from certificate where id=?",String.class,old));
        Assertions.assertEquals(1,db.queryForObject("select count(*) from notice where status='CLOSED' and dedup like 'LICENSE:%'",Integer.class));
        send(staff,"/"+latest()+"/revoke",reason).andExpect(status().isOk());
        send(login("west"),"/"+old+"/file","{}").andExpect(status().isNotFound());
        mvc.perform(get(API).session(login("owner"))).andExpect(status().isForbidden());
    }
}
