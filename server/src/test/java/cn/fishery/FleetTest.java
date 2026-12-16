package cn.fishery;

import org.junit.jupiter.api.Test;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FleetTest extends ApiTestSupport {
    @Test void portScope() throws Exception {
        var staff=login("staff");
        mvc.perform(get("/api/v1/vessels?size=3").session(staff)).andExpect(jsonPath("$.data.total").value(10))
            .andExpect(jsonPath("$.data.items.length()").value(3));
        mvc.perform(get("/api/v1/vessels/11").session(staff)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vessels/11").session(login("west"))).andExpect(jsonPath("$.data.id").value("11"));
    }

    @Test void ownerScope() throws Exception {
        var owner=login("owner");
        mvc.perform(get("/api/v1/vessels").session(owner)).andExpect(jsonPath("$.data.total").value(3));
        mvc.perform(get("/api/v1/vessels").param("keyword","南海").session(owner)).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get("/api/v1/vessels/4").session(owner)).andExpect(status().isNotFound());
    }

    @Test void anonymous() throws Exception {
        mvc.perform(get("/api/v1/vessels")).andExpect(status().isUnauthorized());
    }
}
