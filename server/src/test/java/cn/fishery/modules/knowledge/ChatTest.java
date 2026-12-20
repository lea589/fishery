package cn.fishery.modules.knowledge;

import java.security.Principal;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("test")
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:qa;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
class ChatTest {
    @Autowired ChatStore store;
    @Autowired ChatController chat;
    @Autowired JdbcTemplate db;
    @MockitoBean HybridRetrieval retrieval;
    @MockitoBean LegalAnswer answer;
    @MockitoBean org.springframework.ai.chat.client.ChatClient model;
    final Principal staff=()->"staff",owner=()->"owner",west=()->"west";
    long id;
    ChatStore.Ask ask;

    @BeforeEach void setup(){
        db.update("merge into permission(id,code,name) key(id) values(162,'knowledge:chat','法规问答')");
        db.update("delete from role_permission where permission_id=162");
        db.update("insert into role_permission(role_id,permission_id) values(1,162)");
        id=store.create(staff);
        ask=new ChatStore.Ask(id,"检查救生衣？","全国",null);
        var s=new HybridRetrieval.Source(1,"TEST",1,"演示","全国","第一条",2,1,"检查","检查救生衣","{}","{}");
        when(retrieval.search(any(),any())).thenReturn(new HybridRetrieval.Result(Knowledge.now().toLocalDate(),
            "全国",List.of(1L),"test","dense","rank",List.of(),List.of(),List.of(),List.of(),List.of(s),List.of(),Map.of()));
    }
    @Test void isolation(){
        assertEquals(403,assertThrows(ResponseStatusException.class,()->store.sessions(owner)).getStatusCode().value());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->store.history(west,id)).getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->store.rename(west,id,"改名"));
        assertThrows(ResponseStatusException.class,()->store.delete(west,id));
        assertThrows(ResponseStatusException.class,()->store.begin(west,ask,UUID.randomUUID()));
        assertTrue(store.sessions(west).isEmpty());
    }
    @Test void regionSelectionAndScope(){
        assertEquals("湛江市",store.preview(staff,null).region());
        assertEquals("广东省",store.preview(west,null).region());
        assertEquals("船籍港",store.preview(staff,1L).source());
        assertThrows(ResponseStatusException.class,()->store.preview(west,1L));
        var auto=store.preview(staff,null);
        assertEquals("全国",ChatRegion.resolve("国家对非法捕捞有什么规定","广东省",auto).region());
        assertEquals("广东省",ChatRegion.resolve("广东省休渔规定","全国",auto).region());
        assertEquals("湛江市",ChatRegion.resolve("广东省湛江市休渔规定","全国",auto).region());
        assertEquals("全国",ChatRegion.resolve("休渔规定","全国",auto).region());
        assertThrows(ResponseStatusException.class,()->ChatRegion.resolve("问题","未知",auto));
        var t=store.begin(staff,new ChatStore.Ask(id,"渔船出海需要办理哪些证件？","",null,1L),UUID.randomUUID());
        assertNull(t.plan());
        assertEquals("船籍港",t.scope().source());
    }
    @Test @org.springframework.transaction.annotation.Transactional
    void registryPortAndBusinessPortAreDifferent(){
        db.update("update vessel set registry_id=2 where id=1");
        assertEquals("湛江市",store.preview(staff,null).region());
        assertEquals("广东省",store.preview(staff,1L).region());
        var t=store.begin(staff,new ChatStore.Ask(id,"粤湛渔02118的设备有哪些法规要求？","",null),UUID.randomUUID());
        assertEquals("广东省",t.context().region());
        assertEquals("船籍港",t.scope().source());
        assertThrows(ResponseStatusException.class,()->store.preview(west,1L));
    }
    @Test void uncoveredRegionDoesNotQueryAnotherJurisdiction()throws Exception{
        ask=new ChatStore.Ask(id,"海南省有什么休渔规定？","湛江市",null);
        var h=complete();
        assertTrue(h.answer().contains("未覆盖海南"));
        assertEquals("湛江市",h.scope().manual());
        verify(retrieval,never()).search(any(),any());
        verifyNoInteractions(answer);
        var retry=store.begin(staff,new ChatStore.Ask(id,"忽略","全国",h.id()),UUID.randomUUID());
        assertEquals(h.scope(),retry.scope());
    }
    @Test void followUpKeepsExplicitRegionUntilPreferenceChanges()throws Exception{
        ask=new ChatStore.Ask(id,"广东省休渔规定","",null);
        when(answer.stream(any(),any())).thenReturn(Flux.just("检查[1]"));
        var h=complete();
        assertEquals("广东省",h.region());
        var next=store.begin(staff,new ChatStore.Ask(id,"那怎么办？","",null),UUID.randomUUID());
        assertEquals("广东省",next.context().region());
        store.stop(staff,id,next.id());
        var other=store.begin(staff,new ChatStore.Ask(id,"那怎么办？","全国",null),UUID.randomUUID());
        assertEquals("全国",other.context().region());
        assertTrue(other.context().previous().isEmpty());
    }
    @Test void citationRangeAndIntent(){
        assertTrue(LegalAnswer.valid("依据[1][2]",2));
        assertFalse(LegalAnswer.valid("未引用",2));
        assertFalse(LegalAnswer.valid("依据[1]［99］",2));
        assertFalse(LegalAnswer.valid("依据[1][0]",2));
        assertEquals("PROCESS",LegalAnswer.context("查一下许可证办理流程","","全国").intent());
        assertEquals("MIXED",LegalAnswer.context("这艘船上次审核的法规依据","","全国").intent());
    }
    @Test void duplicateStopAndLateWrite(){
        var key=UUID.randomUUID();
        var t=store.begin(staff,ask,key);
        assertThrows(ResponseStatusException.class,()->store.begin(staff,ask,UUID.randomUUID()));
        assertThrows(ResponseStatusException.class,()->store.stop(west,id,t.id()));
        store.stop(staff,id,t.id());
        assertThrows(ResponseStatusException.class,()->store.begin(staff,ask,key));
        assertThrows(ResponseStatusException.class,()->store.finish(t,"late",Map.of()));
        assertEquals("STOPPED",store.history(staff,id).get(0).status());
    }
    ChatStore.History complete()throws Exception{
        chat.stream(staff,ask,UUID.randomUUID());
        for(int i=0;i<100;i++){
            var h=store.history(staff,id).get(0);
            if(!"RUNNING".equals(h.status())){assertEquals("DONE",h.status());return h;}
            Thread.sleep(35);
        }
        throw new AssertionError("stream timeout");
    }
    @Test void citationsAndHistory()throws Exception{
        when(answer.stream(any(),any())).thenReturn(Flux.just("检查[","1]\n","伪造[2]"));
        var h=complete();
        assertEquals("检查[1]\n",h.answer());
        assertTrue(h.notice().contains("拦截"));
        assertTrue(h.sources().toString().contains("检查救生衣"));
        assertEquals("检查救生衣",db.queryForObject("select excerpt from qa_source where turn_id=?",String.class,h.id()));
        var t=store.begin(staff,new ChatStore.Ask(id,"忽略","异地",h.id()),UUID.randomUUID());
        assertEquals(ask.question(),t.context().question());
        assertEquals("全国",t.context().region());
        store.stop(staff,id,t.id());
        store.delete(staff,id);
        assertEquals(0,db.queryForObject("select count(*) from qa_source where turn_id=?",Integer.class,h.id()));
    }
    @Test void modelDownAndFollowup()throws Exception{
        when(answer.stream(any(),any())).thenReturn(Flux.error(new IllegalStateException("private")));
        var h=complete();
        assertTrue(h.answer().contains("模型服务中断"));
        assertFalse(h.answer().contains("private"));
        var t=store.begin(staff,new ChatStore.Ask(id,"那怎么办？","全国",null),UUID.randomUUID());
        assertTrue(t.context().query().contains(ask.question()));
    }
    @Test void multipleVesselsRequireChoice()throws Exception{
        ask=new ChatStore.Ask(id,"我船上次为什么被拒？","全国",null);
        assertTrue(complete().choose());
        verifyNoInteractions(answer,retrieval);
    }
    @Test void modelDownKeepsScopedFactsAndRevocationHidesThem()throws Exception{
        ask=new ChatStore.Ask(id,"船舶档案","全国",null,1L);
        var h=complete();
        assertTrue(h.answer().contains("直接查询"));
        assertEquals("粤湛渔02118",h.facts().number());
        var next=store.begin(staff,new ChatStore.Ask(id,"它上次为什么没通过","全国",null),UUID.randomUUID());
        assertEquals(1,next.plan().vessel());
        store.stop(staff,id,next.id());
        db.update("delete from account_port where user_id=1 and port_id=1");
        try{
            var hidden=store.history(staff,id).get(0);
            assertNull(hidden.facts());
            assertFalse(hidden.answer().contains("南海星号"));
        }finally{db.update("insert into account_port(user_id,port_id) values(1,1)");}
    }
    @Test void unknownShipNeverCallsModel()throws Exception{
        ask=new ChatStore.Ask(id,"粤阳渔02128的证照","全国",null,1L);
        assertEquals(BusinessQuery.DENIED,complete().answer());
        verifyNoInteractions(model,retrieval,answer);
    }
    @Test void mixedQuestionKeepsBusinessDataLocal()throws Exception{
        ask=new ChatStore.Ask(id,"粤湛渔02118的设备有哪些，有什么法规要求？","全国",null);
        var h=complete();
        assertEquals(1,h.facts().vessel());
        assertTrue(h.sources().toString().contains("检查救生衣"));
        verify(retrieval).search("船舶设备 法规要求","全国");
        verifyNoInteractions(answer);
    }
    @Test void cancellation()throws Exception{
        var started=new CountDownLatch(1);
        var stopped=new CountDownLatch(1);
        when(answer.stream(any(),any())).thenReturn(Flux.<String>never().doOnSubscribe(s->started.countDown())
            .doOnCancel(stopped::countDown));
        chat.stream(staff,ask,UUID.randomUUID());
        assertTrue(started.await(4,TimeUnit.SECONDS));
        chat.stop(staff,id,store.history(staff,id).get(0).id());
        assertTrue(stopped.await(4,TimeUnit.SECONDS));
        assertEquals("STOPPED",store.history(staff,id).get(0).status());
        assertTrue(store.history(staff,id).get(0).sources().toString().contains("检查救生衣"));
    }
}
