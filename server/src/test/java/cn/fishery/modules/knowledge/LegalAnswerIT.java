package cn.fishery.modules.knowledge;

import java.util.List;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

// Opt-in paid smoke test. Only a synthetic question and article are sent.
@SpringBootTest(classes=KnowledgeServicesIT.Clients.class,webEnvironment=SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"dev","m09-smoke"})
class LegalAnswerIT {
    @Autowired ApplicationContext beans;
    @Test void citedStream(){
        var answer=new LegalAnswer(beans.getBeanProvider(ChatClient.class));
        var context=LegalAnswer.context("模拟规则要求出航前检查什么？","","全国");
        var source=new HybridRetrieval.Source(1,"TEST",1,"模拟规则","全国","第一条",2,1,
            "出航前检查救生衣。","出航前检查救生衣。","{}","{}");
        var parts=answer.stream(context,List.of(source)).collectList().block(Duration.ofSeconds(80));
        assertNotNull(parts);
        assertTrue(parts.size()>1);
        String text=String.join("",parts);
        assertTrue(text.contains("救生衣"));
        assertTrue(text.lines().filter(l->!l.isBlank()).allMatch(l->LegalAnswer.valid(l,1)));
    }
}
