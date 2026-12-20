package cn.fishery.modules.knowledge;

import cn.fishery.modules.knowledge.HybridRetrieval.Rank;
import cn.fishery.modules.knowledge.HybridRetrieval.Source;
import cn.fishery.modules.knowledge.LegalIndex.Hit;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.rag.Query;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:retrieval;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
class HybridRetrievalTest extends RetrievalFixture {
    @MockitoBean LegalIndex index;
    @MockitoBean EmbeddingModel model;
    @MockitoBean Reranker reranker;

    @Test void departureChecklistFindsDutiesOutsideOriginalTopHitsWithoutChangingEvaluation(){
        String q="渔船出海需要办理哪些证件？";
        var lease=new Hit(901,clause(901,"全国","光船租赁登记应提交证书"),.9);
        var check=new Hit(902,clause(902,"湛江市","出航前检查相关证件携带齐全"),.8);
        var carry=new Hit(903,clause(903,"全国","国籍证书必须随船携带"),.7);
        var issue=new Hit(904,clause(904,"湛江市","按规定办理登记证书，并确保证件齐全、有效。"),.8);
        var other=new Hit(905,clause(905,"其他市","出航前核对证件"),.9);
        when(index.dense(any(),any())).thenReturn(List.of(lease));
        when(index.sparse(any(),any())).thenReturn(List.of(other,issue,check,carry));
        when(index.sparse(any(),eq(q))).thenReturn(List.of(lease));
        when(reranker.rank(any(),any(),anyInt())).thenThrow(new IllegalStateException());
        assertEquals(Set.of(902L,903L,904L),retrieval.search(q,"湛江市").sources().stream()
            .map(Source::doc).collect(java.util.stream.Collectors.toSet()));
        assertEquals(901,retrieval.search(q,"湛江市",new HashMap<>(),(day,docs)->{}).sources().get(0).doc());
        assertEquals(901,retrieval.search("渔船出海前办理光船租赁登记需要哪些证件？","湛江市").sources().get(0).doc());
    }

    @Test void zhanjiangIncludesProvinceWithoutExposingCityToOtherScopes(){
        var national=new Hit(901,clause(901,"全国","全国条款"),.8);
        var province=new Hit(902,clause(902,"广东省","省级条款"),.7);
        var city=new Hit(903,clause(903,"湛江市","市级条款"),.6);
        clause(904,"阳江市","其他城市");
        assertEquals(List.of(901L),retrieval.versions(today,"全国"));
        assertEquals(List.of(901L,902L),retrieval.versions(today,"广东"));
        var ids=List.of(901L,902L,903L);
        when(index.dense(eq(ids),any())).thenReturn(List.of(national,province,city));
        when(index.sparse(ids,question)).thenReturn(List.of());
        when(reranker.rank(any(),any(),eq(5))).thenThrow(new IllegalStateException());
        assertEquals(ids,retrieval.search(question,"湛江").sources().stream().map(Source::doc).toList());
    }

    @Test void emptyOrInvalidDoesNotCallVendors(){
        assertThrows(IllegalArgumentException.class,()->retrieval.search("  ",null));
        assertThrows(IllegalArgumentException.class,()->retrieval.search("测".repeat(2001),null));
        assertTrue(retrieval.search(question,null).sources().isEmpty());
        verifyNoInteractions(model,reranker);
        verify(index,never()).sparse(any(),any());
    }

    @Test void scopeAndRerankCutover(){
        var a=new Hit(901,clause(901,"全国","条款甲"),.1);
        var b=new Hit(902,clause(902,"浙江","条款乙"),.8);
        clause(903,"福建","异地");
        clause(904,"全国","失效");
        clause(905,"全国","未来");
        clause(906,"全国","停用");
        clause(907,"全国","未完成");
        db.update("update doc_version set valid_to=? where id=904",today);
        db.update("update doc_version set valid_from=? where id=905",today.plusDays(1));
        db.update("update doc_version set status='DISABLED' where id=906");
        db.update("update ingest_job set status='FAILED' where doc_id=907");
        var ids=List.of(901L,902L);
        when(index.dense(eq(ids),any())).thenReturn(List.of(a,b));
        when(index.sparse(ids,question)).thenReturn(List.of(b,a));
        when(reranker.rank(question,List.of("条款甲","条款乙"),5)).thenAnswer(call->{
            db.update("update doc_version set status='DISABLED' where id=902");
            return List.of(new Reranker.Match(1,.95),new Reranker.Match(0,.6));
        });
        var result=retrieval.search(question,"浙江");
        assertEquals(ids,result.versions());
        assertEquals(9011,result.fused().get(0).child());
        assertEquals(1d/61+1d/62,result.fused().get(0).score());
        assertEquals(9021,result.reranked().get(0).child());
        assertEquals(List.of("STALE_HITS"),result.warnings());
        assertEquals(1,result.sources().size());
        assertEquals(901,result.sources().get(0).doc());
    }

    @Test void sparseFallbackAndParentDeduplication(){
        var a=new Hit(901,clause(901,"全国","检查救生衣"),3);
        var b=new Hit(901,child(901,2,"救生衣",2),2);
        when(model.embed(question)).thenThrow(new IllegalStateException());
        when(index.sparse(List.of(901L),question)).thenReturn(List.of(a,a,b));
        when(reranker.rank(any(),any(),anyInt())).thenThrow(new IllegalStateException());
        var result=retrieval.search(question,null);
        assertEquals(List.of("DENSE_UNAVAILABLE","RERANK_UNAVAILABLE"),result.warnings());
        assertEquals(2,result.bm25().size());
        assertEquals(1,result.sources().size());
        assertEquals(9011,result.sources().get(0).child());
        var documents=retrieval.retrieve(new Query(question));
        assertEquals("检查救生衣",documents.get(0).getText());
        assertEquals("9010",documents.get(0).getId());
    }

    @Test void bothRoutesOffline(){
        clause(901,"全国","条款");
        when(index.dense(any(),any())).thenThrow(new IllegalStateException());
        when(index.sparse(any(),any())).thenThrow(new IllegalStateException());
        var result=retrieval.search(question,null);
        assertTrue(result.sources().isEmpty());
        assertTrue(result.warnings().contains("RETRIEVAL_UNAVAILABLE"));
        verifyNoInteractions(reranker);
    }

    @Test void staleTextIsNeverSentToReranker(){
        clause(901,"全国","条款");
        var wrong=new Hit(901,new LegalIndex.Piece(9011,9010,"历史内容"),.8);
        when(index.dense(any(),any())).thenReturn(List.of(wrong));
        when(index.sparse(any(),any())).thenThrow(new IllegalStateException());
        var result=retrieval.search(question,null);
        assertEquals(List.of("BM25_UNAVAILABLE","STALE_HITS"),result.warnings());
        assertTrue(result.sources().isEmpty());
        verifyNoInteractions(reranker);
    }

    @Test void topTenThenFiveWithoutRerank(){
        var hits=IntStream.range(901,913).mapToObj(i->new Hit(i,clause(i,"全国","模拟"+i),.5)).toList();
        when(index.dense(any(),any())).thenReturn(hits);
        when(index.sparse(any(),any())).thenThrow(new IllegalStateException());
        when(reranker.rank(any(),any(),anyInt())).thenThrow(new IllegalStateException());
        var result=retrieval.search(question,null);
        assertEquals(10,result.fused().size());
        assertEquals(new Rank(9101,10,1d/70),result.fused().get(9));
        assertEquals(5,result.sources().size());
    }
}
