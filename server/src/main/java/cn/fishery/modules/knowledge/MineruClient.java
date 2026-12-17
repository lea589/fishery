package cn.fishery.modules.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.web.client.RestClient;

final class MineruClient {
    private final RestClient api;
    MineruClient(RestClient api){this.api=api;}

    JsonNode task(UUID id){
        var result=api.get().uri("/extract/task/{id}",id).retrieve().body(JsonNode.class);
        if(result==null||result.path("code").asInt(-1)!=0||result.path("data").path("state").asText("").isBlank())
            throw new IllegalStateException("MinerU task unavailable");
        return result.path("data");
    }
}
