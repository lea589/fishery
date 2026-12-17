package cn.fishery.modules.knowledge;

import java.util.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class KnowledgeClientsTest {
    private final ApplicationContextRunner runner=new ApplicationContextRunner()
        .withInitializer(ctx->ctx.getEnvironment().getPropertySources().remove("systemEnvironment"))
        .withUserConfiguration(KnowledgeClients.class);

    @Test void offlineStartup(){
        runner.run(c->{
            assertNull(c.getStartupFailure());
            for(Class<?> type:List.of(ChatClient.class,EmbeddingModel.class,MineruClient.class,Reranker.class))
                assertEquals(0,c.getBeanNamesForType(type).length);
        });
    }
    @Test void aliasEnablesBothClients(){
        runner.withPropertyValues("ali_api=fixture","fishery.ai.dashscope-url=https://example.invalid",
            "fishery.ai.embedding=text-embedding-v4","fishery.ai.dimensions=1024","fishery.ai.rerank=gte-rerank-v2")
            .run(c->{
                assertNotNull(c.getBean(EmbeddingModel.class));
                assertNotNull(c.getBean(Reranker.class));
            });
    }
    @Test void explicitKeyWinsUnlessBlank(){
        var env=new MockEnvironment().withProperty("ali_api","fallback").withProperty("DASHSCOPE_API_KEY","primary");
        assertEquals("primary",KnowledgeClients.DashScopeConfigured.key(env));
        env.setProperty("DASHSCOPE_API_KEY"," ");
        assertEquals("fallback",KnowledgeClients.DashScopeConfigured.key(env));
        env.setProperty("ali_api"," ");
        assertTrue(KnowledgeClients.DashScopeConfigured.key(env).isEmpty());
    }
    @Test void configuredWithoutNetwork(){
        runner.withPropertyValues("DEEPSEEK_API_KEY=test","DASHSCOPE_API_KEY=test","MINERU_API_TOKEN=test",
            "fishery.ai.model=deepseek-flash","fishery.ai.dashscope-url=https://example.invalid",
            "fishery.ai.embedding=text-embedding-v4","fishery.ai.dimensions=1024","fishery.ai.rerank=gte-rerank-v2")
            .run(c->{
                assertNull(c.getStartupFailure());
                for(Class<?> type:List.of(ChatClient.class,EmbeddingModel.class,MineruClient.class,Reranker.class))
                    assertNotNull(c.getBean(type));
            });
    }
    @Test void chatClientUsesSelectedModel(){
        var b=RestClient.builder();
        var server=MockRestServiceServer.bindTo(b).build();
        server.expect(requestTo("https://api.deepseek.com/chat/completions"))
            .andExpect(jsonPath("$.model").value("deepseek-flash"))
            .andRespond(withSuccess("""
                {"id":"demo","object":"chat.completion","created":1,"model":"deepseek-flash",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}
                """,MediaType.APPLICATION_JSON));
        var api=DeepSeekApi.builder().apiKey("test").restClientBuilder(b).build();
        var chat=new KnowledgeClients().chat(api,"deepseek-flash");
        assertEquals("OK",chat.prompt().user("测试").call().content());
        server.verify();
    }
    @Test void embeddingUsesCompatiblePathAndDimension()throws Exception{
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/compatible-mode/v1/embeddings",exchange->{
            try(exchange){
                var body=new com.fasterxml.jackson.databind.ObjectMapper().readTree(exchange.getRequestBody());
                if(!"text-embedding-v4".equals(body.path("model").asText())||body.path("dimensions").asInt()!=2){
                    exchange.sendResponseHeaders(400,-1);
                    return;
                }
                var response="""
                    {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.5,0.25]}],
                     "model":"text-embedding-v4","usage":{"prompt_tokens":2,"total_tokens":2}}
                    """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type","application/json");
                exchange.sendResponseHeaders(200,response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try{
            var model=new KnowledgeClients().legalEmbedding(new MockEnvironment().withProperty("ali_api","test"),"http://127.0.0.1:"+server.getAddress().getPort(),"text-embedding-v4",2);
            assertArrayEquals(new float[]{0.5f,0.25f},model.embed("检验"));
        }finally{server.stop(0);}
    }
    @Test void rerankPreservesInputIndex(){
        var b=RestClient.builder();
        var server=MockRestServiceServer.bindTo(b).build();
        server.expect(requestTo("/api/v1/services/rerank/text-rerank/text-rerank"))
            .andExpect(jsonPath("$.parameters.top_n").value(1))
            .andExpect(jsonPath("$.input.documents[1]").value("乙"))
            .andRespond(withSuccess("""
                {"output":{"results":[{"index":1,"relevance_score":0.95}]},"request_id":"fixture"}
                """,MediaType.APPLICATION_JSON));
        var reranker=new Reranker(b.build(),"gte-rerank-v2");
        assertEquals(1,reranker.rank("乙",List.of("甲","乙"),1).get(0).index());
        server.verify();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={
        "[{\"index\":3,\"relevance_score\":0.9},{\"index\":1,\"relevance_score\":0.2}]",
        "[{\"index\":1,\"relevance_score\":0.9},{\"index\":1,\"relevance_score\":0.2}]",
        "[{\"relevance_score\":0.9},{\"index\":1,\"relevance_score\":0.2}]",
        "[{\"index\":0},{\"index\":1,\"relevance_score\":0.2}]",
        "[]"
    })
    void rejectsInvalidRerankIndex(String matches){
        var b=RestClient.builder();
        var server=MockRestServiceServer.bindTo(b).build();
        server.expect(anything()).andRespond(withSuccess("""
            {"output":{"results":%s}}
            """.formatted(matches),MediaType.APPLICATION_JSON));
        assertThrows(IllegalStateException.class,()->new Reranker(b.build(),"gte-rerank-v2").rank("甲",List.of("甲","乙"),2));
    }
    @Test void mineruSendsFixedLengthUtf8Json()throws Exception{
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var captured=new java.util.concurrent.CompletableFuture<byte[]>();
        server.createContext("/api/v4/file-urls/batch",exchange->{
            try(exchange){
                var body=exchange.getRequestBody().readAllBytes();
                var headers=exchange.getRequestHeaders();
                assertEquals("POST",exchange.getRequestMethod());
                assertEquals("application/json",headers.getFirst("Content-Type"));
                assertEquals(String.valueOf(body.length),headers.getFirst("Content-Length"));
                assertNull(headers.getFirst("Transfer-Encoding"));
                captured.complete(body);
                // Stop at the batch response so no upload or polling can occur.
                var response="{\"code\":-10002}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type","application/json");
                exchange.sendResponseHeaders(200,response.length);
                exchange.getResponseBody().write(response);
            }catch(Throwable failure){captured.completeExceptionally(failure);}
        });
        server.start();
        try{
            var api=RestClient.builder().baseUrl("http://127.0.0.1:"+server.getAddress().getPort()+"/api/v4")
                .requestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory()).build();
            assertThrows(IllegalStateException.class,()->new MineruClient(api).extract("模拟法规.pdf",new byte[]{1}));
            var payload=new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                captured.get(5,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals("模拟法规.pdf",payload.at("/files/0/name").asText());
            assertEquals("vlm",payload.path("model_version").asText());
            assertEquals("ch",payload.path("language").asText());
        }finally{server.stop(0);}
    }
    @Test void mineruRejectsApplicationError(){
        var b=RestClient.builder();
        var server=MockRestServiceServer.bindTo(b).build();
        server.expect(anything()).andRespond(withSuccess("""
            {"code":-1,"data":{"state":"done"}}
            """,MediaType.APPLICATION_JSON));
        assertThrows(IllegalStateException.class,()->new MineruClient(b.build()).task(UUID.randomUUID()));
        server.verify();
    }
    @Test void mineruTaskStatus(){
        var b=RestClient.builder().baseUrl("https://mineru.net/api/v4");
        var server=MockRestServiceServer.bindTo(b).build();
        UUID task=UUID.randomUUID();
        server.expect(requestTo("https://mineru.net/api/v4/extract/task/"+task))
            .andRespond(withSuccess("""
                {"code":0,"data":{"state":"running"}}
                """,MediaType.APPLICATION_JSON));
        assertEquals("running",new MineruClient(b.build()).task(task).path("state").asText());
        server.verify();
    }
}
