package cn.fishery.modules.knowledge;

import cn.fishery.modules.compliance.*;
import cn.fishery.modules.emergency.WeatherMatch;
import cn.fishery.modules.fleet.ChatFleet;
import cn.fishery.modules.fleet.ChatFleet.Choice;
import cn.fishery.modules.license.ChatCertificates;
import cn.fishery.modules.tracking.Tracking;
import cn.fishery.modules.voyage.ChatVoyages;
import java.security.Principal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.knowledge.BusinessQuery.*;
import static cn.fishery.modules.knowledge.Knowledge.*;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
class BusinessFacts {
    record Section(Topic topic,String label,List<String> lines,Long voyage){}
    record Snapshot(long vessel,String number,String name,String checked,List<Section> sections){}
    private final Knowledge k;
    private final ChatFleet fleet;
    private final ChatVoyages voyages;
    private final ChatCertificates certificates;
    private final ComplianceService engine;
    private final VesselFacts facts;
    private final Tracking tracking;
    private final WeatherMatch weather;

    BusinessFacts(Knowledge k,ChatFleet fleet,ChatVoyages voyages,ChatCertificates certificates,
                  ComplianceService engine,VesselFacts facts,Tracking tracking,WeatherMatch weather){
        this.k=k;this.fleet=fleet;this.voyages=voyages;this.certificates=certificates;
        this.engine=engine;this.facts=facts;this.tracking=tracking;this.weather=weather;
    }

    List<Choice> choices(Principal p){
        var user=k.user(p,"chat");
        Map<Long,Choice> allowed=new LinkedHashMap<>();
        if(user.can("fleet:read")&&user.can("fleet:detail"))fleet.choices(p).forEach(b->allowed.put(b.id(),b));
        if(user.can("voyage:read"))voyages.choices(p).forEach(b->allowed.putIfAbsent(b.id(),b));
        return List.copyOf(allowed.values());
    }

    private static boolean history(Topic t){return t==Topic.AUDIT||t==Topic.VOYAGE;}
    private static void require(User u,ChatFleet.Ship ship,Topic topic){
        boolean allowed=switch(topic){
            case CHECK -> ship.managed()&&u.can("rule:read")&&u.can("rule:check")&&!"CANCELLED".equals(ship.status());
            case PENALTY,TASK -> u.can("enforcement:read")&&(ship.mine()||ship.managed()&&u.can("enforcement:manage"));
            case WEATHER -> ship.managed()&&u.can("emergency:manage");
            case TRACK -> u.can("tracking:read");
            default -> true;
        };
        if(!allowed)throw missing();
    }

    boolean visible(Principal p,Snapshot snapshot){
        try{
            var user=k.user(p,"chat");
            for(var part:snapshot.sections){
                if(history(part.topic)){
                    if(part.voyage==null){
                        if(!user.can("voyage:read")||choices(p).stream().noneMatch(b->b.id()==snapshot.vessel))return false;
                    }else if(!voyages.visible(p,snapshot.vessel,part.voyage))return false;
                }else{
                    require(user,fleet.read(p,snapshot.vessel),part.topic);
                    if(part.topic==Topic.TRACK&&part.voyage!=null&&!tracking.visible(p,snapshot.vessel,part.voyage))return false;
                }
            }
            return !snapshot.sections.isEmpty();
        }catch(ResponseStatusException e){return false;}
    }

    Snapshot read(Principal p,BusinessQuery plan){
        var user=k.user(p,"chat");
        long id=plan.vessel();
        var choice=choices(p).stream().filter(b->b.id()==id).findFirst().orElseThrow(Knowledge::missing);
        var at=now();
        var parts=new ArrayList<Section>();
        for(var topic:plan.topics()){
            var lines=new ArrayList<String>();
            Long voyage=null;
            if(history(topic)){
                var trip=voyages.latest(p,id,topic==Topic.AUDIT);
                if(trip.isPresent()){
                    var h=trip.get();
                    voyage=h.voyage();
                    lines.add("航次 "+h.number()+" · "+label(h.state()));
                    if(h.audit()!=null){
                        lines.add("审核 #"+h.audit()+" · "+label(h.stage())+" · "+h.checked()+" · "+label(h.decision()));
                        lines.addAll(h.reasons());
                    }else lines.add("暂无正式审核记录");
                }
            }else{
                var ship=fleet.read(p,id);
                require(user,ship,topic);
                switch(topic){
                    case PROFILE -> lines.add(ship.portName()+" · "+ship.type()+" · "+ship.operation()+" · "+
                        ship.tons()+" 吨 · "+ship.power()+" kW · "+label(ship.status()));
                    case EQUIPMENT -> lines.addAll(rows("""
                        select category,quantity,case when expires_on<current_date then 0 else available end,
                            expires_on from equipment where vessel_id=? order by id
                        ""","%s · 数量 %s · 可用 %s · 到期日 %s",id));
                    case CREW -> lines.addAll(rows("""
                        select duty,count(*) from assignment where vessel_id=? and start_at<=?
                        and (end_at is null or end_at>?) group by duty order by duty
                        ""","%s · %s 人",id,at,at));
                    case CERTIFICATE -> lines.addAll(certificates.summary(ship));
                    case CHECK -> {
                        var report=engine.inspect(facts,user.id(),id,at);
                        lines.add("按当前资料试算："+label(report.decision())+"。仅供预检，不代替正式审核。");
                        for(var h:report.hits())if(Set.of("HIT","ERROR").contains(h.outcome()))
                            lines.add(h.rule().name()+" · "+String.join("，",h.evidence())+" · "+h.rule().guidance()+
                                "\n"+h.rule().clause()+"\n"+h.rule().content());
                    }
                    case WEATHER -> {
                        for(var w:weather.applicable(id,ship.port(),at,null,""))
                            lines.add(w.kind()+" · "+w.severity()+" 级 · "+w.start()+" 至 "+w.end());
                    }
                    case TRACK -> {
                        voyage=tracking.latestVisible(p,id).orElse(null);
                        if(voyage!=null){
                            lines.addAll(rows("""
                                select sampled_at,round(lon,3),round(lat,3) from track_point
                                where voyage_id=? order by sampled_at desc,id desc limit 1
                                ""","最近采样 %s · 经度 %s · 纬度 %s",voyage));
                            lines.addAll(rows("""
                                select kind,status,last_at from alert where voyage_id=? order by last_at desc,id desc limit 5
                                ""","告警 %s · %s · %s",voyage));
                        }
                    }
                    case PENALTY -> {
                        var score=k.db.queryForObject("""
                            select coalesce(sum(l.delta),0) from score_log l join violation v on v.id=l.violation_id
                            where v.vessel_id=? and l.period_year=?
                            """,Long.class,id,at.getYear());
                        lines.add(at.getYear()+" 年累计记分（含冲销） "+score+" 分");
                        lines.addAll(rows("select kind,happened_at,status from violation where vessel_id=? order by happened_at desc,id desc limit 5",
                            "%s · %s · %s",id));
                    }
                    case TASK -> lines.addAll(rows("""
                        select id,status,deadline from rectification where vessel_id=?
                        order by case when closed_at is null then 0 else 1 end,deadline,id limit 10
                        ""","整改 #%s · %s · 截止 %s",id));
                    default -> throw missing();
                }
            }
            if(lines.isEmpty())lines.add("当前范围内暂无匹配记录");
            parts.add(new Section(topic,topic.label,lines,voyage));
        }
        return new Snapshot(id,choice.number(),choice.name(),at.toString().replace('T',' '),parts);
    }

    private List<String> rows(String sql,String format,Object... params){
        return k.db.query(sql,(r,i)->{
            Object[] cells=new Object[r.getMetaData().getColumnCount()];
            for(int j=0;j<cells.length;j++)cells[j]=label(Objects.toString(r.getString(j+1),"—"));
            return format.formatted(cells);
        },params);
    }
    private static String label(String s){
        return switch(s){
            case "ALLOW"->"允许";case "DENY"->"禁止";case "LIMIT"->"限制";case "ERROR"->"未完成核验";
            case "ACTIVE"->"有效";case "INACTIVE"->"停用";case "CANCELLED"->"已注销或取消";
            case "PENDING"->"待处理";case "OPEN"->"待处理";case "CLOSED"->"已关闭";
            case "AT_SEA"->"在海";case "RETURNED"->"已回港";case "CORRECTION"->"待补正";
            case "SUBMIT"->"提交核验";case "APPROVE"->"审批";case "RECHECK"->"复查";case "DEPART"->"出港核验";
            default->s;
        };
    }
}
