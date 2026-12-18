package cn.fishery.modules.knowledge;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

// Opt-in. Sends one synthetic topic only. No database or live vessel.
@SpringBootTest(classes=KnowledgeServicesIT.Clients.class,webEnvironment=SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"dev","m09-smoke"})
class VesselToolIT {
    @Autowired ApplicationContext beans;
    @Test void choosesReadOnlyTool(){
        var tool=new VesselTool(beans.getBeanProvider(ChatClient.class));
        var plan=new BusinessQuery(1,List.of(BusinessQuery.Topic.CERTIFICATE),false,"");
        var sample=new BusinessFacts.Snapshot(1,"TEST","模拟船","模拟时刻",List.of());
        var result=tool.execute(plan,()->sample);
        assertFalse(result.fallback());
        assertSame(sample,result.snapshot());
    }
}
