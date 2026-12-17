package cn.fishery.modules.knowledge;

import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.minio.MinioClient;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods=false)
class KnowledgeClients {
    // Do not open external connections on startup. Other modules work independently.
    @Bean @Lazy
    MinioClient documentsClient(@Value("${fishery.minio.endpoint}") String endpoint,
                                @Value("${fishery.minio.access-key}") String access,
                                @Value("${fishery.minio.secret-key}") String secret){
        if(access.isBlank()||secret.isBlank())throw new IllegalStateException("MinIO credentials required");
        var client=MinioClient.builder().endpoint(endpoint).credentials(access,secret).build();
        client.setTimeout(5000,30000,30000);
        return client;
    }

    @Bean(destroyMethod="close") @Lazy
    MilvusClientV2 milvusClient(@Value("${fishery.milvus.host}") String host,
                                @Value("${fishery.milvus.port}") int port){
        var client=new MilvusClientV2(ConnectConfig.builder().uri("http://"+host+":"+port).connectTimeoutMs(5000).build());
        client.retryConfig(io.milvus.v2.client.RetryConfig.builder().maxRetryTimes(3).maxRetryTimeoutMs(10000).build());
        return client;
    }

    private RestClient.Builder http(){
        var transport=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory=new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder().requestFactory(factory);
    }

    @Bean @Lazy @ConditionalOnProperty(name="DEEPSEEK_API_KEY")
    ChatClient knowledgeChat(@Value("${DEEPSEEK_API_KEY}") String key,@Value("${fishery.ai.model}") String model){
        return chat(DeepSeekApi.builder().apiKey(key).restClientBuilder(http()).build(),model);
    }

    ChatClient chat(DeepSeekApi api,String model){
        var chat=DeepSeekChatModel.builder().deepSeekApi(api)
            .defaultOptions(DeepSeekChatOptions.builder().model(model).build())
            .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build();
        return ChatClient.create(chat);
    }

    static class DashScopeConfigured implements Condition {
        static String key(Environment env){
            String primary=env.getProperty("DASHSCOPE_API_KEY","");
            return (primary.isBlank()?env.getProperty("ali_api",""):primary).strip();
        }
        @Override public boolean matches(ConditionContext context,AnnotatedTypeMetadata metadata){
            return !key(context.getEnvironment()).isEmpty();
        }
    }

    @Bean @Lazy @Conditional(DashScopeConfigured.class)
    EmbeddingModel legalEmbedding(Environment environment,
            @Value("${fishery.ai.dashscope-url}") String url,@Value("${fishery.ai.embedding}") String name,
            @Value("${fishery.ai.dimensions}") int dimensions){
        var api=OpenAiApi.builder().baseUrl(url).apiKey(DashScopeConfigured.key(environment)).restClientBuilder(http())
            .embeddingsPath("/compatible-mode/v1/embeddings").build();
        var options=OpenAiEmbeddingOptions.builder().model(name).dimensions(dimensions).build();
        return new OpenAiEmbeddingModel(api,MetadataMode.NONE,options,RetryTemplate.builder().maxAttempts(1).build());
    }

    @Bean @Lazy @Conditional(DashScopeConfigured.class)
    Reranker reranker(Environment environment,@Value("${fishery.ai.dashscope-url}") String url,
                      @Value("${fishery.ai.rerank}") String model){
        return new Reranker(http().baseUrl(url).defaultHeaders(h->h.setBearerAuth(DashScopeConfigured.key(environment))).build(),model);
    }

    @Bean @Lazy @ConditionalOnProperty(name="MINERU_API_TOKEN")
    MineruClient mineru(@Value("${MINERU_API_TOKEN}") String token){
        return new MineruClient(http().baseUrl("https://mineru.net/api/v4").defaultHeaders(h->h.setBearerAuth(token)).build());
    }
}
