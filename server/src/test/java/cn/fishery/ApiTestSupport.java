package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:fishery;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.sql.init.mode=embedded",
    "spring.sql.init.encoding=UTF-8"
})
@AutoConfigureMockMvc
abstract class ApiTestSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    MockHttpSession login(String name) throws Exception {
        return login(name,"Fishery2026!");
    }

    MockHttpSession login(String name,String password) throws Exception {
        var csrf=mvc.perform(get("/api/v1/csrf")).andReturn();
        String token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        var session=(MockHttpSession)csrf.getRequest().getSession();
        mvc.perform(post("/api/v1/sessions").session(session).header("X-CSRF-TOKEN",token)
            .param("username",name).param("password",password)).andExpect(status().isOk());
        return session;
    }

    org.springframework.test.web.servlet.ResultActions change(MockHttpSession s,String path,String body) throws Exception {
        var csrf=mvc.perform(get("/api/v1/csrf").session(s)).andReturn();
        String token=json.readTree(csrf.getResponse().getContentAsString()).at("/data/token").asText();
        return mvc.perform(post("/api/v1/access/"+path).session(s).header("X-CSRF-TOKEN",token)
            .contentType("application/json").content(body));
    }

}
