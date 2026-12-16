package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class RoleTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    private static final String CREATE="""
            {"code":"observer","name":"档案观察员","permissions":["1"]}
            """;
    private static final String EDIT="""
            {"version":0,"name":"档案复核员","permissions":["1","4"]}
            """;
    private static final String DELETE="""
            {"version":0}
            """;

    @Test void lifecycleAndHistory() throws Exception {
        var admin=login("admin");
        change(admin,"roles",CREATE).andExpect(status().isOk());
        change(admin,"roles",CREATE).andExpect(status().isConflict());
        long id=db.queryForObject("select id from app_role where code='OBSERVER'",Long.class);
        var path="roles/"+id;
        change(admin,path,EDIT).andExpect(status().isOk());
        change(admin,path,EDIT).andExpect(status().isConflict());
        change(admin,path+"/delete",DELETE).andExpect(status().isConflict());
        change(admin,path+"/delete",DELETE.replace("0","1")).andExpect(status().isOk());
        assertThat(db.queryForObject("select count(*) from app_role where id=?",Integer.class,id)).isZero();
        assertThat(db.queryForObject("select count(*) from role_permission where role_id=?",Integer.class,id)).isZero();
        mvc.perform(get("/api/v1/access/logs?failed=false").session(admin))
            .andExpect(jsonPath("$.data.total").value(3))
            .andExpect(jsonPath("$.data.items[0].detail.before.name").value("档案复核员"))
            .andExpect(jsonPath("$.data.items[1].detail.before.name").value("档案观察员"))
            .andExpect(jsonPath("$.data.items[2].detail.after.code").value("OBSERVER"));
    }

    @Test void assignedRoleCannotBeRemoved() throws Exception {
        var admin=login("admin");
        change(admin,"roles",CREATE).andExpect(status().isOk());
        long id=db.queryForObject("select id from app_role where code='OBSERVER'",Long.class);
        change(admin,"users/1","""
            {"version":0,"enabled":true,"roles":["%d"],"ports":["1"]}
            """.formatted(id)).andExpect(status().isOk());
        change(admin,"roles/"+id+"/delete",DELETE).andExpect(status().isConflict());
        var staff=login("staff");
        mvc.perform(get("/api/v1/vessels").session(staff)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].owner").doesNotExist());
        mvc.perform(get("/api/v1/vessels/1").session(staff)).andExpect(status().isForbidden());
        change(admin,"roles/"+id,EDIT).andExpect(status().isOk());
        mvc.perform(get("/api/v1/vessels/1").session(staff)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/vessels/11").session(staff)).andExpect(status().isNotFound());
    }

    @Test void protectedAndInvalidChoices() throws Exception {
        var admin=login("admin");
        change(login("owner"),"roles",CREATE).andExpect(status().isForbidden());
        change(admin,"roles/3",EDIT).andExpect(status().isForbidden());
        for(int i=1;i<=3;i++) change(admin,"roles/"+i+"/delete",DELETE).andExpect(status().isForbidden());
        for(String value:new String[]{"2","4","5","999"})
            change(admin,"roles",CREATE.replace("\"1\"","\""+value+"\"")).andExpect(status().isBadRequest());
        change(admin,"roles",CREATE.replace("observer","bad code")).andExpect(status().isBadRequest());
    }

    @Test void auditListAndDetailAreSeparate() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        change(admin,"roles/1",EDIT.replace("\"1\",\"4\"","\"3\"")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/logs?failed=false").session(staff)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].detail").doesNotExist());
    }
}
