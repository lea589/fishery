package cn.fishery.modules.crew;

import cn.fishery.modules.platform.Sessions;
import java.security.Principal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class CrewAccess {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    final JdbcTemplate db;
    private final Sessions sessions;
    CrewAccess(JdbcTemplate db,Sessions sessions){this.db=db;this.sessions=sessions;}

    long user(Principal actor,String operation){
        var permissions=sessions.current(actor);
        if(!permissions.permissions().contains("crew:read")||!permissions.permissions().contains("crew:"+operation))
            throw new ResponseStatusException(FORBIDDEN,"无此项船员管理权限");
        return Long.parseLong(permissions.id());
    }
    static ResponseStatusException invalid(String reason){return new ResponseStatusException(BAD_REQUEST,reason);}
    static ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"船员或关联记录不存在");}
    static void check(boolean ok){
        if(!ok)throw new ResponseStatusException(CONFLICT,"数据已变更，请刷新后重试");
    }
    static String text(String value,int max,String label){
        if(value==null||value.isBlank()||value.strip().length()>max)throw invalid("请填写有效的"+label);
        return value.strip();
    }
    static String number(String input){
        String n=text(input,64,"证件号").toUpperCase(Locale.ROOT);
        if(!n.matches("[A-Z0-9-]{5,64}"))throw invalid("证件号须为 5 至 64 位字母、数字或短横线");
        return n;
    }

    // Registration port controls maintenance. A receiving port can see staff currently aboard its vessels.
    static final String FROM="""
        from crew c join crew_register g on g.crew_id=c.id join port p on p.id=g.port_id
        left join assignment a on a.crew_id=c.id and a.start_at<=current_timestamp(3)
             and (a.end_at is null or a.end_at>current_timestamp(3))
        left join vessel v on v.id=a.vessel_id
        left join account_port home on home.port_id=g.port_id and home.user_id=?
        left join account_port local_port on local_port.port_id=v.port_id and local_port.user_id=?
        where (home.id is not null or local_port.id is not null)
        """;
    void registered(long user,long crew,boolean lock){
        if(db.queryForList("""
            select c.id from crew c join crew_register g on g.crew_id=c.id join account_port ap on ap.port_id=g.port_id
            where c.id=? and ap.user_id=?
            """+(lock?" for update":""),Long.class,crew,user).isEmpty())throw missing();
    }
    void visible(long user,long crew){
        if(db.queryForList("select c.id "+FROM+" and c.id=?",Long.class,user,user,crew).isEmpty())throw missing();
    }
}
