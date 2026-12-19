package cn.fishery.modules.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.ConsistencyLevel;
import io.milvus.v2.service.vector.request.QueryReq;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.security.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static cn.fishery.modules.knowledge.EvaluationService.*;
import static cn.fishery.modules.knowledge.HybridRetrieval.*;
import static cn.fishery.modules.knowledge.RetrievalMetrics.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit, offline R1 installation. No model credentials or evaluation API calls. */
@SpringBootTest
@ActiveProfiles("dev")
@EnabledIfSystemProperty(named="fishery.installR1",matches="true")
class OfficialCorpusIT {
    private static final String ORIGINAL="hyt_law_r1_261219";
    private static final LocalDate SNAPSHOT=LocalDate.of(2026,12,19);
    private static final LocalDate MEASURED=SNAPSHOT.plusDays(1);
    @Autowired Knowledge k;
    @Autowired DocumentFiles files;
    @Autowired PlatformTransactionManager manager;
    @Autowired LegalIndex index;
    @Autowired HybridRetrieval retrieval;
    @Autowired MilvusClientV2 milvus;

    private final Path root=Path.of(System.getProperty("fishery.r1Dir","")).toAbsolutePath().normalize();
    private final Map<Long,Long> parents=new HashMap<>(), children=new HashMap<>();
    private final Map<Long,Source> sources=new HashMap<>();
    private final List<Long> docs=new ArrayList<>();

    private byte[] checked(String name,String digest){
        Path path=root.resolve(name.replace('\\','/')).normalize();
        assertTrue(path.startsWith(root));
        try{
            byte[] bytes=Files.readAllBytes(path);
            assertEquals(digest,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),name);
            return bytes;
        }catch(IOException e){throw new UncheckedIOException(e);}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private JsonNode json(String path,String hash){
        return k.parse(new String(checked(path,hash),java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test void install(){
        String database=k.db.queryForObject("select database()",String.class);
        assertEquals(System.getProperty("fishery.r1Database"),database);
        assertTrue(Set.of("fishery_dev","fishery_r1_check").contains(database));
        assertEquals(database.equals("fishery_dev")?"legal_v1":"r1_check",index.collection());
        assertEquals("text-embedding-v4",retrieval.settings().embedding());
        var actor=k.user(()->System.getProperty("fishery.r1Actor","staff"),"manage");
        assertTrue(actor.can("knowledge:evaluate"));
        if(!k.rows("select id from evaluation_reference where id=1").isEmpty()){
            verifyInstalled();
            return;
        }
        JsonNode manifest=json("校核/来源清单.json","55ab5e8b552fca0c766e147835dea92b56ce4d0ddac854f6335996848bc80689");
        JsonNode clauses=json("校核/父块.json","3e0103a8ae278ae9af826a31b0a35b630ce32779ac0ca20922d1bf089ab6a1d6");
        JsonNode parts=json("校核/子块.json","cea43453301dccf2c6c7805c5efd66a6c7bd5d07212dcf8512b80fe78232989b");
        JsonNode questions=json("法规百题.json","5d8bd41bbfb4e4030d8e3dc6546174e07b4d87183c34ead73f29caafa6599fb3");
        JsonNode ranks=json("实验/ranks.json","41adfa9f7b4c0b24eab86a23cd4ac436bbc108d15a6b19a32befaf61b6f4cda0");
        JsonNode baseline=json("实验/M09复算.json","423c1e665222717d0c6364436052146b3e80eff5fd6e6875b67f9b7ea5da7742");
        index.prepare();
        new TransactionTemplate(manager).executeWithoutResult(tx->{
            for(var doc:manifest)installDocument(doc,clauses,parts,actor.id());
            assertEquals(31,docs.size());
            assertEquals(1228,parents.size());
            assertEquals(3152,children.size());
            var detail=benchmark(questions,ranks,baseline);
            k.db.update("insert into evaluation_reference(id,title,region,total,measured_on,detail) values(1,?,?,?,?,?)",
                detail.dataset().title(),detail.dataset().region(),detail.items().size(),MEASURED,k.encode(detail));
            k.audit.write(actor.id(),"DOC_IMPORT","HYT-R1",Map.of(),Map.of("docs",docs,"questions",100));
            verifyInstalled();
        });
    }

    private void verifyInstalled(){
        var snapshot=k.json.convertValue(k.parse(k.db.queryForObject(
            "select detail from evaluation_reference where id=1",String.class)),Detail.class);
        assertEquals(100,snapshot.items().size());
        assertEquals(100,snapshot.references().size());
        // MySQL JSON can round a double at the last decimal on readback.
        var computed=report(snapshot.items());
        assertEquals(100,computed.paired());
        assertEquals(4,snapshot.report().summary().size());
        for(var group:snapshot.report().summary()){
            var actual=computed.summary().get(group.method().ordinal());
            assertEquals(100,actual.scored());
            assertEquals(actual.method(),group.method());
            assertEquals(actual.mean().recall(),group.mean().recall(),1e-12);
            assertEquals(actual.mean().precision(),group.mean().precision(),1e-12);
            assertEquals(actual.mean().mrr(),group.mean().mrr(),1e-12);
            assertEquals(actual.mean().ndcg(),group.mean().ndcg(),1e-12);
        }
        assertEquals(computed.recallGainPoints(),snapshot.report().recallGainPoints(),1e-12);
        var labels=new HashSet<>(k.db.queryForList("""
            select c.id from chunk c join doc_version d on c.doc_id=d.id
            where d.doc_code like 'HYT-R1-%' and d.revision=1 and c.strategy='CLAUSE'
            """,Long.class));
        assertEquals(1228,labels.size());
        for(var q:snapshot.dataset().questions())assertTrue(labels.containsAll(q.gold()));
        var rows=k.rows("""
            select d.id,a.object_key,a.sha256 from doc_version d join attachment a on a.id=d.file_id
            join ingest_job j on j.doc_id=d.id where d.doc_code like 'HYT-R1-%' and d.revision=1
            and j.status='DONE' and j.stage='DONE'
            """);
        assertEquals(31,rows.size());
        int count=0;
        for(var row:rows){
            long id=((Number)row.get("id")).longValue();
            var pieces=k.db.query("select id,metadata,content from chunk where doc_id=? and strategy='CHILD'",
                (r,n)->new LegalIndex.Piece(r.getLong(1),k.parse(r.getString(2)).get("parent").asLong(),r.getString(3)),id);
            index.verify(id,pieces);
            count+=pieces.size();
            try{
                byte[] data=files.get(row.get("object_key").toString());
                assertEquals(row.get("sha256"),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)));
            }catch(Exception e){throw new IllegalStateException(e);}
        }
        assertEquals(3152,count);
    }

    record Vector(long parent,String content,float[] values){}
    private Map<Long,Vector> original(long doc){
        var rows=milvus.query(QueryReq.builder().collectionName(ORIGINAL).filter("doc_id == "+doc)
            .outputFields(List.of("id","parent_id","content","dense")).consistencyLevel(ConsistencyLevel.STRONG)
            .limit(8001L).build()).getQueryResults();
        var result=new HashMap<Long,Vector>();
        for(var row:rows){
            var fields=row.getEntity();
            long id=((Number)fields.get("id")).longValue();
            var vector=k.json.convertValue(fields.get("dense"),float[].class);
            assertNull(result.put(id,new Vector(((Number)fields.get("parent_id")).longValue(),
                fields.get("content").toString(),vector)));
        }
        return result;
    }

    private void installDocument(JsonNode d,JsonNode clauses,JsonNode parts,long actor){
        String no=d.get("id").asText(),code="HYT-R1-"+no,title=d.get("title").asText(),region=d.get("region").asText();
        String name=d.get("file").asText().replace('\\','/'),hash=d.get("sha256").asText();
        String key="documents/"+index.collection()+"/r1/"+hash;
        byte[] bytes=checked(name,hash);
        try{files.put(key,bytes);}catch(Exception e){throw new IllegalStateException(e);}
        k.db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)",
            key,Path.of(name).getFileName().toString(),hash,actor);
        String start=d.get("effectiveFrom").asText(SNAPSHOT.toString()),end=d.get("effectiveToExclusive").asText(null);
        k.db.update("""
            insert into doc_version(doc_code,title,region,revision,file_id,valid_from,valid_to,status)
            values(?,?,?,1,?,?,?,'PUBLISHED')
            """,code,title,region,k.id(),start,end);
        long doc=k.id(),originalId=d.get("docId").asLong();
        docs.add(doc);
        var vectors=original(originalId);
        var byId=new HashMap<Long,JsonNode>();
        Map<Long,String> locators=new HashMap<>();
        String sql="insert into chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata) values(?,?,?,?,?,?,?)";
        for(var p:clauses)if(no.equals(p.get("doc").asText())){
            long old=p.get("parent").asLong();
            int pos=byId.size()+1;
            var loc=k.encode(Map.of("paragraph",pos,"source",d.get("url"),"version",d.get("version"),
                "locator",p.get("locator"),"key",p.get("key")));
            k.db.update(sql,doc,"CLAUSE",pos,p.get("path").asText(),p.get("text").asText(),loc,"{}");
            assertNull(parents.put(old,k.id()));
            byId.put(old,p);
            locators.put(old,loc);
        }
        assertEquals(d.get("parents").asInt(),byId.size());
        var pieces=new ArrayList<LegalIndex.Piece>();
        var values=new ArrayList<float[]>();
        for(var c:parts)if(c.get("doc").asLong()==originalId){
            long old=c.get("id").asLong(),oldParent=c.get("parent").asLong(),parent=parents.get(oldParent);
            var p=byId.get(oldParent);
            String clause=p.get("path").asText(),text=p.get("text").asText(),part=c.get("content").asText();
            int from=c.get("start").asInt(),to=c.get("end").asInt();
            assertEquals(part,text.substring(from,to));
            var v=vectors.remove(old);
            assertEquals(oldParent,v.parent());
            assertEquals(part,v.content());
            String loc=k.encode(Map.of("start",from,"end",to));
            k.db.update(sql,doc,"CHILD",pieces.size()+1,clause,part,loc,k.encode(Map.of("parent",parent)));
            long child=k.id();
            assertNull(children.put(old,child));
            sources.put(child,new Source(doc,code,1,title,region,clause,child,parent,part,text,loc,locators.get(oldParent)));
            pieces.add(new LegalIndex.Piece(child,parent,part));
            values.add(v.values());
        }
        assertTrue(vectors.isEmpty());
        assertTrue(index.existing(doc,pieces.size()).isEmpty(),"Target collection already contains this document ID");
        index.write(new LegalIndex.Version(doc,1,region,start,end),pieces,values);
        var config=Map.of("split","HYT-R1","index",index.collection(),"model","text-embedding-v4","dimensions",1024,
            "source",d.get("url"),"scope",d.get("scope"),"snapshotStart",d.get("effectiveFrom").isNull());
        k.db.update("insert into ingest_job(doc_id,stage,status,config,counts) values(?,'DONE','DONE',?,?)",
            doc,k.encode(config),k.encode(Map.of("done",pieces.size(),"total",pieces.size())));
    }

    private List<Rank> route(JsonNode row,String method){
        var list=new ArrayList<Rank>();
        for(var r:row.get("ranks").get(method)){
            long child=children.get(r.get("child").asLong());
            list.add(new Rank(child,r.get("position").asInt(),r.get("score").asDouble()));
        }
        return list;
    }
    private Detail benchmark(JsonNode questions,JsonNode ranks,JsonNode baseline){
        var items=new ArrayList<Item>();
        var references=new ArrayList<Reference>();
        var settings=new Settings(ORIGINAL,"text-embedding-v4","gte-rerank-v2",20,60,10,5);
        assertEquals(100,questions.size());
        for(int n=0;n<questions.size();n++){
            var q=questions.get(n);
            var r=ranks.get(n);
            assertEquals(q.get("question"),r.get("question"));
            assertEquals(q.get("gold"),r.get("gold"));
            var gold=new ArrayList<Long>();
            for(var id:q.get("gold"))gold.add(Objects.requireNonNull(parents.get(id.asLong())));
            var input=new Question(q.get("question").asText(),gold);
            var result=new HybridRetrieval.Result(MEASURED,"湛江市",docs,ORIGINAL,settings.embedding(),settings.reranker(),
                route(r,"DENSE"),route(r,"BM25"),route(r,"RRF"),route(r,"RERANK"),List.of(),List.of(),Map.of("TOTAL",r.get("ms").asLong()));
            var item=evaluate(input,result,sources);
            for(var group:item.groups()){
                var expected=k.json.convertValue(baseline.get(group.method().name()).get(n),Score.class);
                assertEquals(expected,group.score(),"Original rank score mismatch: "+n);
            }
            items.add(item);
            references.add(new Reference(q.get("answer").asText(),q.get("source").asText(),q.get("url").asText().lines().toList()));
        }
        var data=new Dataset("海渔通法规百题 R1","湛江市",items.stream().map(Item::input).toList());
        var config=new Config(MEASURED,docs,"3e0103a8ae278ae9af826a31b0a35b630ce32779ac0ca20922d1bf089ab6a1d6",
            "5d8bd41bbfb4e4030d8e3dc6546174e07b4d87183c34ead73f29caafa6599fb3",settings,"parent-top5-v1");
        return new Detail(-1,"DONE",data,config,items,report(items),references);
    }
}
