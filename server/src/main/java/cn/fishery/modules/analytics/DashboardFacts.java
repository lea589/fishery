package cn.fishery.modules.analytics;

import cn.fishery.modules.analytics.Dashboard.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DashboardFacts {
    private final NamedParameterJdbcTemplate db;
    DashboardFacts(NamedParameterJdbcTemplate db){this.db=db;}

    // The port is fixed at voyage creation, or taken from the relevant historical snapshot.
    private static final String FIELDS="select v.vessel_no,v.name,concat(p.name,' · ',p.code) port,v.operation_type,";
    private static final String SCOPE="""
         join account_port ap on ap.port_id=p.id and ap.user_id=:user
         where (:port=0 or p.id=:port) and (:type='' or v.vessel_type=:type)
           and (:operation='' or v.operation_type=:operation)
        """;
    private static final String SNAPSHOT_FROM="""
         from vessel v left join vessel_history h on h.id=(
           select h1.id from vessel_history h1 where h1.vessel_id=v.id and h1.effective_at<=:asOf
           order by h1.effective_at desc,h1.id desc limit 1)
         join port p on p.id=coalesce(h.port_id,v.port_id)
        """;
    private static final String SNAPSHOT_FILTER=SCOPE+"""
         and (h.id is not null or (v.created_at<=:asOf and not exists(
           select 1 from vessel_history hx where hx.vessel_id=v.id)))
         and coalesce(h.status,v.status)='ACTIVE'
        """;
    private static final String VOYAGE="""
         join voyage y on y.id=e.voyage_id join vessel v on v.id=y.vessel_id join port p on p.id=y.port_id
        """+SCOPE;
    private static final String FIRST=FIELDS+"""
         e.id,e.checked_at moment,y.voyage_no,e.decision from audit_run e
        """+VOYAGE+"""
         and e.stage='SUBMIT' and e.decision<>'ERROR' and e.checked_at>=:start and e.checked_at<:end and e.checked_at<=:asOf
         and not exists(select 1 from audit_run old_run where old_run.voyage_id=e.voyage_id
           and old_run.stage='SUBMIT' and old_run.decision<>'ERROR'
           and (old_run.checked_at<e.checked_at or (old_run.checked_at=e.checked_at and old_run.id<e.id)))
         order by e.checked_at desc,e.id desc
        """;
    private static final String ALERT=FIELDS+"""
         e.id,e.first_at moment,y.voyage_no,e.kind from alert e
        """+VOYAGE+"""
         and e.first_at>=:start and e.first_at<:end and e.first_at<=:asOf order by e.first_at desc,e.id desc
        """;

    private static String events(String table,String date,String extra,String join){
        return FIELDS+" e.id,e."+date+" moment,"+extra+" from "+table+" e "+join+"""
             join vessel v on v.id=e.vessel_id
             left join vessel_history h on h.id=(select h1.id from vessel_history h1
               where h1.vessel_id=v.id and h1.effective_at<=e.%s order by h1.effective_at desc,h1.id desc limit 1)
             join port p on p.id=coalesce(y.port_id,h.port_id,v.port_id)
            """.formatted(date)+SCOPE+" and e."+date+">=:start and e."+date+"<:end and e."+date+"<=:asOf ";
    }
    private static final String RESPONSE=events("incident","reported_at","e.deadline,e.responded_at",
            "left join alert a on a.id=e.alert_id left join voyage y on y.id=a.voyage_id")+
            " and e.deadline<=:asOf order by e.reported_at desc,e.id desc";
    private static final String VIOLATION=events("violation","happened_at","e.kind",
            "left join alert a on a.id=e.alert_id left join voyage y on y.id=coalesce(e.voyage_id,a.voyage_id)")+
            " and e.status not in ('REVOKED','CANCELLED','VOID') order by e.happened_at desc,e.id desc";

    private static Item item(ResultSet r,String date,String subject,String result,boolean met)throws SQLException{
        return new Item(r.getString("id"),r.getString(1),r.getString(2),r.getString(3),r.getString(4),date,subject,result,met);
    }
    private static String moment(ResultSet r)throws SQLException{
        return r.getTimestamp("moment").toLocalDateTime().withNano(0).toString();
    }
    public Map<Metric,List<Item>> load(Map<String,Object> args,LocalDate end,Metric only){
        var data=new EnumMap<Metric,List<Item>>(Metric.class);
        if(only==null||only==Metric.FLEET)
            data.put(Metric.FLEET,db.query(FIELDS+"v.id "+SNAPSHOT_FROM+SNAPSHOT_FILTER+" order by v.id",args,
                (r,i)->item(r,end.toString(),"监管港在册船舶","在册",true)));
        if(only==null||only==Metric.CERT)data.put(Metric.CERT,certificates(args,end));
        if(only==null||only==Metric.PASS)
            data.put(Metric.PASS,db.query(FIRST,args,(r,i)->{
                var decision=r.getString("decision");
                return item(r,moment(r),r.getString("voyage_no"),switch(decision){
                    case "ALLOW" -> "允许"; case "LIMIT" -> "限制"; default -> "禁止";
                },decision.equals("ALLOW"));
            }));
        if(only==null||only==Metric.BOUNDARY||only==Metric.OFFLINE){
            data.put(Metric.BOUNDARY,new ArrayList<>());
            data.put(Metric.OFFLINE,new ArrayList<>());
            db.query(ALERT,args,r->{
                var kind=switch(r.getString("kind")){
                    case "BOUNDARY","CROSS_BORDER","OUT_OF_BOUNDS","OUT_OF_ZONE","越界","作业区越界" -> Metric.BOUNDARY;
                    case "OFFLINE","LOST","失联","船位失联" -> Metric.OFFLINE;
                    default -> null;
                };
                if(kind!=null)data.get(kind).add(item(r,moment(r),r.getString("voyage_no"),
                        kind==Metric.BOUNDARY?"作业区越界":"失联",false));
            });
        }
        if(only==null||only==Metric.RESPONSE)
            data.put(Metric.RESPONSE,db.query(RESPONSE,args,(r,i)->{
                var first=r.getTimestamp("responded_at");
                var deadline=r.getTimestamp("deadline");
                boolean met=first!=null&&!first.after(deadline);
                boolean missing=first==null||first.toLocalDateTime().isAfter((LocalDateTime)args.get("asOf"));
                return item(r,moment(r),"期限 "+deadline.toLocalDateTime(),met?"按时":missing?"未响应":"超时",met);
            }));
        if(only==null||only==Metric.VIOLATION)
            data.put(Metric.VIOLATION,db.query(VIOLATION,args,(r,i)->item(r,moment(r),r.getString("kind"),"未撤销",false)));
        return data;
    }

    private static final Map<String,String> KINDS=Map.of("REGISTRATION","登记证书","INSPECTION","检验证书",
            "FISHING","捕捞许可证","COMPETENCY","适任证书","INSURANCE","保险凭证");
    private record Subject(Item ship,String crew){}
    private record Cert(String id,LocalDate expires,String state){}
    private List<Item> certificates(Map<String,Object> args,LocalDate end){
        var subjects=new LinkedHashMap<Subject,Map<String,Cert>>();
        for(boolean crew:List.of(false,true)){
            String owner=crew?"a.crew_id":"v.id";
            String joins=crew?"""
                 join assignment a on a.vessel_id=v.id and a.start_at<=:asOf and (a.end_at is null or a.end_at>:asOf)
                """:"";
            joins+=" left join certificate c on c."+(crew?"crew_id":"vessel_id")+"="+owner+
                    " and c.created_at<=:asOf and c.status<>'WITHDRAWN' ";
            String sql=FIELDS+" v.id,"+owner+" subject_id,c.id cert_id,c.kind,c.expires_on,c.status,c.valid_from,c.verified_at,c.updated_at "+
                    SNAPSHOT_FROM+joins+SNAPSHOT_FILTER+
                    " order by v.id,subject_id,c.verified_at desc,c.revision desc,c.id desc";
            db.query(sql,args,r->{
                var subject=new Subject(item(r,"","","",false),crew?r.getString("subject_id"):null);
                var docs=subjects.computeIfAbsent(subject,k->new TreeMap<>());
                var kind=r.getString("kind");
                if(kind==null)return;
                var verified=r.getTimestamp("verified_at");
                var status=r.getString("status");
                boolean historical=r.getTimestamp("updated_at").toLocalDateTime().isAfter((LocalDateTime)args.get("asOf"));
                String state;
                if("REVOKED".equals(status)&&!historical)state="已撤销";
                else if(verified==null||verified.toLocalDateTime().isAfter((LocalDateTime)args.get("asOf"))||
                        !("VERIFIED".equals(status)||"ARCHIVED".equals(status)||"REVOKED".equals(status)))state="未核验";
                else if(r.getDate("valid_from").toLocalDate().isAfter(end))state="未生效";
                else state="";
                var prev=docs.get(kind);
                // Revision numbers restart for a new serial number. Only pending or future
                // replacements permit fallback to an earlier verified document.
                boolean pending=prev!=null&&("未核验".equals(prev.state())||"未生效".equals(prev.state()));
                if(prev==null||(pending&&(state.isEmpty()||"已撤销".equals(state))))
                    docs.put(kind,new Cert(r.getString("cert_id"),r.getDate("expires_on").toLocalDate(),state));
            });
        }
        var items=new ArrayList<Item>();
        subjects.forEach((subject,docs)->{
            var ship=subject.ship();
            boolean crew=subject.crew()!=null;
            for(String kind:crew?List.of("COMPETENCY","INSURANCE"):List.of("REGISTRATION","INSPECTION","FISHING"))
                docs.putIfAbsent(kind,new Cert("—",null,"缺证"));
            docs.forEach((kind,doc)->{
                String result=doc.state();
                if(result.isEmpty()){
                    long days=ChronoUnit.DAYS.between(end,doc.expires());
                    result=days<0?"过期":days<=7?"紧急":days<=30?"临期":"正常";
                }
                items.add(new Item(doc.id(),ship.number(),ship.name(),ship.port(),ship.operation(),
                        Objects.toString(doc.expires(),"—"),(crew?"船员 #"+subject.crew()+" · ":"")+KINDS.getOrDefault(kind,kind),result,false));
            });
        });
        return items;
    }
}
