package cn.fishery.modules.knowledge;

import java.util.function.Supplier;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
class VesselTool {
    private final ObjectProvider<ChatClient> clients;
    VesselTool(ObjectProvider<ChatClient> clients){this.clients=clients;}
    record Outcome(BusinessFacts.Snapshot snapshot,boolean fallback){}

    // One instance per request. Neither the arguments nor the result expose business data to the model.
    static final class Read {
        private final Supplier<BusinessFacts.Snapshot> query;
        private BusinessFacts.Snapshot result;
        private RuntimeException failure;
        Read(Supplier<BusinessFacts.Snapshot> query){this.query=query;}

        @Tool(name="readAuthorizedVessel",description="只读查询本轮已授权船舶的指定业务事实。无需参数。",returnDirect=true)
        public synchronized String fetch(){
            if(result==null&&failure==null){
                try{result=query.get();}
                catch(RuntimeException e){failure=e;}
            }
            return result==null?"未取得记录":"查询完成";
        }
    }

    Outcome execute(BusinessQuery plan,Supplier<BusinessFacts.Snapshot> query){
        var tool=new Read(query);
        try{
            clients.getObject().prompt().system("你是查询调度器。必须调用 readAuthorizedVessel 一次，不传参数，不生成解释。")
                .user("请查询所选船舶的"+plan.subject()+"。").tools(tool).call().content();
        }catch(RuntimeException unavailable){
            // Fall through to the same guarded read if no tool call was made.
        }
        boolean fallback=tool.result==null&&tool.failure==null;
        if(fallback)tool.fetch();
        if(tool.failure!=null)throw tool.failure;
        return new Outcome(tool.result,fallback);
    }
}
