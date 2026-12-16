package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
class PlatformTest extends ApiTestSupport {

    private static final String API="/api/v1/access/";
    @Test void publishing() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        String body="""
            {"key":"fleet.page_size","scope":"GLOBAL","revision":0,"value":6,"reason":"调整条数"}
            """;
        change(staff,"settings",body).andExpect(status().isForbidden());
        change(admin,"settings",body.replace(":6",":200")).andExpect(status().isBadRequest());
        change(admin,"settings",body).andExpect(status().isOk());
        change(admin,"settings",body).andExpect(status().isConflict());
        change(admin,"settings","""
            {"key":"fleet.page_size","scope":"GLOBAL","revision":1,"value":9,"effective":"2099-01-01T00:00:00","reason":"计划"}
            """).andExpect(status().isOk());
        mvc.perform(get("/api/v1/vessels").session(staff)).andExpect(jsonPath("$.data.size").value(6));
        mvc.perform(get(API+"settings").session(admin)).andExpect(jsonPath("$.data.items[0].pending.value").value(9));
        mvc.perform(get(API+"settings/history?key=fleet.page_size").session(admin))
            .andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get(API+"notices?type=SETTING").session(admin)).andExpect(jsonPath("$.data.total").value(2));
    }

    @Test void portOverrides() throws Exception {
        var admin=login("admin");
        change(admin,"settings","""
            {"key":"certificate.remind_days","scope":"PORT:ZJ","revision":0,"value":7,"reason":"港口调整"}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"settings?scope=PORT:ZJ").session(admin)).andExpect(jsonPath("$.data.items[0].value").value(7));
        change(admin,"settings","""
            {"key":"certificate.remind_days","scope":"PORT:ZJ","revision":1,"inherit":true,"reason":"取消覆盖"}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"settings?scope=PORT:ZJ").session(admin)).andExpect(jsonPath("$.data.items[0].value").value(30));
    }

    @Test void readAndConfirm() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        change(admin,"users/1","""
            {"version":0,"enabled":true,"roles":["1"],"ports":["2"]}
            """).andExpect(status().isOk());
        var list=mvc.perform(get(API+"notices?unread=true&type=ACCESS").session(staff))
                .andExpect(jsonPath("$.data.total").value(1)).andReturn();
        String path="notices/"+json.readTree(list.getResponse().getContentAsString()).at("/data/items/0/id").asText();
        change(admin,path+"/read","{}").andExpect(status().isNotFound());
        change(staff,path+"/read","{}").andExpect(status().isOk());
        mvc.perform(get(API+"notices?unread=false").session(staff)).andExpect(jsonPath("$.data.unread").value(0))
                .andExpect(jsonPath("$.data.items[0].confirmedAt").isEmpty());
        for(int i=0;i<2;i++)change(staff,path+"/confirm","{}").andExpect(status().isOk());
        mvc.perform(get(API+"notices").session(staff)).andExpect(jsonPath("$.data.items[0].confirmedAt").isNotEmpty());
        mvc.perform(get(API+"logs?action=NOTICE_CONFIRM").session(admin)).andExpect(jsonPath("$.data.total").value(1));
    }

    @Test void parameterPortsFollowAssignment() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        change(admin,"roles/1","""
            {"version":0,"permissions":["1","4","13","14"]}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"settings").session(staff)).andExpect(jsonPath("$.data.ports.length()").value(1));
        mvc.perform(get(API+"settings/history?scope=PORT:YJ&key=track.offline_minutes").session(staff))
            .andExpect(status().isBadRequest());
        change(staff,"settings","""
            {"key":"track.offline_minutes","scope":"PORT:ZJ","value":15,"revision":0,"reason":"调整"}
            """).andExpect(status().isOk());
        change(admin,"users/1","""
            {"version":0,"enabled":true,"roles":["1"],"ports":["2"]}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"notices?type=SETTING").session(staff))
                .andExpect(jsonPath("$.data.items[0].canOpen").value(false));
    }

    @Test void unchangedRoleDoesNotNotify() throws Exception {
        var admin=login("admin");
        change(admin,"roles/1","""
            {"version":0,"permissions":["1","4"]}
            """).andExpect(status().isOk());
        mvc.perform(get(API+"notices/summary").session(login("staff"))).andExpect(jsonPath("$.data.unread").value(0));
    }

    @Test void profileCorrelation() throws Exception {
        var admin=login("admin");
        var result=change(admin,"profile","""
            {"version":0,"email":"m12@example.org"}
            """).andExpect(status().isOk()).andReturn();
        String request=json.readTree(result.getResponse().getContentAsString()).path("requestId").asText();
        mvc.perform(get(API+"logs?request="+request).session(admin))
            .andExpect(jsonPath("$.data.items[0].action").value("IAM_PROFILE"))
            .andExpect(jsonPath("$.data.items[0].detail.after.email").doesNotExist());
    }
}
