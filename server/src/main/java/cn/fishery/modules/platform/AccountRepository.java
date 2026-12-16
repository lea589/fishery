package cn.fishery.modules.platform;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Repository
class AccountRepository {
    private final JdbcTemplate db;

    AccountRepository(JdbcTemplate db) { this.db=db; }

    record Account(String id,String login,String name,String org,String orgId,boolean enabled,
                   int version,boolean initialized,String created,String lastLogin,
                   List<String> roles,List<String> ports) {}
    record Page<T>(List<T> items,long total) {}

    static void validatePage(int page,int size) {
        if(page<1 || size<1 || size>100)
            throw new ResponseStatusException(BAD_REQUEST,"页码或每页条数无效");
    }

    private static final String FROM="""
         from account a join org o on o.id=a.org_id
         left join account_profile p on p.user_id=a.id
        """;
    private static final String SELECT="""
        select a.id,a.login,a.display_name,o.name,a.org_id,a.enabled,a.version,
               a.password_hash is not null,a.created_at,p.last_login_at
        """ + FROM;

    Page<Account> page(String keyword, Long role, Boolean enabled,int page,int size) {
        validatePage(page,size);
        String where=" where 1=1";
        List<Object> args=new ArrayList<>();
        if(!keyword.isBlank()) {
            where+=" and (locate(lower(?),lower(a.login))>0 or locate(?,a.display_name)>0 or locate(?,o.name)>0)";
            args.addAll(Collections.nCopies(3,keyword.strip()));
        }
        if(role!=null) {
            where+=" and exists(select 1 from account_role ar where ar.user_id=a.id and ar.role_id=?)";
            args.add(role);
        }
        if(enabled!=null) {
            where+=" and a.enabled=?";
            args.add(enabled);
        }
        long total=db.queryForObject("select count(*) "+FROM+where,Long.class,args.toArray());
        args.add(size);
        args.add((long)(page-1)*size);
        return new Page<>(fetch(where+" order by a.id desc limit ? offset ?",args.toArray()),total);
    }

    Account get(long id) {
        return fetch(" where a.id=?",id).stream().findFirst()
                .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"账号不存在"));
    }

    private List<Account> fetch(String clause,Object... args) {
        var rows=db.query(SELECT+clause,(r,i)->new Account(r.getString(1),r.getString(2),
                r.getString(3),r.getString(4),r.getString(5),r.getBoolean(6),r.getInt(7),
                r.getBoolean(8),r.getString(9),r.getString(10),new ArrayList<>(),new ArrayList<>()),args);
        if(rows.isEmpty()) return rows;
        Map<Long,Account> byId=new HashMap<>();
        rows.forEach(a->byId.put(Long.valueOf(a.id()),a));
        String filter=" where user_id in ("+String.join(",",Collections.nCopies(rows.size(),"?"))+")";
        db.query("select user_id,role_id from account_role"+filter+" order by role_id",
                r->{byId.get(r.getLong(1)).roles().add(r.getString(2));},byId.keySet().toArray());
        db.query("select user_id,port_id from account_port"+filter+" order by port_id",
                r->{byId.get(r.getLong(1)).ports().add(r.getString(2));},byId.keySet().toArray());
        return rows;
    }

    void assign(long id,Set<String> roles,Set<String> ports) {
        db.update("delete from account_role where user_id=?",id);
        for(String role:roles) db.update("insert into account_role(user_id,role_id) values(?,?)",id,role);
        db.update("delete from account_port where user_id=?",id);
        for(String port:ports) db.update("insert into account_port(user_id,port_id) values(?,?)",id,port);
    }
}
