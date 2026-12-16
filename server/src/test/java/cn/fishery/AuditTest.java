package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class AuditTest extends ApiTestSupport {
    @Test void loginEventsAndFailureCorrelation() throws Exception {
        var admin=login("admin");
        var user=login("staff");
        mvc.perform(get("/api/v1/access/logs?login=true").session(user)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/access/logs?login=true&operator=staff").session(admin))
            .andExpect(jsonPath("$.data.items[0].action").value("LOGIN_OK"))
            .andExpect(jsonPath("$.data.items[0].target").value("127.0.0.*"));
        var failed=change(user,"users","{}").andExpect(status().isForbidden()).andReturn();
        String request=json.readTree(failed.getResponse().getContentAsString()).get("requestId").asText();
        mvc.perform(get("/api/v1/access/logs?failed=true&request="+request).session(admin))
            .andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].reason").value("无操作权限"))
            .andExpect(jsonPath("$.data.items[0].action").value("OP_FAILED"));
    }

    @Test void failedLoginAndLogout() throws Exception {
        var admin=login("admin");
        var csrf=mvc.perform(get("/api/v1/csrf")).andReturn();
        var session=(org.springframework.mock.web.MockHttpSession)csrf.getRequest().getSession();
        String token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        var failure=mvc.perform(post("/api/v1/sessions").session(session).header("X-CSRF-TOKEN",token)
            .param("username","unregistered_fixture").param("password","invalid"))
            .andExpect(status().isUnauthorized()).andReturn();
        String request=json.readTree(failure.getResponse().getContentAsString()).path("requestId").asText();
        mvc.perform(get("/api/v1/access/logs?login=true&failed=true&request="+request).session(admin))
            .andExpect(jsonPath("$.data.items[0].action").value("LOGIN_FAILED"))
            .andExpect(jsonPath("$.data.items[0].login").value(""));
        var staff=login("staff");
        csrf=mvc.perform(get("/api/v1/csrf").session(staff)).andReturn();
        token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        mvc.perform(post("/api/v1/logout").session(staff).header("X-CSRF-TOKEN",token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/logs?login=true&operator=staff").session(admin))
            .andExpect(jsonPath("$.data.items[0].action").value("LOGOUT"));
    }
}
