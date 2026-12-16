package cn.fishery.modules.voyage;

import cn.fishery.modules.compliance.VesselFacts.Ship;
import cn.fishery.modules.platform.Sessions;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class VoyageStore {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    static LocalDateTime now(){return LocalDateTime.now(ZONE).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);}
    static LocalDateTime local(OffsetDateTime value){return value.atZoneSameInstant(ZONE).toLocalDateTime();}
    static ResponseStatusException bad(String message){return new ResponseStatusException(BAD_REQUEST,message);}
    static ResponseStatusException stale(){return new ResponseStatusException(CONFLICT,"航次已变更，请刷新详情后再操作");}
    static ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"未找到可访问的航次或船舶");}
    record Actor(long id,List<String> permissions){
        boolean can(String op){return permissions.contains("voyage:"+op);}
    }
    record Boat(Ship ship,long port,String ground,String status,boolean mine){}
    record Member(long id,String name,String duty,long assignment,int version){}
    record Plan(long vesselId,long departPort,long returnPort,OffsetDateTime start,OffsetDateTime end,
                String zone,String operation,List<Long> crew,String contact){
        Plan {
            if(start!=null)start=start.atZoneSameInstant(ZONE).toOffsetDateTime();
            if(end!=null)end=end.atZoneSameInstant(ZONE).toOffsetDateTime();
        }
    }
    record Trip(long id,String number,long vessel,long port,long applicant,String state,int version,Plan plan,
                LocalDateTime departed,LocalDateTime arrived,Long actualPort,long declaration,int revision,String status){}
    final JdbcTemplate db;
    final ObjectMapper json;
    private final Sessions sessions;
    VoyageStore(JdbcTemplate db,ObjectMapper json,Sessions sessions){this.db=db;this.json=json;this.sessions=sessions;}
    Actor actor(Principal principal){
        var viewer=sessions.current(principal);
        if(!viewer.permissions().contains("voyage:read"))throw new ResponseStatusException(FORBIDDEN,"无报备权限");
        return new Actor(Long.parseLong(viewer.id()),viewer.permissions());
    }
    String encode(Object o){
        try{return json.writeValueAsString(o);}catch(Exception ex){throw new IllegalStateException(ex);}
    }
    <T> T decode(String text,Class<T> type){
        try{return json.readValue(text,type);}catch(Exception ex){throw new IllegalStateException("航次数据读取失败",ex);}
    }
    long lastId(){return db.queryForObject("select last_insert_id()",Long.class);}
    static final String MINE="""
        (v.owner_id=? or exists(select 1 from vessel_acl x where x.vessel_id=v.id and x.user_id=?
        and x.start_at<=current_timestamp(3) and (x.end_at is null or x.end_at>current_timestamp(3))))
        """;
    static final String STAFF=" exists(select 1 from account_port p where p.port_id=y.port_id and p.user_id=?) ";
    static final String SCOPE="("+MINE+" or "+STAFF+")";
    Boat boat(Actor actor,long vessel,boolean lock){
        return db.query("""
            select v.id,concat(v.vessel_no,' · ',v.name),v.vessel_type,v.tonnage,v.power_kw,v.operation_type,
            v.version,v.port_id,v.ground,v.status,
            """+MINE+" from vessel v where v.id=?"+(lock?" for update":""),
            (r,i)->new Boat(new Ship(r.getLong(1),r.getString(2),r.getString(3),r.getBigDecimal(4),r.getBigDecimal(5),
            r.getString(6),r.getInt(7)),r.getLong(8),r.getString(9),r.getString(10),r.getBoolean(11)),
            actor.id(),actor.id(),vessel).stream().findFirst().orElseThrow(VoyageStore::missing);
    }
    long vessel(long id){
        return db.queryForList("select vessel_id from voyage where id=?",Long.class,id).stream().findFirst().orElseThrow(VoyageStore::missing);
    }
    Trip trip(Actor a,long id,boolean lock){
        return db.query("""
            select y.*,d.id declaration_id,d.revision,d.status declaration_status
            from voyage y join vessel v on v.id=y.vessel_id left join declaration d on d.id=(
                select max(l.id) from declaration l where l.voyage_id=y.id)
            where y.id=? and
            """+SCOPE+(lock?" for update":""),
            (r,i)->new Trip(id,r.getString("voyage_no"),r.getLong("vessel_id"),r.getLong("port_id"),
                r.getLong("applicant_id"),r.getString("state"),r.getInt("version"),decode(r.getString("plan"),Plan.class),
                r.getObject("departed_at",LocalDateTime.class),r.getObject("arrived_at",LocalDateTime.class),
                r.getObject("actual_port_id",Long.class),r.getLong("declaration_id"),r.getInt("revision"),r.getString("declaration_status")),
            id,a.id(),a.id(),a.id()).stream().findFirst().orElseThrow(VoyageStore::missing);
    }
    List<String> actions(Actor a,Trip t,Boat b){
        boolean owner=b.mine()&&a.can("apply");
        boolean staff=a.id()!=t.applicant()&&!db.queryForList("select port_id from account_port where port_id=? and user_id=?",Long.class,t.port(),a.id()).isEmpty();
        boolean approve=staff&&a.can("approve");
        List<String> ops=new ArrayList<>();
        switch(t.state()){
            case "DRAFT","CORRECTION" -> {
                if("REVIEW".equals(t.status())){
                    if(approve)ops.addAll(List.of("RECHECK","RETURN"));
                    if(owner)ops.add("WITHDRAW");
                }else if(owner){
                    ops.addAll(List.of("EDIT","PRECHECK","SUBMIT"));
                    if("LIMIT".equals(t.status()))ops.add("REQUEST_REVIEW");
                }
                if(owner)ops.add("CANCEL");
            }
            case "PENDING" -> {
                if(approve)ops.addAll(List.of("APPROVE","RETURN"));
                if(owner)ops.add("WITHDRAW");
            }
            case "APPROVED" -> {if(approve)ops.addAll(List.of("DEPART","CANCEL"));}
            case "AT_SEA" -> {if(owner)ops.add("ARRIVE");}
            case "RETURNED" -> {if(staff&&a.can("close"))ops.addAll(List.of("CLOSE","REJECT_ARRIVAL"));}
        }
        return ops;
    }
    List<Member> roster(long vessel,LocalDateTime at){
        return db.query("""
            select c.id,c.name,a.duty,a.id,a.version from assignment a join crew c on c.id=a.crew_id
            where a.vessel_id=? and a.start_at<=? and (a.end_at is null or a.end_at>?) order by c.id
            """,(r,i)->new Member(r.getLong(1),r.getString(2),r.getString(3),r.getLong(4),r.getInt(5)),vessel,at,at);
    }
    List<String> zones(Boat b,LocalDateTime at){
        var list=db.queryForList("""
            select concat(f.code,' V',f.revision,' · ',f.name) from vessel_zone z join fence f on z.fence_id=f.id
            where z.vessel_id=? and f.kind in ('WORK','FISHING','FISHING_AREA','WORK_ZONE','作业区')
            and f.valid_from<=? and (f.valid_to is null or f.valid_to>?) order by f.id
            """,String.class,b.ship().id(),at,at);
        if(list.isEmpty()&&db.queryForList("select fence_id from vessel_zone where vessel_id=?",Long.class,b.ship().id()).isEmpty())
            return List.of(b.ground());
        return list;
    }
    void port(long id){
        if(db.queryForList("select id from port where id=?",Long.class,id).isEmpty())throw bad("请选择有效的港口");
    }
    void checkPlan(Boat b,Plan p){
        if(p==null||p.vesselId()!=b.ship().id()||p.start()==null||p.end()==null||!p.end().isAfter(p.start())
                ||local(p.start()).getYear()<1000||local(p.end()).getYear()>9999||p.start().getNano()!=0||p.end().getNano()!=0)
            throw bad("请核对船舶与计划时间，返港须晚于出港");
        port(p.departPort());port(p.returnPort());
        if(!"ACTIVE".equals(b.status())||!b.ship().operation().equals(p.operation())||p.zone()==null||p.zone().isBlank()
            ||!zones(b,local(p.start())).contains(p.zone()))throw bad("请核对在册状态、作业类型和核定作业区");
        if(p.contact()==null||p.contact().isBlank()||p.contact().length()>100)throw bad("请填写联系人及联系方式（100 字以内）");
        if(p.crew()==null||p.crew().size()>200||p.crew().stream().anyMatch(Objects::isNull)||new HashSet<>(p.crew()).size()!=p.crew().size()
            ||!roster(p.vesselId(),local(p.start())).stream().map(Member::id).toList().containsAll(p.crew()))
            throw bad("请重新选择预计出港时有效的任职人员");
    }
}
