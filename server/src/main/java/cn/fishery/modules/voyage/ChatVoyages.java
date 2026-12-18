package cn.fishery.modules.voyage;

import cn.fishery.modules.fleet.ChatFleet.Choice;
import java.security.Principal;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class ChatVoyages {
    private final VoyageStore store;
    public ChatVoyages(VoyageStore store){this.store=store;}
    private static final String FROM=" from voyage y join vessel v on v.id=y.vessel_id ";
    public List<Choice> choices(Principal p){
        long user=store.actor(p).id();
        return store.db.query("select distinct v.id,v.vessel_no,v.name"+FROM+"where "+VoyageStore.SCOPE,
            (r,i)->new Choice(r.getLong(1),r.getString(2),r.getString(3)),user,user,user);
    }
    public boolean visible(Principal p,long vessel,long voyage){
        long user=store.actor(p).id();
        return !store.db.queryForList("select y.id"+FROM+"where y.vessel_id=? and y.id=? and "+VoyageStore.SCOPE,
            Long.class,vessel,voyage,user,user,user).isEmpty();
    }
    public record History(long voyage,String number,String state,Long audit,String stage,String checked,
                          String decision,List<String> reasons){}
    public Optional<History> latest(Principal p,long vessel,boolean audit){
        long user=store.actor(p).id();
        String join=audit?"join":"left join";
        // Official checks only. A newer trial must never replace a submission or approval.
        return store.db.query("""
            select y.id,y.voyage_no,y.state,a.id,a.stage,a.checked_at,a.decision,a.facts,
                (select e.reason from voyage_event e where e.voyage_id=y.id and e.action='RETURN'
                 and e.created_at>=a.checked_at order by e.id desc limit 1)
            """+FROM+join+"""
             audit_run a on a.voyage_id=y.id and a.stage<>'PRECHECK'
            where y.vessel_id=? and
            """+VoyageStore.SCOPE+(audit?" order by a.checked_at desc,a.id desc":" order by y.id desc,a.id desc")+" limit 1",
            (r,i)->{
                var reasons=new ArrayList<String>();
                if("CORRECTION".equals(r.getString(3))&&r.getString(9)!=null)
                    reasons.add("人工退回："+r.getString(9).replaceAll("[0-9]{7,}[Xx]?","***"));
                if(r.getString(8)!=null){
                    var data=store.decode(r.getString(8),com.fasterxml.jackson.databind.JsonNode.class);
                    if(!data.path("consistent").asBoolean(true))reasons.add("当时申报资料与核验信息不一致");
                    for(var hit:data.at("/snapshot/report/hits")){
                        if(!Set.of("HIT","ERROR").contains(hit.path("outcome").asText()))continue;
                        var rule=hit.path("rule");
                        var evidence=new StringJoiner("，");
                        hit.path("evidence").forEach(e->evidence.add(e.asText()));
                        reasons.add(rule.path("name").asText()+" · "+evidence+" · "+rule.path("guidance").asText()+
                            "\n当时依据："+rule.path("clause").asText()+"\n"+rule.path("content").asText());
                    }
                }
                return new History(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,Long.class),
                    r.getString(5),r.getString(6),r.getString(7),reasons);
            },vessel,user,user,user).stream().findFirst();
    }
}
