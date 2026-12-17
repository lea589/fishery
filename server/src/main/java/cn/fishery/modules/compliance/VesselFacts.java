package cn.fishery.modules.compliance;

import cn.fishery.modules.license.LicenseFiles;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static cn.fishery.modules.compliance.RuleEngine.*;
import static cn.fishery.modules.compliance.RuleEngine.Field.*;

@Component
public class VesselFacts {
    public record Ship(long id,String name,String type,BigDecimal tons,BigDecimal power,String operation,int version){}
    record Member(long id,String duty,long assignment,int version){}
    record Doc(long id,String kind,int revision,String status,LocalDate end,String scope){}
    private final JdbcTemplate db;
    private final LicenseFiles files;
    private final cn.fishery.modules.emergency.WeatherMatch warnings;
    VesselFacts(JdbcTemplate db,LicenseFiles files,cn.fishery.modules.emergency.WeatherMatch warnings){
        this.db=db;this.files=files;this.warnings=warnings;
    }
    List<Ship> ships(long actor){
        return db.query("""
            select v.id,concat(v.vessel_no,' · ',v.name),v.vessel_type,v.tonnage,v.power_kw,v.operation_type,v.version
            from vessel v join account_port a on a.port_id=v.port_id where a.user_id=? order by v.id
            """,(r,i)->new Ship(r.getLong(1),r.getString(2),r.getString(3),r.getBigDecimal(4),r.getBigDecimal(5),
            r.getString(6),r.getInt(7)),actor);
    }
    private Map<String,Doc> documents(boolean ship,long id,LocalDate day,List<String> sources){
        var selected=new HashMap<String,Doc>();
        var rows=db.query("""
            select id,kind,revision,status,expires_on,scope_json from certificate
            where status in ('VERIFIED','REVOKED') and verified_at<=current_timestamp(3) and valid_from<=? and
            """+(ship?"vessel_id":"crew_id")+"=? order by verified_at desc,id desc",
            (r,i)->new Doc(r.getLong(1),r.getString(2),r.getInt(3),r.getString(4),r.getObject(5,LocalDate.class),r.getString(6)),day,id);
        for(var d:rows)if(selected.putIfAbsent(d.kind(),d)==null)
            sources.add((ship?"船舶":"船员")+" #"+id+" · "+d.kind()+" #"+d.id()+" V"+d.revision()+" · "+
                    (d.status().equals("REVOKED")?"已撤销":"到期 "+d.end()));
        selected.values().removeIf(d->!d.status().equals("VERIFIED")||day.isAfter(d.end()));
        return selected;
    }
    Facts collect(Ship s,LocalDateTime at){
        return collect(s,at,null,db.queryForObject("select port_id from vessel where id=?",Long.class,s.id()),null,"");
    }
    public Facts collect(Ship s,LocalDateTime at,Set<Long> selected,long port,LocalDateTime end,String zone){
        var day=at.toLocalDate();
        var values=new EnumMap<Field,Integer>(Field.class);
        var sources=new ArrayList<String>();
        var cert=documents(true,s.id(),day,sources);
        for(var f:List.of(inspection,registration,fishing))
            values.put(f,cert.containsKey(f.name().toUpperCase(Locale.ROOT))?1:0);
        var members=db.query("""
            select crew_id,duty,id,version from assignment where vessel_id=? and start_at<=?
            and (end_at is null or end_at>?) order by crew_id
            """,(r,i)->new Member(r.getLong(1),r.getString(2),r.getLong(3),r.getInt(4)),s.id(),at,at);
        if(selected!=null)members.removeIf(m->!selected.contains(m.id()));
        values.put(crew,members.size());
        for(var f:List.of(captain,engineer,unfit,uninsured,life,fire,radio,navigation))values.put(f,0);
        for(var m:members){
            String ref="船员 #"+m.id()+" · "+m.duty();
            sources.add(ref+" · 任职 #"+m.assignment()+" V"+m.version());
            if("船长".equals(m.duty()))values.merge(captain,1,Integer::sum);
            if("轮机长".equals(m.duty()))values.merge(engineer,1,Integer::sum);
            var docs=documents(false,m.id(),day,sources);
            if(!docs.containsKey("INSURANCE")){values.merge(uninsured,1,Integer::sum);sources.add(ref+" 缺有效保险");}
            var d=docs.get("COMPETENCY");
            var errors=d==null?List.of("缺有效适任证书"):LicenseFiles.mismatches(files.parse(d.scope()),m.duty(),s.tons(),s.power(),s.operation());
            if(!errors.isEmpty()){values.merge(unfit,1,Integer::sum);sources.add(ref+" "+String.join("、",errors));}
        }
        var categories=Map.of("救生",life,"消防",fire,"通信",radio,"导航",navigation);
        db.query("select category,available,id,version from equipment where vessel_id=? and (expires_on is null or expires_on>=?) order by id",
            r->{var f=categories.get(r.getString(1));if(f!=null){
                values.merge(f,r.getInt(2),Math::addExact);
                sources.add(r.getString(1)+" #"+r.getLong(3)+" V"+r.getInt(4)+" · 可用 "+r.getInt(2));
            }},s.id(),day);
        values.put(points,0);
        db.query("""
            select l.id,l.delta from score_log l join violation v on v.id=l.violation_id
            where v.vessel_id=? and l.period_year=? order by l.id
            """,r->{values.merge(points,r.getInt(2),Math::addExact);sources.add("记分流水 #"+r.getLong(1)+" · "+r.getInt(2)+" 分");},s.id(),day.getYear());
        values.put(weather,0);
        for(var w:warnings.applicable(s.id(),port,at,end,zone)){
            values.merge(weather,w.severity(),Math::max);
            sources.add("气象事件 #"+w.id()+" "+w.source()+" V"+w.revision()+" · "+w.severity()+" 级");
        }
        db.query("""
            select w.id,w.revision,w.severity from weather w join weather_target t on w.id=t.weather_id
            where not exists(select 1 from weather_scope ws where ws.weather_id=w.id) and t.vessel_id=? and w.start_at<=? and w.end_at>?
            and not exists(select 1 from weather n where n.source_no=w.source_no and n.revision>w.revision)
            order by w.id
            """,r->{values.merge(weather,r.getInt(3),Math::max);sources.add("气象事件 #"+r.getLong(1)+" V"+r.getInt(2)+" · "+r.getInt(3)+" 级");},s.id(),at,at);
        var open=db.queryForList("select id from rectification where vessel_id=? and closed_at is null and status not in ('CANCELLED','CLOSED') order by id",Long.class,s.id());
        values.put(tasks,open.size());
        open.forEach(id->sources.add("未销号整改 #"+id));
        return new Facts(s.type(),values,sources);
    }
}
