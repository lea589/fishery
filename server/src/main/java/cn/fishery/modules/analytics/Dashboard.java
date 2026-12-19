package cn.fishery.modules.analytics;

import cn.fishery.modules.platform.Sessions;
import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/dashboard")
public class Dashboard {
    static final ZoneId BEIJING=ZoneId.of("Asia/Shanghai");
    @org.springframework.beans.factory.annotation.Value("${fishery.analytics.simulated:false}")
    private boolean simulated;
    private final Sessions sessions;
    private final NamedParameterJdbcTemplate db;
    private final DashboardFacts facts;
    public Dashboard(Sessions sessions,NamedParameterJdbcTemplate db,DashboardFacts facts){
        this.sessions=sessions;
        this.db=db;
        this.facts=facts;
    }

    record Port(String id,String name){}
    public enum Metric { FLEET,CERT,PASS,BOUNDARY,OFFLINE,RESPONSE,VIOLATION }
    public record Item(String id,String number,String name,String port,String operation,String date,String subject,String result,boolean met){}
    record Count(int total,long passed,long vessels){}
    record Month(String month,int total,int passed,int violations){}
    record Series(String name,int value){}
    record Filter(LocalDate start,LocalDate end,Long port,String type,String operation,LocalDateTime cutoff){}

    private long user(Principal actor){
        var viewer=sessions.current(actor);
        if(!viewer.permissions().contains("analytics:read"))throw new ResponseStatusException(FORBIDDEN,"无统计权限");
        return Long.parseLong(viewer.id());
    }

    @GetMapping("/options")
    Result options(Principal actor){
        var args=Map.of("user",user(actor));
        var ports=db.query("""
                select p.id,concat(p.name,' · ',p.code) from port p join account_port ap on ap.port_id=p.id
                where ap.user_id=:user order by p.id
                """,args,(r,i)->new Port(r.getString(1),r.getString(2)));
        var types=new TreeSet<String>();
        var operations=new TreeSet<String>();
        db.query("""
                select distinct v.vessel_type,v.operation_type from vessel v
                where exists(select 1 from account_port ap where ap.user_id=:user and
                  (ap.port_id=v.port_id or exists(select 1 from vessel_history h where h.vessel_id=v.id and h.port_id=ap.port_id)
                    or exists(select 1 from voyage y where y.vessel_id=v.id and y.port_id=ap.port_id)))
                """,args,r->{types.add(r.getString(1));operations.add(r.getString(2));});
        return Result.ok(Map.of("ports",ports,"types",types,"operations",operations,"today",LocalDate.now(BEIJING)));
    }

    private static List<Series> groups(List<Item> list,java.util.function.Function<Item,String> field){
        Map<String,Integer> counts=new TreeMap<>();
        for(var row:list)counts.merge(field.apply(row),1,Integer::sum);
        return counts.entrySet().stream().map(e->new Series(e.getKey(),e.getValue()))
            .sorted(Comparator.comparingInt(Series::value).reversed().thenComparing(Series::name)).toList();
    }

    @GetMapping
    @Transactional(readOnly=true)
    public Result dashboard(Principal actor,@ModelAttribute Filter filter,
            @RequestParam(required=false) Metric metric,@RequestParam(defaultValue="1") int page){
        long user=user(actor);
        var now=LocalDateTime.now(BEIJING);
        var start=filter.start()==null?now.toLocalDate().withDayOfMonth(1):filter.start();
        var end=filter.end()==null?now.toLocalDate():filter.end();
        if(start.isAfter(end)||end.isAfter(now.toLocalDate())||start.getYear()<1000||page<1)
            throw new ResponseStatusException(BAD_REQUEST,"请选择有效日期，截止日不能晚于今天");
        // Pin drill-down pages to the time of the original dashboard query.
        LocalDateTime cutoff=filter.cutoff()==null?now:filter.cutoff();
        if(cutoff.isAfter(now)||cutoff.toLocalDate().isBefore(end))
            throw new ResponseStatusException(BAD_REQUEST,"统计时刻与日期范围不一致");
        var args=new HashMap<String,Object>();
        args.put("user",user);
        args.put("start",start.atStartOfDay());
        args.put("end",end.plusDays(1).atStartOfDay());
        args.put("asOf",end.equals(cutoff.toLocalDate())?cutoff:end.atTime(LocalTime.MAX).withNano(999000000));
        args.put("port",filter.port()==null?0L:filter.port());
        args.put("type",Objects.toString(filter.type(),""));
        args.put("operation",Objects.toString(filter.operation(),""));
        var data=facts.load(args,end,metric);
        if(metric!=null){
            var list=data.get(metric);
            int first=(int)Math.min(list.size(),(page-1L)*10);
            return Result.ok(Map.of("total",list.size(),"items",list.subList(first,Math.min(first+10,list.size()))));
        }
        var counts=new EnumMap<Metric,Count>(Metric.class);
        data.forEach((m,rows)->counts.put(m,new Count(rows.size(),rows.stream().filter(Item::met).count(),
                rows.stream().map(Item::number).distinct().count())));
        var months=new TreeMap<String,int[]>();
        for(var month=YearMonth.from(start);!month.isAfter(YearMonth.from(end));month=month.plusMonths(1))
            months.put(month.toString(),new int[3]);
        for(var row:data.get(Metric.PASS)){
            var n=months.get(row.date().substring(0,7));
            n[0]++;
            if(row.met())n[1]++;
        }
        for(var row:data.get(Metric.VIOLATION))months.get(row.date().substring(0,7))[2]++;
        var fleet=data.get(Metric.FLEET);
        var certs=data.get(Metric.CERT);
        var soon=certs.stream().filter(r->List.of("紧急","临期").contains(r.result())).toList();
        return Result.ok(Map.of("simulated",simulated,"counts",counts,"refresh",cutoff,"ports",groups(fleet,Item::port),
            "operations",groups(fleet,Item::operation),"certificates",groups(certs,Item::result),
            "dates",groups(soon,Item::date),"hours",groups(data.get(Metric.VIOLATION),r->r.date().substring(11,13)+":00"),
            "months",months.entrySet().stream().map(e->new Month(e.getKey(),e.getValue()[0],e.getValue()[1],e.getValue()[2])).toList()));
    }
}
