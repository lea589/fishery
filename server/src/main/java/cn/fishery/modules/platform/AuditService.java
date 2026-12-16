package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.time.LocalDate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class AuditService {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    AuditService(JdbcTemplate db,ObjectMapper json) {
        this.db=db;
        this.json=json;
    }

    public Result write(long actor,String action,String target,Object before,Object after) {
        return write(actor,action,target,before,after,"");
    }

    public Result write(long actor,String action,String target,Object before,Object after,String reason) {
        Result result=Result.ok(target);
        append(actor,action,target,result,Map.of("before",before,"after",after,"reason",reason));
        return result;
    }

    private void append(Long actor,String action,String target,Result result,Object detail) {
        try {
            db.update("insert into operation_log(actor_id,action,target,request_id,detail) values(?,?,?,?,?)",
                    actor,action,target,result.requestId(),json.writeValueAsString(detail));
        } catch(com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Long account(String login) {
        if(login==null||login.length()>64)return null;
        return db.queryForList("select id from account where login=?",Long.class,login).stream().findFirst().orElse(null);
    }

    void authentication(String login,String action,String remote,Result result) {
        String address="未知";
        if(remote!=null && remote.contains(":")) address=remote.substring(0,remote.indexOf(':'))+":…";
        else if(remote!=null && remote.contains(".")) address=remote.substring(0,remote.lastIndexOf('.')+1)+"*";
        append(account(login),action,address,result,Map.of("reason",action.equals("LOGIN_FAILED")?"账号或密码有误":""));
    }

    void failure(String login,String route,int status,Result result) {
        String category=switch(status) {
            case 401 -> "登录已失效";
            case 403 -> "无操作权限";
            case 404 -> "记录不存在";
            case 409 -> "数据冲突";
            default -> status>=500?"服务异常":"请求未通过校验";
        };
        append(account(login),"OP_FAILED",route,result,Map.of("reason",category,"status",status));
    }

    record Entry(String id,String actor,String login,String action,String target,String time,String request,
                 boolean failed,String reason,JsonNode detail) {}

    AccountRepository.Page<Entry> logs(String actor,String action,LocalDate start,LocalDate end,int page,int size,
                                       boolean includeDetail,boolean login,Boolean failed,String request) {
        AccountRepository.validatePage(page,size);
        if(start!=null && end!=null && start.isAfter(end))
            throw new ResponseStatusException(BAD_REQUEST,"起始日期不能晚于结束日期");
        String filter=" from operation_log l left join account a on a.id=l.actor_id where l.action "+
                (login?"in":"not in")+" ('LOGIN_OK','LOGIN_FAILED','LOGOUT') ";
        if(failed!=null) filter+=" and l.action "+(failed?"in":"not in")+" ('OP_FAILED','LOGIN_FAILED')";
        List<Object> args=new ArrayList<>();
        if(!request.isBlank()) { filter+=" and l.request_id=?"; args.add(request.strip()); }
        if(!actor.isBlank()) {
            filter+=" and (locate(?,a.display_name)>0 or locate(lower(?),lower(a.login))>0)";
            args.add(actor.strip());
            args.add(actor.strip());
        }
        if(!action.isBlank()) { filter+=" and l.action=?"; args.add(action); }
        if(start!=null) { filter+=" and l.created_at>=?"; args.add(start.atStartOfDay()); }
        if(end!=null) { filter+=" and l.created_at<?"; args.add(end.plusDays(1).atStartOfDay()); }
        long total=db.queryForObject("select count(*) "+filter,Long.class,args.toArray());
        args.add(size);
        args.add((long)(page-1)*size);
        var rows=db.query("""
            select l.id,coalesce(a.display_name,'未识别账号'),coalesce(a.login,''),l.action,l.target,l.created_at,l.request_id,l.detail
            """+filter+" order by l.id desc limit ? offset ?",(r,i)->{
            var data=detail(r.getString(8));
            String key=r.getString(4);
            boolean error="LOGIN_FAILED".equals(key)||"OP_FAILED".equals(key);
            return new Entry(r.getString(1),r.getString(2),r.getString(3),key,r.getString(5),r.getString(6),r.getString(7),
                    error,error||includeDetail?data.path("reason").asText(""):"",includeDetail?data:null);
        },args.toArray());
        return new AccountRepository.Page<>(rows,total);
    }

    private JsonNode detail(String data) {
        try {
            return json.readTree(data);
        } catch(com.fasterxml.jackson.core.JsonProcessingException e) {
            return json.createObjectNode();
        }
    }
}
