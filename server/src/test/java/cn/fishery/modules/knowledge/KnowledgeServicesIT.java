package cn.fishery.modules.knowledge;

import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import io.milvus.v2.client.MilvusClientV2;
import io.minio.MinioClient;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

// Explicitly selected smoke tests. No business records or documents are transmitted.
@SpringBootTest(classes=KnowledgeServicesIT.Clients.class,webEnvironment=SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"dev","m09-smoke"})
class KnowledgeServicesIT {
    @Configuration(proxyBeanMethods=false)
    @org.springframework.context.annotation.Profile("m09-smoke")
    @Import(KnowledgeClients.class)
    @ImportAutoConfiguration(RedisAutoConfiguration.class)
    static class Clients {}

    @Autowired ApplicationContext beans;

    @Test void redis(){
        var redis=beans.getBean(StringRedisTemplate.class);
        String key="fishery:m09:probe:"+UUID.randomUUID();
        redis.opsForValue().set(key,"ok",30,TimeUnit.SECONDS);
        try{assertEquals("ok",redis.opsForValue().get(key));}finally{redis.delete(key);}
    }
    @Test void minio()throws Exception{
        assertNotNull(beans.getBean(MinioClient.class).listBuckets());
    }
    @Test void milvus(){
        assertNotNull(beans.getBean(MilvusClientV2.class).withTimeout(8,TimeUnit.SECONDS).listCollections());
    }
    @Test void deepseek(){
        String answer=beans.getBean(ChatClient.class).prompt().user("仅回复 OK").call().content();
        assertTrue(answer!=null&&!answer.isBlank());
    }
    @Test void embedding(){
        assertEquals(1024,beans.getBean(EmbeddingModel.class).embed("船舶检验证书").length);
    }
    @Test void rerank(){
        assertEquals(1,beans.getBean(Reranker.class).rank("船舶检验",List.of("天气","船舶检验"),1).size());
    }
    @Test void mineru(){
        UUID task=UUID.fromString(Objects.requireNonNull(System.getenv("MINERU_TEST_TASK_ID"),"Set MINERU_TEST_TASK_ID"));
        assertTrue(beans.getBean(MineruClient.class).task(task).hasNonNull("state"));
    }
}
