package cn.fishery.modules.fleet;

import cn.fishery.shared.Result;
import cn.fishery.modules.platform.Sessions;
import cn.fishery.modules.platform.ParameterService;
import java.util.*;
import java.math.BigDecimal;
import java.security.Principal;
import org.apache.ibatis.annotations.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

record Vessel(String id,String number,String name,String port,String registry,String owner,
              String type,String operation,String ground,String status,BigDecimal length,
              BigDecimal tonnage,BigDecimal power,String portId,String registryId,String ownerId,int version) {}

record VesselRow(String id,String number,String name,String port,String operation,BigDecimal tonnage,String status) {}

record Choice(String id,String name,String code) {}
record StatusCount(String status,long count) {}

@Mapper
interface FleetMapper {
    String FIELDS = """
        select v.id,v.vessel_no,v.name,p.name as port,r.name as registry,a.display_name,
               v.vessel_type,v.operation_type,v.ground,v.status,v.length_m,v.tonnage,v.power_kw,v.port_id,v.registry_id,v.owner_id,v.version
        """;
    String SCOPE = """
        from vessel v join port p on p.id=v.port_id join port r on r.id=v.registry_id
        join account a on a.id=v.owner_id
        where (v.owner_id=#{uid}
          or exists(select 1 from account_port ap where ap.user_id=#{uid} and ap.port_id=v.port_id)
          or (v.status<>'CANCELLED' and exists(select 1 from vessel_acl ac where ac.user_id=#{uid} and ac.vessel_id=v.id
                     and ac.start_at<=current_timestamp(3) and (ac.end_at is null or ac.end_at>current_timestamp(3)))))
        """;
    String FILTER = """
        and (#{keyword}='' or locate(#{keyword},v.name)>0 or locate(#{keyword},v.vessel_no)>0 or locate(#{keyword},p.name)>0)
        and (#{port}='' or v.port_id=#{port})
        and (#{operation}='' or v.operation_type=#{operation})
        and (#{type}='' or v.vessel_type=#{type})
        and (#{status}='' or v.status=#{status})
        """;
    @Select("select v.status,count(*) "+SCOPE+" group by v.status order by v.status")
    List<StatusCount> totals(long uid);
    @Select("select distinct p.id,p.name,p.code "+SCOPE+" order by p.id")
    List<Choice> ports(long uid);
    @Select("select v.id,v.vessel_no,v.name,p.name as port,v.operation_type,v.tonnage,v.status "+SCOPE+FILTER+" order by v.id")
    List<VesselRow> export(long uid,String keyword,String status,String type,String operation,String port);
    @Select(FIELDS+SCOPE+" and v.id=#{id}")
    @Options(flushCache=Options.FlushCachePolicy.TRUE)
    Vessel find(long uid,long id);
    @Select("select v.id,v.vessel_no,v.name,p.name as port,v.operation_type,v.tonnage,v.status "+SCOPE+FILTER+" order by v.id limit #{size} offset #{offset}")
    List<VesselRow> page(long uid,String keyword,String status,String type,String operation,String port,int size,long offset);
    @Select("select count(*) "+SCOPE+FILTER)
    long count(long uid,String keyword,String status,String type,String operation,String port);
}

@RestController
@RequestMapping("/api/v1/vessels")
public class Fleet {
    final Sessions sessions;
    final FleetMapper mapper;
    final ParameterService parameters;
    public Fleet(Sessions sessions,FleetMapper mapper,ParameterService parameters) {
        this.sessions=sessions; this.mapper=mapper; this.parameters=parameters;
    }

    private long allowed(Principal actor,boolean detail) {
        var viewer=sessions.current(actor);
        if(!viewer.permissions().contains("fleet:read") || (detail && !viewer.permissions().contains("fleet:detail"))) throw new ResponseStatusException(FORBIDDEN,"无权查阅档案");
        return Long.parseLong(viewer.id());
    }

    @GetMapping
    Result list(Principal actor,@RequestParam(defaultValue="") String keyword,
        @RequestParam(defaultValue="") String type,@RequestParam(defaultValue="") String operation,
        @RequestParam(defaultValue="") String status,@RequestParam(defaultValue="") String port,@RequestParam(defaultValue="1") int page,
        @RequestParam(name="size",required=false) Integer requestedSize) {
        long uid=allowed(actor,false);
        int size=requestedSize==null?parameters.pageSize("fleet.page_size"):requestedSize;
        if(!port.matches("[0-9]{0,18}") || size<1 || size>100 || page<1 || keyword.length()>100 || type.length()>32 || operation.length()>32 || status.length()>24)
            throw new ResponseStatusException(BAD_REQUEST,"请检查搜索条件及分页参数");
        String term=keyword.trim();
        return Result.ok(Map.of("size",size,"items",mapper.page(uid,term,status,type,operation,port,size,(page-1L)*size),
                "total",mapper.count(uid,term,status,type,operation,port)));
    }

    @GetMapping("/ports")
    Result ports(Principal actor){return Result.ok(mapper.ports(allowed(actor,false)));}

    @GetMapping("/overview")
    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public Result overview(Principal actor) {
        long uid=allowed(actor,false);
        return Result.ok(Map.of("counts",mapper.totals(uid),
                "pending",mapper.page(uid,"","PENDING","","","",5,0)));
    }

    @GetMapping("/{id}")
    Result detail(Principal actor,@PathVariable long id) {
        var vessel=mapper.find(allowed(actor,true),id);
        if(vessel==null) throw new ResponseStatusException(NOT_FOUND,"未找到档案");
        return Result.ok(vessel);
    }
}
