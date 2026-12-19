package cn.fishery.modules.knowledge;

import java.security.Principal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.knowledge.RetrievalMetrics.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:evaluate;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
@Transactional(propagation=Propagation.NOT_SUPPORTED)
class EvaluationTest extends RetrievalFixture {
    @Autowired Knowledge k;
    @Autowired EvaluationService service;
    @MockitoBean EmbeddingModel model;
    @MockitoBean LegalIndex index;
    @MockitoBean Reranker rerank;
    final Principal staff=()->"staff",west=()->"west",owner=()->"owner";
    final String data="""
        {"title":"模拟评测","region":"全国","questions":[
          {"question":"救生衣","gold":[9010,9020]},{"question":"无依据问题","gold":[]}]}
        """;

    @BeforeEach void setup(){
        db.update("delete from evaluation_reference");
        db.update("delete from evaluation_item");
        db.update("delete from evaluation_run");
        db.update("delete from chunk");
        db.update("delete from ingest_job");
        db.update("delete from doc_version");
        db.update("merge into permission(id,code,name) key(id) values(172,'knowledge:evaluate','评测')");
        db.update("delete from role_permission where permission_id=172");
        db.update("insert into role_permission(role_id,permission_id) values(1,172)");
        var a=new LegalIndex.Hit(901,clause(901,"全国","检查救生衣"),.5);
        var b=new LegalIndex.Hit(901,child(901,2,"救生衣",2),.4);
        var c=new LegalIndex.Hit(902,clause(902,"全国","检查数量"),.8);
        when(index.collection()).thenReturn("sample");
        when(index.dense(any(),any())).thenReturn(List.of(a,b));
        when(index.sparse(any(),eq("救生衣"))).thenReturn(List.of(c,a));
        when(rerank.rank(eq("救生衣"),any(),eq(5))).thenReturn(List.of(
            new Reranker.Match(2,.97),new Reranker.Match(0,.88),new Reranker.Match(1,.66)));
        when(rerank.rank(eq("无依据问题"),any(),eq(5))).thenThrow(new IllegalStateException());
    }
    EvaluationService.Detail waitFor(long id)throws Exception{
        for(int i=0;i<150;i++){
            var d=service.detail(staff,id);
            if(!d.status().equals("RUNNING"))return d;
            Thread.sleep(30);
        }
        throw new AssertionError("timeout");
    }
    @Test void fourGroupsAndPairedGain()throws Exception{
        long id=service.start(staff,k.parse(data),null);
        var d=waitFor(id);
        assertEquals("DONE",d.status());
        assertEquals(2,d.items().size());
        var report=d.report();
        assertEquals(50.0,report.recallGainPoints());
        assertEquals(1,report.paired());
        var dense=report.summary().get(1);
        assertEquals(.5,dense.mean().recall());
        assertEquals(.2,dense.mean().precision());
        assertEquals(1,report.summary().get(0).empty());
        assertEquals(1,report.summary().get(3).failed());
        assertEquals(2,d.items().get(0).groups().get(1).top().size());
        assertEquals(List.of(9010L),d.items().get(0).groups().get(1).parents());
        verify(index,times(2)).sparse(any(),any());
        assertThrows(ResponseStatusException.class,()->service.detail(west,id));
        assertThrows(ResponseStatusException.class,()->service.start(west,null,id));
        assertThrows(ResponseStatusException.class,()->service.list(owner));
        var repeat=waitFor(service.start(staff,null,id));
        assertEquals(d.config(),repeat.config());
        db.update("update chunk set content='调整' where id=9011");
        assertThrows(ResponseStatusException.class,()->service.start(staff,null,id));
        assertEquals(d,service.detail(staff,id));
    }
    @Test void referenceVisibleOnlyToEvaluatorsAndNeverMutable()throws Exception{
        var original=waitFor(service.start(staff,k.parse(data),null));
        var snapshot=new EvaluationService.Detail(-1,"DONE",original.dataset(),original.config(),
            original.items(),original.report(),List.of());
        db.update("insert into evaluation_reference values(1,'共享快照','全国',2,current_date,?)",k.encode(snapshot));
        assertEquals(1,service.list(west).size());
        assertEquals(snapshot,service.detail(west,-1));
        assertThrows(ResponseStatusException.class,()->service.detail(owner,-1));
        assertThrows(ResponseStatusException.class,()->service.cancel(staff,-1));
        assertThrows(ResponseStatusException.class,()->service.start(west,null,-1L));
        assertEquals(snapshot,service.detail(staff,-1));
    }

    @Test void rankingMath(){
        var score=score(List.of(8L,7L,9L),List.of(7L,9L));
        assertEquals(.5,score.mrr());
        assertEquals(.4,score.precision());
        assertEquals((1/Math.log(3)+1/Math.log(4))/(1/Math.log(2)+1/Math.log(3)),score.ndcg(),1e-10);
        assertNull(score(List.of(),List.of()));
        assertEquals(0,score(List.of(),List.of(7L)).recall());
    }
    @Test void validatesBeforeBilling(){
        for(var invalid:List.of("9011","-1","1.5","9010,9010","999")){
            assertThrows(ResponseStatusException.class,()->service.start(staff,k.parse(data.replace("9010",invalid)),null));
        }
        assertThrows(ResponseStatusException.class,()->service.start(staff,k.parse(data.replace("无依据问题","救生衣")),null));
        assertEquals(1,service.clauses(staff,"全国","救生衣").size());
        verifyNoInteractions(model,rerank);
    }
    @Test void singleFlightAndStop()throws Exception{
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        when(model.embed("救生衣")).thenAnswer(i->{entered.countDown();release.await(5,java.util.concurrent.TimeUnit.SECONDS);return new float[1024];});
        long id=service.start(staff,k.parse(data),null);
        try{
            assertTrue(entered.await(4,java.util.concurrent.TimeUnit.SECONDS));
            assertThrows(ResponseStatusException.class,()->service.start(staff,k.parse(data),null));
            assertThrows(ResponseStatusException.class,()->service.cancel(west,id));
            service.cancel(staff,id);
        }finally{release.countDown();}
        var d=waitFor(id);
        assertEquals("CANCELLED",d.status());
        assertNull(d.report());
    }
    @Test void failedDenseCannotMasqueradeAsHybrid()throws Exception{
        when(model.embed(anyString())).thenThrow(new IllegalStateException());
        var d=waitFor(service.start(staff,k.parse(data),null));
        assertEquals(2,d.report().summary().get(2).failed());
        assertEquals(1,d.report().summary().get(0).scored());
        assertNull(d.report().recallGainPoints());
        verifyNoInteractions(rerank);
    }
    @Test void revokedMidQuestionDoesNotRerank()throws Exception{
        when(model.embed("救生衣")).thenAnswer(i->{
            db.update("delete from role_permission where permission_id=172");
            return new float[1024];
        });
        var id=service.start(staff,k.parse(data),null);
        for(int i=0;i<100&&"RUNNING".equals(db.queryForObject(
            "select status from evaluation_run where id=?",String.class,id));i++)Thread.sleep(30);
        assertEquals("FAILED",db.queryForObject("select status from evaluation_run where id=?",String.class,id));
        assertThrows(ResponseStatusException.class,()->service.detail(staff,id));
        verifyNoInteractions(rerank);
    }
    @Test void changingCorpusInvalidatesWholeRun()throws Exception{
        when(model.embed("救生衣")).thenAnswer(i->{
            db.update("update doc_version set status='DISABLED' where id=902");
            return new float[1024];
        });
        var d=waitFor(service.start(staff,k.parse(data),null));
        assertEquals("FAILED",d.status());
        assertNull(d.report());
        verify(model,never()).embed("无依据问题");
    }
}
