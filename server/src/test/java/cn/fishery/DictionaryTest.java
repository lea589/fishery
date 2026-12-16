package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class DictionaryTest extends ApiTestSupport {
    @Autowired JdbcTemplate db;
    static final String BASE="dictionaries";
    static final String TYPE="""
        {"code":"TEST_GROUP","name":"测试分类","sort":80,"enabled":true,"version":0}
        """;
    static final String ITEM="""
        {"code":"BLUE","name":"蓝色","sort":10,"enabled":true,"version":0}
        """;
    static final String PATH=BASE+"/TEST_GROUP/items";

    @Test void lifecycleAndAudit() throws Exception {
        var admin=login("admin");
        change(admin,BASE,TYPE).andExpect(status().isOk());
        change(admin,BASE,TYPE).andExpect(status().isConflict());
        change(admin,PATH,ITEM).andExpect(status().isOk());
        change(admin,PATH,ITEM.replace("BLUE","RED")).andExpect(status().isConflict());
        change(admin,BASE+"/delete",TYPE).andExpect(status().isConflict());
        change(admin,PATH+"/update",ITEM.replace("蓝色","深蓝色")).andExpect(status().isOk());
        change(admin,PATH+"/update",ITEM).andExpect(status().isConflict());
        change(admin,PATH+"/delete",ITEM).andExpect(status().isConflict());
        change(admin,BASE+"/update",TYPE.replace("true","false")).andExpect(status().isOk());
        change(admin,PATH+"/delete",ITEM).andExpect(status().isConflict());
        change(admin,BASE+"/update",TYPE.replace(":0}",":1}")).andExpect(status().isOk());
        change(admin,PATH+"/delete",ITEM.replace(":0}",":1}")).andExpect(status().isOk());
        change(admin,BASE+"/delete",TYPE.replace(":0}",":2}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/logs?action=ITEM_EDIT").session(admin))
            .andExpect(jsonPath("$.data.items[0].detail.before.name").value("蓝色"))
            .andExpect(jsonPath("$.data.items[0].detail.after.name").value("深蓝色"));
    }

    @Test void referencedItemsKeepHistoricalLabels() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        String active="""
            {"code":"ACTIVE","name":"在册","sort":10,"enabled":false,"version":0}
            """;
        var items=BASE+"/VESSEL_STATUS/items";
        change(admin,items+"/update",active.replace("在册","已登记")).andExpect(status().isConflict());
        change(admin,items+"/delete",active).andExpect(status().isConflict());
        change(admin,items+"/update",active).andExpect(status().isOk());
        mvc.perform(get("/api/v1/vessels/dictionaries").session(staff))
            .andExpect(jsonPath("$.data[0].name").value("在册"))
            .andExpect(jsonPath("$.data[0].enabled").value(false));
        mvc.perform(get("/api/v1/vessels?status=ACTIVE&type=机动渔船&operation=围网").session(staff))
            .andExpect(jsonPath("$.data.items[0].operation").value("围网"))
            .andExpect(jsonPath("$.data.items[0].status").value("ACTIVE"));
        assertThat(db.queryForObject("select count(*) from vessel",Integer.class)).isEqualTo(13);
    }

    @Test void protectCustomItemInUse() throws Exception {
        var admin=login("admin");
        var path=BASE+"/CERTIFICATE_KIND/items";
        change(admin,path,ITEM).andExpect(status().isOk());
        db.update("insert into certificate(kind) values('BLUE')");
        change(admin,path+"/delete",ITEM).andExpect(status().isConflict());
        change(admin,path+"/update",ITEM.replace("蓝色","蓝色凭证")).andExpect(status().isConflict());
        change(admin,path+"/update",ITEM.replace("true","false")).andExpect(status().isOk());
    }

    @Test void permissionsAndValidation() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        mvc.perform(get("/api/v1/access/dictionaries").session(staff)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/vessels/dictionaries").session(admin)).andExpect(status().isForbidden());
        change(admin,"roles/1","""
            {"version":0,"permissions":["10"]}
            """).andExpect(status().isOk());
        mvc.perform(get("/api/v1/access/dictionaries").session(staff)).andExpect(jsonPath("$.data.length()").value(4));
        change(staff,BASE,TYPE).andExpect(status().isForbidden());
        change(admin,BASE,TYPE.replace("TEST_GROUP","BAD CODE")).andExpect(status().isBadRequest());
        change(admin,BASE,TYPE.replace("80","-1")).andExpect(status().isBadRequest());
        change(admin,BASE+"/VESSEL_STATUS/items",ITEM.replace("BLUE","A".repeat(25))).andExpect(status().isBadRequest());
        change(admin,BASE+"/delete",TYPE.replace("TEST_GROUP","VESSEL_STATUS")).andExpect(status().isConflict());
    }

    @Test void historicalStatusAndOverviewScope() throws Exception {
        var admin=login("admin");
        var staff=login("staff");
        String path=BASE+"/VESSEL_STATUS/items";
        change(admin,path,ITEM).andExpect(status().isOk());
        db.update("insert into vessel_history(status) values('BLUE')");
        change(admin,path+"/delete",ITEM).andExpect(status().isConflict());
        db.update("update vessel set status='BLUE' where id in (1,11)");
        var summary=mvc.perform(get("/api/v1/vessels/overview").session(staff)).andExpect(status().isOk())
            .andReturn();
        var counts=json.readTree(summary.getResponse().getContentAsString()).at("/data/counts");
        int total=0,blue=0;
        for(var row:counts){
            total+=row.get("count").asInt();
            if(row.get("status").asText().equals("BLUE")) blue=row.get("count").asInt();
        }
        assertThat(total).isEqualTo(10);
        assertThat(blue).isEqualTo(1);
        mvc.perform(get("/api/v1/vessels/overview").session(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/access/dictionaries/VESSEL_STATUS/items").session(admin))
            .andExpect(jsonPath("$.data[?(@.code=='BLUE')].uses",org.hamcrest.Matchers.contains(3)));
    }
}
