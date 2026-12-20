package cn.fishery.modules.knowledge;

import java.security.Principal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.fishery.modules.knowledge.Knowledge.*;

@Service
class ChatStore {
    private final Knowledge k;
    private final BusinessFacts facts;
    private final ChatRegion regions;
    ChatStore(Knowledge k,BusinessFacts facts,ChatRegion regions){this.k=k;this.facts=facts;this.regions=regions;}

    record Ask(long sessionId,String question,String region,Long regenerate,Long vessel){
        Ask(long sessionId,String question,String region,Long regenerate){this(sessionId,question,region,regenerate,null);}
    }
    record Turn(long id,long session,long owner,LegalAnswer.Context context,BusinessQuery plan,ChatRegion.Scope scope){}
    record History(long id,String question,String answer,String status,String region,Object sources,String notice,
                   BusinessFacts.Snapshot facts,boolean choose,ChatRegion.Scope scope){}

    ChatRegion.Scope preview(Principal p,Long vessel){
        long user=owner(p);
        if(vessel!=null&&facts.choices(p).stream().noneMatch(b->b.id()==vessel))throw missing();
        return regions.automatic(user,vessel);
    }
    private ChatRegion.Scope saved(com.fasterxml.jackson.databind.JsonNode trace){
        return trace.hasNonNull("scope")?k.json.convertValue(trace.get("scope"),ChatRegion.Scope.class):
            new ChatRegion.Scope(trace.path("region").asText("全国"),"历史记录","","");
    }

    long owner(Principal p){return k.user(p,"chat").id();}
    List<Map<String,Object>> sessions(Principal p){
        return k.rows("select id,title,updated_at from qa_session where user_id=? order by updated_at desc,id desc",owner(p));
    }
    @Transactional long create(Principal p){
        k.db.update("insert into qa_session(user_id,title) values(?,'新会话')",owner(p));
        return k.id();
    }
    private long check(Principal p,long id,boolean lock){
        long user=owner(p);
        if(k.rows("select id from qa_session where id=? and user_id=?"+(lock?" for update":""),id,user).isEmpty())
            throw missing();
        return user;
    }
    @Transactional void rename(Principal p,long id,String title){
        check(p,id,true);
        k.db.update("update qa_session set title=?,version=version+1 where id=?",text(title,128),id);
    }
    private void recover(long id){
        k.db.update("update qa_turn set status='STOPPED' where session_id=? and status='RUNNING' and created_at<?",
            id,now().minusMinutes(4));
    }
    @Transactional List<History> history(Principal p,long id){
        check(p,id,true);
        recover(id);
        return k.db.query("select id,question,answer,status,trace from qa_turn where session_id=? order by seq",(r,i)->{
            var trace=k.parse(r.getString("trace"));
            BusinessFacts.Snapshot snapshot=null;
            String notice=trace.path("notice").asText("");
            if(trace.hasNonNull("facts")){
                snapshot=k.json.convertValue(trace.get("facts"),BusinessFacts.Snapshot.class);
                if(!facts.visible(p,snapshot)){
                    snapshot=null;
                    notice="当前授权范围已变化，业务事实已隐藏。";
                }
            }
            return new History(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),
                trace.path("region").asText("全国"),trace.path("retrieval").path("sources"),
                notice,snapshot,trace.path("choose").asBoolean(),saved(trace));
        },id);
    }
    @Transactional void delete(Principal p,long id){
        check(p,id,true);
        recover(id);
        if(!k.rows("select id from qa_turn where session_id=? and status='RUNNING'",id).isEmpty())throw stale();
        k.db.update("delete from qa_source where turn_id in (select id from qa_turn where session_id=?)",id);
        k.db.update("delete from qa_turn where session_id=?",id);
        k.db.update("delete from qa_session where id=?",id);
    }

    @Transactional Turn begin(Principal p,Ask ask,UUID request){
        long id=ask.sessionId;
        long user=check(p,id,true);
        recover(id);
        var last=k.rows("select id,seq,status,question from qa_turn where session_id=? order by seq desc limit 1",id);
        int seq=last.isEmpty()?1:((Number)last.get(0).get("seq")).intValue()+1;
        if(!last.isEmpty()&&"RUNNING".equals(last.get(0).get("status")))throw stale();
        if(!k.rows("select id from qa_turn where session_id=? and request_key=?",id,request.toString()).isEmpty())
            throw stale();
        String q=text(ask.question,2000);
        ChatRegion.Scope scope;
        var choices=facts.choices(p);
        String prior="";
        Long selected=ask.vessel,previousVessel=null;
        if(ask.regenerate!=null){
            if(last.isEmpty()||((Number)last.get(0).get("id")).longValue()!=ask.regenerate)throw stale();
            q=last.get(0).get("question").toString();
            var trace=k.parse(k.db.queryForObject("select trace from qa_turn where id=?",String.class,ask.regenerate));
            scope=saved(trace);
            prior=trace.path("context").path("previous").asText("");
            if(trace.has("facts"))selected=trace.at("/facts/vessel").asLong();
        }else{
            if(selected!=null&&choices.stream().noneMatch(b->b.id()==ask.vessel))throw missing();
            scope=ChatRegion.resolve(q,ask.region,regions.automatic(user,selected));
            var previous=k.db.query("select trace from qa_turn where session_id=? and status='DONE' order by seq desc limit 1",
                (r,i)->k.parse(r.getString(1)),id);
            if(!previous.isEmpty()&&selected==null&&!"问题指定".equals(scope.source())&&LegalAnswer.followUp(q)){
                var old=saved(previous.get(0));
                if(old.manual().equals(scope.manual())&&Set.of("问题指定","沿用上文").contains(old.source()))
                    scope=new ChatRegion.Scope(old.region(),"沿用上文",old.manual(),old.warning());
            }
            if(!previous.isEmpty()&&scope.region().equals(previous.get(0).path("region").asText())){
                var c=previous.get(0).path("context");
                if(previous.get(0).has("facts"))previousVessel=previous.get(0).at("/facts/vessel").asLong();
                if(Set.of("LAW","PROCESS").contains(c.path("intent").asText()))prior=c.path("query").asText("");
            }
        }
        var plan=BusinessQuery.plan(q,selected,previousVessel,choices);
        // Explicit ship numbers can override the picker. Use only a resolved authorized ship.
        if(ask.regenerate==null&&plan!=null&&plan.vessel()>0&&plan.message().isEmpty()
            &&scope.manual().isEmpty()&&!"问题指定".equals(scope.source())&&!"沿用上文".equals(scope.source()))
            scope=regions.automatic(user,plan.vessel());
        String region=scope.region();
        var context=plan==null?LegalAnswer.context(q,prior,region):
            new LegalAnswer.Context(q,"",region,plan.mixed()?"MIXED":"BUSINESS",plan.subject());
        if(seq==1)k.db.update("update qa_session set title=? where id=? and title='新会话'",
            q.substring(0,q.offsetByCodePoints(0,Math.min(24,q.codePointCount(0,q.length())))),id);
        k.db.update("update qa_session set version=version+1 where id=?",id);
        k.db.update("""
            insert into qa_turn(session_id,seq,question,trace,status,request_key) values(?,?,?,?,'RUNNING',?)
            """,id,seq,q,k.encode(Map.of("region",region,"context",context,"scope",scope)),request.toString());
        return new Turn(k.id(),id,user,context,plan,scope);
    }

    boolean running(long turn){
        return !k.rows("select id from qa_turn where id=? and status='RUNNING'",turn).isEmpty();
    }
    @Transactional void stop(Principal p,long session,long turn){
        check(p,session,true);
        if(k.db.update("update qa_turn set status='STOPPED' where session_id=? and id=? and status='RUNNING'",session,turn)!=1)
            throw stale();
    }
    void interrupt(long id,String status){
        k.db.update("update qa_turn set status=? where id=? and status='RUNNING'",status,id);
    }
    void partial(long id,String answer){
        if(k.db.update("update qa_turn set answer=? where id=? and status='RUNNING'",answer,id)!=1)throw stale();
    }
    @Transactional void evidence(Turn t,Map<String,Object> trace,HybridRetrieval.Result result){
        if(k.db.update("update qa_turn set trace=? where id=? and status='RUNNING'",k.encode(trace),t.id)!=1)
            throw stale();
        int rank=0;
        for(var s:result.sources())
            k.db.update("insert into qa_source(turn_id,chunk_id,rank_no,excerpt) values(?,?,?,?)",
                t.id,s.parent(),++rank,s.text());
    }
    void finish(Turn t,String answer,Map<String,Object> trace){
        if(k.db.update("update qa_turn set answer=?,trace=?,status='DONE' where id=? and status='RUNNING'",
            answer,k.encode(trace),t.id)!=1)throw stale();
    }
}
