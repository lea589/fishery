package cn.fishery.modules.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.collection.request.*;
import io.minio.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// Opt-in local integration test: real middleware and HTTP, no vendor requests.
class M09AcceptanceIT extends AcceptanceFlow {
    @MockitoBean MineruClient parser;
    @MockitoBean EmbeddingModel embedding;
    @MockitoBean Reranker reranker;
    @MockitoBean LegalAnswer answer;
    @MockitoBean ChatClient model;

    @BeforeEach void localModels()throws Exception{
        when(parser.extract(anyString(),any())).thenReturn(article(1),article(2));
        var vector=new float[1024];
        vector[0]=1;
        when(embedding.embed(anyList())).thenReturn(List.of(vector));
        when(embedding.embed(anyString())).thenReturn(vector);
        when(reranker.rank(any(),any(),anyInt())).thenReturn(List.of(new Reranker.Match(0,.97)));
        when(answer.stream(any(),any())).thenAnswer(i->{
            List<HybridRetrieval.Source> sources=i.getArgument(1);
            return Flux.just(sources.get(0).text()+" [","1]\n");
        });
    }
}

@ActiveProfiles("test")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.config.import=optional:file:${user.home}/.fishery/m09.properties",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
abstract class AcceptanceFlow {
    static final String nonce=UUID.randomUUID().toString().replace("-","");
    static final String bucket="accept-"+nonce,collection="accept_"+nonce;
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry config){
        config.add("spring.datasource.url",()->"jdbc:h2:mem:"+nonce+";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        config.add("fishery.milvus.collection",()->collection);
        config.add("fishery.minio.bucket",()->bucket);
    }
    @Autowired Knowledge k;
    @Autowired ChatStore store;
    @Autowired Documents documents;
    @Autowired LegalIndex index;
    @Autowired Ingestion jobs;
    @Autowired MinioClient minio;
    @Autowired MilvusClientV2 milvus;
    @Autowired StringRedisTemplate redis;
    @Autowired BCryptPasswordEncoder encoder;
    @LocalServerPort int port;
    final java.security.Principal staff=()->"staff",owner=()->"owner";
    final HttpClient http=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
    String token;
    String password=UUID.randomUUID().toString();

    @BeforeEach void setup(){
        assertEquals(collection,index.collection());
        assertNotNull(k.db.queryForObject("select h2version()",String.class));
        int id=190;
        for(var permission:List.of("knowledge:manage","knowledge:chat","knowledge:evaluate")){
            k.db.update("insert into permission(id,code,name) values(?,?,?)",id,permission,permission);
            k.db.update("insert into role_permission(role_id,permission_id) values(1,?)",id);
            if(permission.equals("knowledge:chat"))k.db.update("insert into role_permission(role_id,permission_id) values(2,?)",id);
            id++;
        }
        k.db.update("update account set password_hash=? where login='staff'",encoder.encode(password));
    }

    static String article(int revision){
        return "第一条 模拟出航前，应检查"+(revision==1?"红色":"蓝色")+"救生衣。";
    }
    static byte[] docx(int revision)throws IOException{
        var out=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(out)){
            var entries=Map.of("[Content_Types].xml","""
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                </Types>""","_rels/.rels","""
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                </Relationships>""","word/document.xml","""
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body><w:p><w:r><w:t>%s</w:t></w:r></w:p></w:body></w:document>""".formatted(article(revision)));
            for(var e:entries.entrySet()){
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
    long publish(int revision)throws Exception{
        var bytes=docx(revision);
        var file=new MockMultipartFile("file","test.docx","application/octet-stream",bytes);
        var form=new Documents.Upload("TEST","模拟出航规则","全国",revision,LocalDate.of(2020+revision,1,1),null,file);
        long id=((Number)documents.upload(staff,form).data()).longValue();
        assertArrayEquals(bytes,documents.file(staff,id).getBody());
        assertThrows(ResponseStatusException.class,()->documents.file(owner,id));
        jobs.runNext();
        for(int i=0;i<540;i++){
            var state=k.db.queryForObject("select status from ingest_job where doc_id=?",String.class,id);
            if("DONE".equals(state))break;
            if("FAILED".equals(state))fail(k.db.queryForObject("select error_text from ingest_job where doc_id=?",String.class,id));
            Thread.sleep(1000);
        }
        assertEquals("PUBLISHED",k.db.queryForObject("select status from doc_version where id=?",String.class,id));
        assertEquals(collection,k.parse(k.db.queryForObject("select config from ingest_job where doc_id=?",
            String.class,id)).path("index").asText());
        return id;
    }
    HttpRequest.Builder request(String path){
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/"+path)).timeout(Duration.ofSeconds(185));
    }
    String send(HttpRequest.Builder req,int expected)throws Exception{
        var res=http.send(req.build(),HttpResponse.BodyHandlers.ofString(UTF_8));
        assertEquals(expected,res.statusCode());
        return res.body();
    }
    JsonNode get(String path)throws Exception{
        return k.parse(send(request(path),200)).path("data");
    }
    String post(String path,Object input)throws Exception{
        return send(request(path).header("X-CSRF-TOKEN",token).header("Content-Type","application/json")
            .header("Idempotency-Key",UUID.randomUUID().toString()).POST(HttpRequest.BodyPublishers.ofString(k.encode(input))),200);
    }
    void login()throws Exception{
        token=get("csrf").path("token").asText();
        send(request("sessions").header("X-CSRF-TOKEN",token).header("Content-Type","application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("username=staff&password="+password)),200);
        token=get("csrf").path("token").asText();
        send(request("chat/sessions").POST(HttpRequest.BodyPublishers.ofString("{}")),403);
    }
    String ask(long session,String question)throws Exception{
        String stream=post("chat/stream",Map.of("sessionId",session,"question",question));
        int previous=-1;
        for(var event:List.of("meta","delta","sources","done")){
            int at=stream.indexOf("event:"+event);
            assertTrue(at>previous,"Missing or unordered "+event);
            previous=at;
        }
        return stream;
    }

    @Test void lifecycle()throws Exception{
        var key="fishery:m09:accept:"+nonce;
        redis.opsForValue().set(key,"ok",Duration.ofSeconds(30));
        try{assertEquals("ok",redis.opsForValue().get(key));}finally{redis.delete(key);}
        login();
        long session=k.parse(post("chat/sessions",Map.of())).path("data").asLong();
        long first=publish(1);
        String question="按模拟规则，出航前要检查什么颜色的救生衣？";
        assertTrue(ask(session,question).contains("红色"));
        long second=publish(2);
        var updated=ask(session,question);
        assertTrue(updated.contains("蓝色"));
        assertFalse(updated.contains("红色"));
        var history=get("chat/sessions/"+session);
        assertEquals(first,history.at("/0/sources/0/doc").asLong());
        assertEquals(second,history.at("/1/sources/0/doc").asLong());
        for(var turn:history)assertTrue(turn.path("answer").asText().contains("[1]"),"No validated citation");
        assertTrue(history.at("/0/answer").asText().contains("红色"));
        assertTrue(history.at("/1/answer").asText().contains("蓝色"));
        assertThrows(ResponseStatusException.class,()->store.history(owner,session));
        long parent=history.at("/1/sources/0/parent").asLong();
        long run=k.parse(post("evaluations",Map.of("title","验收","region","全国","questions",
            List.of(Map.of("question",question,"gold",List.of(parent)))))).path("data").asLong();
        JsonNode detail=get("evaluations/"+run);
        for(int i=0;i<180&&detail.path("status").asText().equals("RUNNING");i++){
            Thread.sleep(500);
            detail=get("evaluations/"+run);
        }
        assertEquals("DONE",detail.path("status").asText());
        assertEquals(4,detail.at("/report/summary").size());
        for(var group:detail.at("/report/summary")){
            assertEquals(0,group.path("failed").asInt());
            assertEquals(1,group.at("/mean/recall").asDouble());
        }
        documents.action(staff,second,new Documents.Change("DISABLE",1));
        assertTrue(ask(session,question).contains("未找到适用"));
        assertThrows(ResponseStatusException.class,()->documents.action(staff,second,new Documents.Change("DELETE",2)));
        var business=ask(session,"粤湛渔02118的船舶档案");
        assertTrue(business.contains("event:facts"));
        assertTrue(business.contains("南海星号"));
        assertFalse(ask(session,"粤阳渔02128的船舶档案").contains("event:facts"));
    }

    @AfterEach void clean()throws Exception{
        try{
            if(milvus.hasCollection(HasCollectionReq.builder().collectionName(collection).build()))
                milvus.dropCollection(DropCollectionReq.builder().collectionName(collection).build());
        }finally{
            if(minio.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())){
                for(var row:minio.listObjects(ListObjectsArgs.builder().bucket(bucket).recursive(true).build()))
                    minio.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(row.get().objectName()).build());
                minio.removeBucket(RemoveBucketArgs.builder().bucket(bucket).build());
            }
        }
    }
}
