package cn.fishery.modules.fleet;

import cn.fishery.modules.platform.Sessions;
import java.security.Principal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class FleetAccess {
    final JdbcTemplate db;
    final FleetMapper mapper;
    private final Sessions sessions;
    FleetAccess(JdbcTemplate db,FleetMapper mapper,Sessions sessions){
        this.db=db;this.mapper=mapper;this.sessions=sessions;
    }
    static ResponseStatusException invalid(String reason){return new ResponseStatusException(BAD_REQUEST,reason);}
    static ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"未找到档案或关联记录");}
    static void changed(boolean ok){
        if(!ok)throw new ResponseStatusException(CONFLICT,"记录已变更，请重新打开档案");
    }
    static String text(String value,String label,int max){
        if(value==null||value.isBlank()||value.strip().length()>max)throw invalid(label+"须为 1 至 "+max+" 个字符");
        return value.strip();
    }
    Sessions.Viewer viewer(Principal actor){
        var viewer=sessions.current(actor);
        if(!viewer.permissions().containsAll(List.of("fleet:read","fleet:detail")))
            throw new ResponseStatusException(FORBIDDEN,"无档案详情权限");
        return viewer;
    }
    long require(Principal actor,String action){
        var viewer=viewer(actor);
        if(!viewer.permissions().contains("fleet:"+action))throw new ResponseStatusException(FORBIDDEN,"无此项操作权限");
        return Long.parseLong(viewer.id());
    }
    boolean manages(long user,String port){
        return !db.queryForList("select id from account_port where user_id=? and port_id=?",Long.class,user,port).isEmpty();
    }
    void requirePort(long user,String port){
        if(port==null||!manages(user,port))throw new ResponseStatusException(FORBIDDEN,"请选择本人管辖的监管港");
    }
    Vessel read(long user,long id){
        var ship=mapper.find(user,id);
        if(ship==null)throw missing();
        return ship;
    }
    Vessel lock(long user,long id,Integer version){
        var versions=db.queryForList("select version from vessel where id=? for update",Integer.class,id);
        if(versions.isEmpty())throw missing();
        var ship=read(user,id);
        requirePort(user,ship.portId());
        changed(versions.get(0).equals(version)&&ship.version()==version);
        if("CANCELLED".equals(ship.status()))throw invalid("注销档案仅可查阅");
        return ship;
    }
}
