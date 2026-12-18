package cn.fishery.modules.knowledge;

import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.collection.request.DropCollectionReq;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import static org.junit.jupiter.api.Assertions.*;

// Explicit opt-in only. Uses paid embedding and reranking with synthetic content.
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:retrieval_live;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
class HybridRetrievalIT extends RetrievalFixture {
    static final String NAME="probe_"+UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource static void collection(DynamicPropertyRegistry registry){
        registry.add("fishery.milvus.collection",()->NAME);
    }
    @Autowired LegalIndex index;
    @Autowired EmbeddingModel model;
    @Autowired MilvusClientV2 client;

    @Test void realHybridSearch(){
        assertEquals(NAME,index.collection());
        var pieces=List.of(clause(901,"全国","出航前检查救生衣数量和完好情况。"),
            clause(902,"全国","靠港时应登记到港时间。"),clause(903,"浙江","出航前如何检查救生衣？"));
        var vectors=model.embed(pieces.stream().map(LegalIndex.Piece::content).toList());
        try{
            index.prepare();
            for(int i=0;i<pieces.size();i++){
                index.write(new LegalIndex.Version(901+i,1,i==2?"浙江":"全国",today.toString(),null),
                    List.of(pieces.get(i)),List.of(vectors.get(i)));
            }
            var candidates=new HashMap<Long,HybridRetrieval.Source>();
            var result=retrieval.search(question,null,candidates,(date,docs)->assertEquals(List.of(901L,902L),docs));
            assertEquals(List.of(),result.warnings());
            assertEquals(2,result.dense().size());
            assertFalse(result.bm25().isEmpty());
            assertFalse(result.dense().stream().anyMatch(r->r.child()==9031));
            assertFalse(result.bm25().stream().anyMatch(r->r.child()==9031));
            assertEquals(2,result.reranked().size());
            assertEquals(9010,result.sources().get(0).parent());
            var item=RetrievalMetrics.evaluate(new RetrievalMetrics.Question(question,List.of(9010L)),result,candidates);
            assertEquals(4,item.groups().size());
            for(var group:item.groups()){
                assertTrue(group.error().isEmpty());
                assertEquals(1.0,group.score().recall());
            }
        }finally{
            client.dropCollection(DropCollectionReq.builder().collectionName(NAME).build());
        }
    }
}
