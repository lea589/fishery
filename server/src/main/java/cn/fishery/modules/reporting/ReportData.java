package cn.fishery.modules.reporting;

import cn.fishery.modules.analytics.Dashboard.*;
import cn.fishery.modules.analytics.DashboardFacts;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class ReportData {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    enum Kind {
        VOYAGE("出海台账"), ALERT("预警处置台账"), PENALTY("违规台账"), QUARTER("季度监管报表"),
        FLEET("在册船舶"), CERT("证照明细"), PASS("首次合规"), BOUNDARY("作业区越界"),
        OFFLINE("失联事件"), RESPONSE("首响时效"), VIOLATION("有效违规");
        final String title;
        Kind(String title){this.title=title;}
    }
    record Filter(Kind kind,LocalDate start,LocalDate end,Long port,String type,String operation,LocalDateTime cutoff){}
    record Scope(Filter filter,List<Long> ports,String area,boolean automatic){}
    record Table(String columns,List<List<String>> rows){}
    private final NamedParameterJdbcTemplate db;
    private final DashboardFacts facts;
    ReportData(NamedParameterJdbcTemplate db,DashboardFacts facts){this.db=db;this.facts=facts;}

    private static final String WHERE="""
         join account_port ap on ap.port_id=p.id and ap.user_id=:user
         where p.id in (:ports) and (:type='' or v.vessel_type=:type) and (:operation='' or v.operation_type=:operation)
         and %1$s>=:start and %1$s<:end and %1$s<=:asOf order by %1$s desc,1
        """;
    private static final String VOYAGES="""
        select y.voyage_no,v.vessel_no,p.name,d.name,b.name,y.departed_at,y.arrived_at,
          (select u.display_name from voyage_event e join account u on u.id=e.actor_id
           where e.voyage_id=y.id and e.action='APPROVE' and e.new_state='APPROVED' order by e.id desc limit 1),
          (select u.display_name from voyage_event e join account u on u.id=e.actor_id
           where e.voyage_id=y.id and e.action='CLOSE' and e.new_state='CLOSED' order by e.id desc limit 1)
        from voyage y join vessel v on v.id=y.vessel_id join port p on p.id=y.port_id
        left join port d on d.id=y.depart_port_id left join port b on b.id=y.actual_port_id
        """+WHERE.formatted("y.departed_at");
    private static final String ALERTS="""
        select a.id,v.vessel_no,p.name,y.voyage_no,
          case a.kind when 'OFFLINE' then '失联' when 'BOUNDARY' then '作业区越界'
            when 'BAN' then '进入禁区' when 'DISTANCE' then '离岸超距' else a.kind end,
          a.first_at,a.last_at,case a.status when 'OPEN' then '待认领' when 'CLAIMED' then '核实中'
          when 'DISMISSED' then '误报关闭' when 'CONFIRMED' then '已确认' when 'CLOSED' then '已结案'
          when 'RESOLVED' then '已处置' else a.status end,
          (select min(i.responded_at) from incident i where i.alert_id=a.id),
          (select max(s.created_at) from incident i join incident_step s on s.incident_id=i.id
           where i.alert_id=a.id and s.action='ARCHIVE')
        from alert a join voyage y on y.id=a.voyage_id join vessel v on v.id=y.vessel_id join port p on p.id=y.port_id
        """+WHERE.formatted("a.first_at");
    private static final String PENALTIES="""
        select e.id,v.vessel_no,p.name,e.happened_at,e.kind,e.facts,d.title,d.revision,c.clause,
          (select coalesce(sum(l.delta),0) from score_log l where l.violation_id=e.id and l.reversal_id is null),
          (select coalesce(sum(l.delta),0) from score_log l where l.violation_id=e.id),
          case when e.status in ('REVOKED','CANCELLED','VOID') then '已撤销' else '有效' end,
          (select case r.status when 'PENDING' then '待接收' when 'WORKING' then '整改中'
            when 'REVIEW' then '待复核' when 'CLOSED' then '已结案' when 'CANCELLED' then '已取消' else r.status end from rectification r where r.violation_id=e.id order by r.id desc limit 1)
        from violation e join vessel v on v.id=e.vessel_id left join alert a on a.id=e.alert_id
        left join voyage y on y.id=coalesce(e.voyage_id,a.voyage_id)
        left join vessel_history h on h.id=(select h1.id from vessel_history h1 where h1.vessel_id=v.id
          and h1.effective_at<=e.happened_at order by h1.effective_at desc,h1.id desc limit 1)
        join port p on p.id=coalesce(y.port_id,h.port_id,v.port_id)
        left join chunk c on c.id=e.chunk_id left join doc_version d on d.id=c.doc_id
        """+WHERE.formatted("e.happened_at");

    Table read(long user,Scope scope){
        var f=scope.filter();
        var args=new HashMap<String,Object>();
        args.put("user",user);
        args.put("ports",scope.ports());
        args.put("port",Objects.requireNonNullElse(f.port(),0L));
        args.put("type",Objects.toString(f.type(),""));
        args.put("operation",Objects.toString(f.operation(),""));
        args.put("start",f.start().atStartOfDay());
        args.put("end",f.end().plusDays(1).atStartOfDay());
        args.put("asOf",f.end().equals(f.cutoff().toLocalDate())?f.cutoff():f.end().atTime(23,59,59,999000000));
        return switch(f.kind()){
            case VOYAGE -> query(f.kind(),args,VOYAGES,"航次 船号 监管港 出发港 实际返港 出港时间 返港时间 审批人 核销人");
            case ALERT -> query(f.kind(),args,ALERTS,"事件编号 船号 监管港 航次 类型 首发 末次 处置状态 工单首响 工单归档");
            case PENALTY -> query(f.kind(),args,PENALTIES,"编号 船号 监管港 发生时间 类型 违规事实 法规依据 版本 条款 原始分值 净分值 状态 最近整改");
            case QUARTER -> summary(facts.load(args,f.end(),null));
            default -> {
                Metric metric=Metric.valueOf(f.kind().name());
                var items=facts.load(args,f.end(),metric).get(metric);
                yield new Table("记录ID 船号 船名 监管港 作业方式 日期 对象 结果",items.stream()
                    .map(r->List.of(r.id(),r.number(),r.name(),r.port(),r.operation(),r.date().replace('T',' '),r.subject(),r.result())).toList());
            }
        };
    }

    private Table query(Kind kind,Map<String,Object> args,String sql,String columns){
        return new Table(columns,db.query(sql,args,(r,i)->{
            List<String> row=new ArrayList<>();
            for(int j=1;j<=r.getMetaData().getColumnCount();j++){
                String value=Objects.toString(r.getString(j),"—");
                if(kind==Kind.PENALTY&&j==6)value=value.replaceAll("[0-9][0-9 -]{5,}[0-9Xx]","***");
                if(kind==Kind.VOYAGE&&j>=8&&!"—".equals(value))value=value.substring(0,1)+"**";
                row.add(value);
            }
            return row;
        }));
    }
    private static Table summary(Map<Metric,List<Item>> data){
        List<List<String>> rows=new ArrayList<>();
        data.forEach((m,list)->{
            boolean ratio=m==Metric.PASS||m==Metric.RESPONSE;
            long n=ratio?list.stream().filter(Item::met).count():list.size();
            String value=ratio?(list.isEmpty()?"—":String.format(Locale.ROOT,"%.1f%%",100.0*n/list.size())):String.valueOf(n);
            rows.add(List.of(Kind.valueOf(m.name()).title,ratio?String.valueOf(n):"—",ratio?String.valueOf(list.size()):"—",value));
        });
        return new Table("指标 分子 分母 结果",rows);
    }
}
