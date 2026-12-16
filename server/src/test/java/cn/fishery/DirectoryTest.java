package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class DirectoryTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    private static final String ORG="""
        {"name":"分站","parentId":"1"}
        """;
    private static final String PORT="""
        {"name":"联调港","code":"pilot-1","orgId":"1"}
        """;
    private static final String DELETE="""
        {"version":0}
        """;

    @Test void hierarchyAndConflicts() throws Exception {
        var admin=login("admin");
        change(admin,"orgs",ORG).andExpect(status().isOk());
        change(admin,"orgs",ORG).andExpect(status().isConflict());
        long id=db.queryForObject("select id from org where name='分站'",Long.class);
        String move="""
            {"name":"改名","parentId":"%d","version":0}
            """.formatted(id);
        change(admin,"orgs/1",move).andExpect(status().isBadRequest());
        change(admin,"orgs/"+id,move).andExpect(status().isBadRequest());
        change(admin,"orgs/1/delete",DELETE).andExpect(status().isConflict());
        String edit="""
            {"name":"独立机构","parentId":null,"version":0}
            """;
        change(admin,"orgs/"+id,edit).andExpect(status().isOk());
        change(admin,"orgs/"+id,edit).andExpect(status().isConflict());
        change(admin,"orgs/"+id+"/delete",DELETE).andExpect(status().isConflict());
        change(admin,"orgs/"+id+"/delete",DELETE.replace("0","1")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/logs?failed=false").session(admin)).andExpect(jsonPath("$.data.total").value(3))
            .andExpect(jsonPath("$.data.items[0].action").value("ORG_DELETE"));
    }

    @Test void portsAndReferences() throws Exception {
        var admin=login("admin");
        change(admin,"ports/1/delete",DELETE).andExpect(status().isConflict());
        change(admin,"ports",PORT).andExpect(status().isOk());
        change(admin,"ports",PORT).andExpect(status().isConflict());
        long id=db.queryForObject("select id from port where code='PILOT-1'",Long.class);
        mvc.perform(get("/api/v1/access/ports?keyword=pilot&orgId=1&size=1").session(admin))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].code").value("PILOT-1"));
        change(admin,"orgs",ORG).andExpect(status().isOk());
        long org=db.queryForObject("select id from org where name='分站'",Long.class);
        String edit="""
            {"code":"PILOT-1","orgId":"%d","name":"调整港","version":0}
            """.formatted(org);
        change(admin,"ports/"+id,edit.replace("PILOT-1","OTHER")).andExpect(status().isBadRequest());
        change(admin,"ports/"+id,edit).andExpect(status().isOk());
        change(admin,"ports/"+id,edit).andExpect(status().isConflict());
        change(admin,"orgs/"+org+"/delete",DELETE).andExpect(status().isConflict());
        change(admin,"ports/"+id+"/delete",DELETE.replace("0","1")).andExpect(status().isOk());
        change(admin,"orgs/"+org+"/delete",DELETE).andExpect(status().isOk());
    }

    @Test void scopeDoesNotFollowOrgChanges() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        change(admin,"orgs",ORG).andExpect(status().isOk());
        long id=db.queryForObject("select id from org where name='分站'",Long.class);
        change(admin,"ports/1","""
            {"code":"ZJ","name":"湛江港","orgId":"%d","version":0}
            """.formatted(id)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/vessels").session(staff)).andExpect(jsonPath("$.data.total").value(10));
        assertThat(db.queryForObject("select port_id from account_port where user_id=1",Long.class)).isEqualTo(1L);
    }

    @Test void readOnlyGrant() throws Exception {
        var staff=login("staff");
        var admin=login("admin");
        mvc.perform(get("/api/v1/access/orgs").session(staff)).andExpect(status().isForbidden());
        change(admin,"roles/1","""
            {"version":0,"permissions":["6","8"]}
            """).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/orgs").session(staff)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/ports").session(staff)).andExpect(status().isOk());
        change(staff,"ports",PORT).andExpect(status().isForbidden());
        change(staff,"orgs",ORG).andExpect(status().isForbidden());
        change(admin,"ports",PORT.replace("pilot-1","bad code")).andExpect(status().isBadRequest());
    }
}
