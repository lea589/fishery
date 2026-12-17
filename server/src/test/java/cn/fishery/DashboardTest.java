package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class DashboardTest extends ApiTestSupport {

    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.JdbcTemplate db;
    private static final String URL="/api/v1/dashboard?start=2025-01-01&end=2025-01-31";
    @org.junit.jupiter.api.BeforeEach void setup(){
        db.update("insert into permission(id,code,name) values(15,'analytics:read','统计')");
        db.update("insert into role_permission(role_id,permission_id) values(1,15)");
        db.update("insert into vessel_history(vessel_id,port_id,status,effective_at) values(1,1,'ACTIVE','2024-01-01'),(1,2,'INACTIVE','2025-02-01')");
        db.update("insert into voyage(id,vessel_id,port_id,voyage_no) values(1,1,1,'A'),(2,1,1,'B'),(3,1,1,'C'),(4,1,2,'D')");
    }

    @Test void firstSubmitBeforeDateFilter() throws Exception {
        db.update("""
            insert into audit_run(id,voyage_id,checked_at,stage,decision) values(1,1,'2025-01-01','PRECHECK','DENY'),(2,1,'2025-01-01','SUBMIT','ERROR'),
            (3,1,'2025-01-01','SUBMIT','ALLOW'),(4,2,'2025-01-02','SUBMIT','DENY'),(5,2,'2025-01-03','SUBMIT','ALLOW'),
            (6,3,'2024-12-31','SUBMIT','DENY'),(7,3,'2025-01-02','SUBMIT','ALLOW'),(8,4,'2025-01-01','SUBMIT','ALLOW')
            """);
        var staff=login("staff");
        mvc.perform(get(URL).session(staff)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.counts.PASS.total").value(2)).andExpect(jsonPath("$.data.counts.PASS.passed").value(1))
            .andExpect(jsonPath("$.data.months[0].passed").value(1)).andExpect(jsonPath("$.data.counts.FLEET.total").value(1));
        mvc.perform(get(URL+"&metric=PASS").session(staff)).andExpect(jsonPath("$.data.total").value(2))
            .andExpect(jsonPath("$.data.items[0].result").value("禁止"));
        mvc.perform(get(URL+"&port=2").session(staff)).andExpect(jsonPath("$.data.counts.PASS.total").value(0));
        mvc.perform(get(URL).session(login("owner"))).andExpect(status().isForbidden());
    }

    @Test void events() throws Exception {
        db.update("insert into alert(id,voyage_id,kind,first_at) values(1,1,'OFFLINE','2025-01-01'),(2,1,'BOUNDARY','2025-01-02'),(3,1,'OFFLINE','2025-02-01')");
        db.update("""
            insert into incident(id,vessel_id,alert_id,reported_at,deadline,responded_at) values(1,1,1,'2025-01-01','2025-01-02','2025-01-02'),
            (2,1,null,'2025-01-02','2025-01-03',null),(3,1,null,'2025-01-31','2025-02-01',null)
            """);
        db.update("""
            insert into violation(id,vessel_id,voyage_id,alert_id,kind,happened_at,status) values(1,1,1,null,'A','2025-01-01 12:00','OPEN'),(2,1,1,null,'B','2025-01-01 09:00','OPEN'),
            (3,1,1,null,'C','2025-01-01 10:00','REVOKED')
            """);
        mvc.perform(get(URL).session(login("staff"))).andExpect(jsonPath("$.data.counts.RESPONSE.total").value(2))
            .andExpect(jsonPath("$.data.counts.RESPONSE.passed").value(1)).andExpect(jsonPath("$.data.counts.OFFLINE.total").value(1))
            .andExpect(jsonPath("$.data.counts.BOUNDARY.vessels").value(1)).andExpect(jsonPath("$.data.hours[0].name").value("09:00"))
            .andExpect(jsonPath("$.data.counts.VIOLATION.total").value(2));
    }

    @Test void certificateBuckets() throws Exception {
        db.update("insert into assignment(vessel_id,crew_id,start_at,end_at) values(1,10,'2025-01-01',null)");
        db.update("""
            insert into certificate(kind,vessel_id,revision,valid_from,expires_on,status,verified_at,created_at) values
            ('INSPECTION',1,1,'2024-01-01','2025-01-01','ARCHIVED','2024-01-01','2024-01-01'),
            ('INSPECTION',1,2,'2025-01-01','2025-02-07','VERIFIED','2025-01-01','2025-01-01')
            """);
        mvc.perform(get(URL).session(login("staff"))).andExpect(jsonPath("$.data.counts.CERT.total").value(5))
            .andExpect(jsonPath("$.data.dates[0].name").value("2025-02-07"))
            .andExpect(jsonPath("$.data.certificates[0].value").value(4));
    }

    @Test void expiryDayEdges() throws Exception {
        for(int days:new int[]{-1,0,7,8,30,31}){
            db.update("""
                insert into certificate(kind,vessel_id,revision,valid_from,expires_on,status,verified_at,created_at)
                values(?,1,1,'2024-01-01',?,'VERIFIED','2024-01-01','2024-01-01')
                ""","TEST"+days,java.time.LocalDate.of(2025,1,31).plusDays(days));
        }
        mvc.perform(get(URL).session(login("staff")))
            .andExpect(jsonPath("$.data.dates.length()").value(4))
            .andExpect(jsonPath("$.data.dates[0].name").value("2025-01-31"))
            .andExpect(jsonPath("$.data.certificates[?(@.name=='紧急')].value").value(org.hamcrest.Matchers.contains(2)))
            .andExpect(jsonPath("$.data.certificates[?(@.name=='临期')].value").value(org.hamcrest.Matchers.contains(2)))
            .andExpect(jsonPath("$.data.certificates[?(@.name=='过期')].value").value(org.hamcrest.Matchers.contains(1)))
            .andExpect(jsonPath("$.data.certificates[?(@.name=='正常')].value").value(org.hamcrest.Matchers.contains(1)));
    }

    @Test void latestVerificationWinsAcrossCertificateNumbers() throws Exception {
        db.update("""
            insert into certificate(kind,vessel_id,revision,valid_from,expires_on,status,verified_at,created_at,updated_at) values
            ('INSPECTION',1,9,'2024-01-01','2025-01-05','ARCHIVED','2024-01-01','2024-01-01','2025-01-01'),
            ('INSPECTION',1,1,'2025-01-01','2025-02-01','VERIFIED','2025-01-01','2025-01-01','2025-01-01'),
            ('FISHING',1,1,'2024-01-01','2025-02-02','ARCHIVED','2024-01-01','2024-01-01','2025-01-01'),
            ('FISHING',1,2,'2025-01-01','2025-02-03','REVOKED','2025-01-01','2025-01-01','2025-01-12')
            """);
        var staff=login("staff");
        mvc.perform(get(URL).session(staff)).andExpect(jsonPath("$.data.dates.length()").value(1))
            .andExpect(jsonPath("$.data.dates[0].name").value("2025-02-01"));
        mvc.perform(get(URL+"&metric=CERT").session(staff))
            .andExpect(jsonPath("$.data.items[?(@.subject=='捕捞许可证')].result").value(org.hamcrest.Matchers.contains("已撤销")));
    }

    @Test void futureEventsAreNotActuals() throws Exception {
        var later=java.time.LocalDateTime.of(2025,1,31,13,0);
        db.update("insert into alert(id,voyage_id,kind,first_at) values(9,1,'OFFLINE',?)",later);
        db.update("insert into audit_run(id,voyage_id,checked_at,stage,decision) values(9,1,?,'SUBMIT','ALLOW')",later);
        db.update("insert into violation(id,vessel_id,voyage_id,alert_id,kind,happened_at,status) values(9,1,1,null,'A',?,'OPEN')",later);
        var staff=login("staff");
        mvc.perform(get(URL+"&cutoff=2025-01-31T12:00:00").session(staff))
            .andExpect(jsonPath("$.data.counts.OFFLINE.total").value(0))
            .andExpect(jsonPath("$.data.counts.PASS.total").value(0))
            .andExpect(jsonPath("$.data.counts.VIOLATION.total").value(0));
        mvc.perform(get(URL+"&metric=OFFLINE&cutoff=2025-01-31T12:00:00").session(staff))
            .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(URL+"&metric=OFFLINE&cutoff=2025-01-31T13:00:00").session(staff))
            .andExpect(jsonPath("$.data.total").value(1));
    }

    @Test void portsWithTheSameNameRemainDistinct() throws Exception {
        db.update("update port set name='同名港' where id in (1,2)");
        db.update("insert into account_port(user_id,port_id) values(1,2)");
        db.update("insert into vessel_history(vessel_id,port_id,status,effective_at) values(2,2,'ACTIVE','2024-01-01')");
        mvc.perform(get(URL).session(login("staff"))).andExpect(jsonPath("$.data.ports.length()").value(2));
    }
}
