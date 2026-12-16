package cn.fishery.modules.platform;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
class DirectoryRepository {
    private final JdbcTemplate db;
    DirectoryRepository(JdbcTemplate db) { this.db=db; }

    record Org(String id,String name,String parentId,int version,int accounts,int ports) {}
    record Option(String id,String name,String parentId) {}
    record Port(String id,String code,String name,String orgId,int version,int accounts,int vessels,int registries) {}

    List<Org> organizations() {
        return db.query("""
            select o.id,o.name,o.parent_id,o.version,
              (select count(*) from account a where a.org_id=o.id),
              (select count(*) from port p where p.org_id=o.id)
            from org o order by o.id
            """,(r,i)->new Org(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getInt(5),r.getInt(6)));
    }

    List<Option> options() {
        return db.query("select id,name,parent_id from org order by id",
                (r,i)->new Option(r.getString(1),r.getString(2),r.getString(3)));
    }

    private static final String PORTS="""
        select p.id,p.code,p.name,p.org_id,p.version,
          (select count(*) from account_port a where a.port_id=p.id),
          (select count(*) from vessel v where v.port_id=p.id),
          (select count(*) from vessel v where v.registry_id=p.id)
        from port p
        """;

    private List<Port> query(String clause,Object... args) {
        return db.query(PORTS+clause,(r,i)->new Port(r.getString(1),r.getString(2),r.getString(3),
                r.getString(4),r.getInt(5),r.getInt(6),r.getInt(7),r.getInt(8)),args);
    }

    Optional<Port> port(long id) {
        return query(" where p.id=?",id).stream().findFirst();
    }

    AccountRepository.Page<Port> ports(String keyword,Long orgId,int page,int size) {
        AccountRepository.validatePage(page,size);
        String where=" where 1=1";
        List<Object> args=new ArrayList<>();
        if(!keyword.isBlank()){
            where+=" and (locate(lower(?),lower(p.name))>0 or locate(upper(?),upper(p.code))>0)";
            args.add(keyword.strip());
            args.add(keyword.strip());
        }
        if(orgId!=null){ where+=" and p.org_id=?"; args.add(orgId); }
        long total=db.queryForObject("select count(*) from port p"+where,Long.class,args.toArray());
        args.add(size);
        args.add((long)(page-1)*size);
        return new AccountRepository.Page<>(query(where+" order by p.id desc limit ? offset ?",args.toArray()),total);
    }

    // Serialize hierarchy changes before validating ancestors and sibling names.
    void lockTree() { db.queryForList("select id from org order by id for update",Long.class); }

    long insert(String sql,Object... args) {
        var key=new GeneratedKeyHolder();
        db.update(connection->{
            var statement=connection.prepareStatement(sql,new String[]{"id"});
            for(int i=0;i<args.length;i++) statement.setObject(i+1,args[i]);
            return statement;
        },key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }
}
