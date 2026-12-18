package cn.fishery.modules.knowledge;

import cn.fishery.shared.Result;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Sinks;
import static cn.fishery.modules.knowledge.Knowledge.stale;

@RestController
@RequestMapping("/api/v1/chat")
class ChatController {
    private final ChatStore store;
    private final HybridRetrieval retrieval;
    private final LegalAnswer answers;
    private final String model;
    private final ExecutorService pool=new ThreadPoolExecutor(0,8,30,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final Map<Long,Sinks.Empty<Void>> active=new ConcurrentHashMap<>();

    ChatController(ChatStore store,HybridRetrieval retrieval,LegalAnswer answers,@Value("${fishery.ai.model}") String model){
        this.store=store;this.retrieval=retrieval;this.answers=answers;this.model=model;
    }
    @PreDestroy void close(){pool.shutdownNow();}

    record Title(String title){}
    @GetMapping("/sessions") Result list(Principal p){return Result.ok(store.sessions(p));}
    @PostMapping("/sessions") Result create(Principal p){return Result.ok(store.create(p));}
    @GetMapping("/sessions/{id}") Result history(Principal p,@PathVariable long id){return Result.ok(store.history(p,id));}
    @PostMapping("/sessions/{id}/rename") Result rename(Principal p,@PathVariable long id,@RequestBody Title body){
        store.rename(p,id,body.title);
        return Result.ok(id);
    }
    @PostMapping("/sessions/{id}/delete") Result delete(Principal p,@PathVariable long id){
        store.delete(p,id);
        return Result.ok(id);
    }
    @PostMapping("/sessions/{id}/stop/{turn}") Result stop(Principal p,@PathVariable long id,@PathVariable long turn){
        store.stop(p,id,turn);
        var cancel=active.get(turn);
        if(cancel!=null)cancel.tryEmitEmpty();
        return Result.ok(turn);
    }

    @PostMapping("/stream")
    SseEmitter stream(Principal p,@RequestBody ChatStore.Ask ask,@RequestHeader("Idempotency-Key") UUID key){
        var turn=store.begin(p,ask,key);
        var emitter=new SseEmitter(180_000L);
        var cancel=Sinks.<Void>empty();
        active.put(turn.id(),cancel);
        Runnable abort=()->{
            cancel.tryEmitEmpty();
            store.interrupt(turn.id(),"STOPPED");
        };
        emitter.onTimeout(abort);
        emitter.onError(e->abort.run());
        try{
            pool.execute(()->run(p,turn,emitter,cancel));
        }catch(RejectedExecutionException e){
            active.remove(turn.id());
            store.interrupt(turn.id(),"FAILED");
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"问答请求较多，请稍后重试");
        }
        return emitter;
    }

    private static void send(SseEmitter out,String event,Object data)throws IOException{
        out.send(SseEmitter.event().name(event).data(data));
    }
    private void check(Principal p,ChatStore.Turn turn){
        if(store.owner(p)!=turn.owner()||!store.running(turn.id()))throw stale();
    }
    private void run(Principal p,ChatStore.Turn turn,SseEmitter out,Sinks.Empty<Void> cancel){
        try{
            send(out,"meta",Map.of("sessionId",turn.session(),"turnId",turn.id()));
            var c=turn.context();
            long start=System.nanoTime();
            var trace=new LinkedHashMap<String,Object>();
            trace.put("context",c);
            trace.put("region",c.region());
            trace.put("model",model);
            trace.put("startedAt",Knowledge.now());
            check(p,turn);
            boolean business=Set.of("BUSINESS","MIXED").contains(c.intent());
            var result=business?null:retrieval.search(c.query(),c.region());
            check(p,turn);
            var sources=result==null?List.<HybridRetrieval.Source>of():result.sources();
            var text=new StringBuilder();
            String notice="";
            if(result!=null){
                trace.put("retrieval",result);
                if(!sources.isEmpty())store.evidence(turn,trace,result);
                if(!result.warnings().isEmpty())notice="检索已降级，部分结果可能缺失。";
            }
            if(business)notice="当前仅提供法规和办理流程咨询，尚未接入船舶业务查询。";
            else if(sources.isEmpty())notice=result.warnings().contains("RETRIEVAL_UNAVAILABLE")
                ?"检索服务暂不可用，请稍后重试。":notice+"未找到适用的有效法规依据，请核对地区或补充问题。";
            else{
                var stream=new Lines(p,turn,out,text,sources.size(),trace,start);
                try{
                    var flux=answers.stream(c,sources).takeUntilOther(cancel.asMono());
                    try(var chunks=flux.toStream(1)){
                        var it=chunks.iterator();
                        while(it.hasNext())stream.accept(it.next());
                        stream.accept("\n");
                    }
                    if(text.isEmpty())notice+="未获得可核验的回答，请查看本轮原文。";
                }catch(InvalidCitation e){
                    notice+="部分回答缺少有效引用，已拦截，请核对本轮原文。";
                }catch(RuntimeException e){
                    check(p,turn);
                    notice+="模型服务中断，请查看本轮法规原文。";
                }
            }
            check(p,turn);
            if(text.isEmpty()){
                text.append(notice);
                notice="";
                send(out,"delta",Map.of("text",text.toString()));
            }
            trace.put("notice",notice);
            trace.put("elapsedMs",(System.nanoTime()-start)/1_000_000);
            store.finish(turn,text.toString(),trace);
            send(out,"sources",sources);
            send(out,"done",Map.of("notice",notice));
        }catch(Exception e){
            store.interrupt(turn.id(),e instanceof IOException?"STOPPED":"FAILED");
            try{send(out,"error",Map.of("message","生成未完成，请查看会话记录。"));}catch(Exception ignored){}
        }finally{
            active.remove(turn.id());
            out.complete();
        }
    }

    static class InvalidCitation extends RuntimeException {}
    private class Lines {
        final Principal p;
        final ChatStore.Turn turn;
        final SseEmitter out;
        final StringBuilder text,pending=new StringBuilder();
        final int count;
        final Map<String,Object> trace;
        final long start;
        Lines(Principal p,ChatStore.Turn turn,SseEmitter out,StringBuilder text,int count,Map<String,Object> trace,long start){
            this.p=p;this.turn=turn;this.out=out;this.text=text;this.count=count;
            this.trace=trace;this.start=start;
        }
        void accept(String chunk)throws IOException{
            pending.append(chunk);
            if(text.length()+pending.length()>14000)throw new InvalidCitation();
            int end;
            while((end=pending.indexOf("\n"))>=0){
                String line=pending.substring(0,end).stripTrailing();
                pending.delete(0,end+1);
                if(line.isBlank())continue;
                boolean divider=line.matches("\\s*\\|(?:\\s*:?-{3,}:?\\s*\\|)+")&&text.length()>0;
                if(!divider&&!LegalAnswer.valid(line,count))throw new InvalidCitation();
                check(p,turn);
                trace.putIfAbsent("firstDeltaMs",(System.nanoTime()-start)/1_000_000);
                String delta=line+"\n";
                text.append(delta);
                store.partial(turn.id(),text.toString());
                send(out,"delta",Map.of("text",delta));
            }
        }
    }
}
