package cn.fishery.modules.tracking;

import cn.fishery.modules.platform.Sessions;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.*;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.fishery.modules.tracking.TrackingEngine.*;

@RestController
@RequestMapping("/api/v1/positions")
class Positions {
    final TrackingEngine engine;
    final Sessions sessions;
    Positions(TrackingEngine engine,Sessions sessions){this.engine=engine;this.sessions=sessions;}
    record Input(String msgNo,String deviceNo,OffsetDateTime sampledAt,BigDecimal lon,BigDecimal lat,BigDecimal speedKn,BigDecimal heading){}
    record Binding(long id,long voyage){}
    record Item(String status,String reason){}
    static boolean valid(String text,int max){return text!=null&&!text.isBlank()&&text.length()<=max;}
    static void require(boolean ok,String reason){if(!ok)throw new IllegalArgumentException(reason);}
    static BigDecimal number(BigDecimal n,int scale,double max){
        require(n!=null&&Math.abs(n.doubleValue())<=max,"数值缺失或超出范围");
        return n.setScale(scale,RoundingMode.HALF_UP);
    }
    @PostMapping("/batch")
    Result batch(Principal actor,@RequestBody JsonNode body){
        var viewer=sessions.current(actor);
        if(!viewer.permissions().containsAll(List.of("tracking:read","tracking:manage")))throw new ResponseStatusException(FORBIDDEN);
        String source=body.path("source").textValue();
        var points=body.path("points");
        if(!valid(source,32)||!points.isArray()||points.isEmpty()||points.size()>200)throw new ResponseStatusException(BAD_REQUEST,"请提供来源与 1 至 200 个采样点");
        List<Item> items=new ArrayList<>();
        int accepted=0,duplicates=0;
        for(var raw:points){
            try{
                Input input;
                try{input=engine.json.treeToValue(raw,Input.class);}catch(Exception e){throw new IllegalArgumentException("采样格式错误");}
                var result=engine.tx.execute(s->accept(Long.parseLong(viewer.id()),source,input));
                items.add(result);accepted++;
            }catch(DuplicateKeyException e){
                if(engine.db.queryForList("select id from track_point where source=? and msg_no=?",Long.class,source,raw.path("msgNo").asText()).isEmpty())throw e;
                duplicates++;items.add(new Item("DUPLICATE","来源与消息号重复"));
            }catch(IllegalArgumentException e){
                String reason=e.getMessage()==null||e.getMessage().length()>200?"无效采样或围栏":e.getMessage();
                engine.db.update("insert into point_error(raw_json,reason) values(?,?)",engine.encode(Map.of("source",source,"point",raw)),reason);
                items.add(new Item("REJECTED",reason));
            }
        }
        return Result.ok(Map.of("items",items,"accepted",accepted,"duplicates",duplicates,"rejected",items.size()-accepted-duplicates));
    }
    private Item accept(long user,String source,Input p){
        require(p!=null&&valid(p.deviceNo,64)&&valid(p.msgNo,96)&&p.sampledAt!=null,"缺少设备、消息号或采样时间");
        var time=now();
        require(p.sampledAt.getYear()>=999&&p.sampledAt.getYear()<=9999,"采样时间超出范围");
        var at=p.sampledAt.atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        require(!at.isAfter(time)&&at.getYear()>=1000,"采样时间超前或无效");
        var lon=number(p.lon,7,180);
        var lat=number(p.lat,7,90);
        var speed=p.speedKn==null?null:number(p.speedKn,2,99999999999d);
        var heading=p.heading==null?null:number(p.heading,2,360);
        require((speed==null||p.speedKn.signum()>=0)&&(heading==null||p.heading.signum()>=0&&heading.doubleValue()<360),"航速或航向无效");
        var db=engine.db;
        var matches=db.query("""
            select b.id,y.id from device_binding b join voyage y on y.vessel_id=b.vessel_id
            where b.device_no=? and (b.device_no not like 'SIM-%' or b.device_no=concat('SIM-',y.id)) and b.start_at<=? and (b.end_at is null or b.end_at>?)
            and y.state='AT_SEA' and y.departed_at<=?
            """,(r,i)->new Binding(r.getLong(1),r.getLong(2)),p.deviceNo,at,at,at);
        require(matches.size()==1,"未匹配唯一可管理的在海航次");
        var b=matches.get(0);
        var trip=engine.lock(b.voyage);
        require(trip!=null&&!db.queryForList("select port_id from account_port where user_id=? and port_id=?",Long.class,user,trip.port()).isEmpty(),
            "未匹配唯一可管理的在海航次");
        var last=engine.latest(trip.id());
        boolean late=last!=null&&!at.isAfter(last.time());
        if(!db.queryForList("select id from track_point where source=? and msg_no=?",Long.class,source,p.msgNo).isEmpty())
            throw new DuplicateKeyException("来源与消息号重复");
        if(!db.queryForList("select id from track_point where voyage_id=? and sampled_at=?",Long.class,trip.id(),at).isEmpty())
            throw new IllegalArgumentException("同一采样时刻已有船位");
        db.update("insert into track_point(source,msg_no,voyage_id,binding_id,sampled_at,lon,lat,speed_kn,heading) values(?,?,?,?,?,?,?,?,?)",
            source,p.msgNo,trip.id(),b.id,at,lon,lat,speed,heading);
        if(!late)engine.evaluate(trip,engine.latest(trip.id()),now());
        return new Item("ACCEPTED",late?"历史补点":"已更新船位");
    }
}
