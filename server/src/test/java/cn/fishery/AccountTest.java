package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AccountTest extends ApiTestSupport {
    @Test void restrictedCatalog() throws Exception {
        mvc.perform(get("/api/v1/access").session(login("staff"))).andExpect(status().isForbidden());
        var admin=login("admin");
        mvc.perform(get("/api/v1/access/users").session(admin)).andExpect(jsonPath("$.data.items.length()").value(5));
        mvc.perform(get("/api/v1/vessels").session(admin)).andExpect(status().isForbidden());
        change(admin,"users/5","{}").andExpect(status().isForbidden());
        change(admin,"roles/3","{}").andExpect(status().isForbidden());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void changeScopeAndRole() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        String update="{\"version\":0,\"enabled\":true,\"roles\":[\"1\"],\"ports\":[\"2\"]}";
        change(admin,"users/1",update).andExpect(status().isOk());
        change(admin,"users/1",update).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/vessels").session(staff)).andExpect(jsonPath("$.data.total").value(3));
        change(admin,"roles/1","{\"version\":0,\"permissions\":[]}").andExpect(status().isOk());
        mvc.perform(get("/api/v1/vessels").session(staff)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/access/logs?failed=false").session(admin)).andExpect(jsonPath("$.data.items.length()").value(2));
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate db;

    @Test @org.springframework.transaction.annotation.Transactional
    void userLifecycle() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        String create="""
            {"login":"new_user","password":"Example-fixture-1","profile":{
            "name":"新用户","enabled":true,"orgId":"1","roles":["2"],"ports":[]}}
            """;
        change(staff,"users",create).andExpect(status().isForbidden());
        change(admin,"users",create.replace("[\"2\"]","[\"3\"]")).andExpect(status().isBadRequest());
        change(admin,"users",create).andExpect(status().isOk());
        change(admin,"users",create).andExpect(status().isConflict());
        var id=db.queryForObject("select id from account where login='new_user'",Long.class);
        var path="users/"+id;
        var user=login("new_user","Example-fixture-1");
        change(admin,path,"""
            {"version":0,"enabled":true,"roles":["1"],"ports":["2"],"orgId":"1","name":"新监管员"}
            """).andExpect(status().isOk());
        mvc.perform(get("/api/v1/me").session(user)).andExpect(jsonPath("$.data.name").value("新监管员"))
            .andExpect(jsonPath("$.data.login").value("new_user"))
            .andExpect(jsonPath("$.data.org").value("广东沿海教学区"))
            .andExpect(jsonPath("$.data.ports[0]").value("阳江港"));
        String reset="""
            {"version":1,"password":"Example-fixture-2"}
            """;
        change(staff,path+"/password",reset).andExpect(status().isForbidden());
        change(admin,"users/5/password",reset).andExpect(status().isForbidden());
        change(admin,path+"/password",reset).andExpect(status().isOk());
        change(admin,path+"/password",reset).andExpect(status().isConflict());
        user=login("new_user","Example-fixture-2");
        String changePassword="""
            {"currentPassword":"Example-fixture-2","password":"Example-fixture-3"}
            """;
        change(user,"password",changePassword.replace("fixture-2","incorrect")).andExpect(status().isBadRequest());
        change(user,"password",changePassword.replace("Example-fixture-3","short")).andExpect(status().isBadRequest());
        change(user,"password",changePassword).andExpect(status().isOk());
        login("new_user","Example-fixture-3");
        org.assertj.core.api.Assertions.assertThat(db.queryForList("select detail from operation_log",String.class))
                .allSatisfy(detail->org.assertj.core.api.Assertions.assertThat(detail).doesNotContain("Example-fixture","$2a$"));
    }

    @Test void pagedAccounts() throws Exception {
        var admin=login("admin");
        mvc.perform(get("/api/v1/access/users?role=1&enabled=true&size=1&page=2").session(admin))
            .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.items[0].login").value("staff"));
        mvc.perform(get("/api/v1/access/users?keyword=OTHER&enabled=false").session(admin))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].initialized").value(false));
        mvc.perform(get("/api/v1/access/users?page=0").session(admin)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/access/users").session(login("staff"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/access").session(admin)).andExpect(jsonPath("$.data.roles[0].members").value(2));
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void requireRoleAndOrg() throws Exception {
        var admin=login("admin");
        String request="""
            {"login":"new_account","password":"Example-fixture-1","profile":{
            "name":"测试","enabled":true,"orgId":"1","roles":[],"ports":[]}}
            """;
        change(admin,"users",request).andExpect(status().isBadRequest());
        change(admin,"users",request.replace("[]","[\"1\"]").replace("\"orgId\":\"1\"","\"orgId\":\"0\""))
                .andExpect(status().isBadRequest());
        change(admin,"users/4","""
            {"version":0,"enabled":true,"roles":["2"],"ports":[]}
            """).andExpect(status().isBadRequest());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void personalContactAndAudit() throws Exception {
        var owner=login("owner");
        var admin=login("admin");
        String input="""
            {"version":0,"email":"contact@example.org","phone":"13800000000"}
            """;
        change(owner,"profile",input.replace("@"," ")).andExpect(status().isBadRequest());
        change(owner,"profile",input).andExpect(jsonPath("$.data.version").value(1));
        change(owner,"profile",input).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/access/profile").session(admin)).andExpect(jsonPath("$.data.email").value(""));
        mvc.perform(get("/api/v1/access/profile").session(owner)).andExpect(jsonPath("$.data.email").value("contact@example.org"));
        mvc.perform(get("/api/v1/access/logs?operator=owner&action=IAM_PROFILE&size=1").session(admin))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].detail.after.changed.length()").value(2))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("contact@example.org"))));
        mvc.perform(get("/api/v1/access/logs?start=2026-02-01&end=2026-01-01").session(admin))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/access/logs?failed=false").session(owner)).andExpect(status().isForbidden());
    }
}
