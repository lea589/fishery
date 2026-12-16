package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.security.Principal;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class RoleService {
    private final JdbcTemplate db;
    private final Sessions sessions;
    private final AuditService audit;
    private final NoticeService notices;

    public RoleService(JdbcTemplate db,NoticeService notices,Sessions sessions,AuditService audit) {
        this.db=db;
        this.sessions=sessions;
        this.audit=audit;
        this.notices=notices;
    }

    record Create(String code,String name,Set<String> permissions) {}
    record Edit(Integer version,String name,Set<String> permissions) {}
    record Delete(Integer version) {}
    private record Role(String code,String name,int version) {}
    private record Permission(String id,String code,String parentId) {}

    private long operator(Principal actor) {
        var viewer=sessions.current(actor);
        if(!viewer.permissions().contains("iam:manage"))
            throw new ResponseStatusException(FORBIDDEN,"无角色管理权限");
        return Long.parseLong(viewer.id());
    }

    private Role lock(long id,Integer version) {
        var role=db.query("select code,name,version from app_role where id=? for update",
                (r,i)->new Role(r.getString(1),r.getString(2),r.getInt(3)),id).stream()
                .findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"角色不存在"));
        if(role.code().equals("ADMIN")) throw new ResponseStatusException(FORBIDDEN,"内置管理员不可修改");
        if(version==null || role.version()!=version)
            throw new ResponseStatusException(CONFLICT,"角色已变更，请刷新后重试");
        return role;
    }

    private String validate(String name,Set<String> ids) {
        if(name==null || name.isBlank() || name.strip().length()>48)
            throw new ResponseStatusException(BAD_REQUEST,"角色名称须为 1 至 48 个字符");
        if(ids==null) throw new ResponseStatusException(BAD_REQUEST,"请提交权限列表");
        var permissions=db.query("select id,code,parent_id from permission",
                (r,i)->new Permission(r.getString(1),r.getString(2),r.getString(3)));
        Set<String> allowed=new HashSet<>();
        for(var permission:permissions) {
            if(permission.code().equals("iam:manage")) continue;
            allowed.add(permission.id());
            if(ids.contains(permission.id()) && permission.parentId()!=null && !ids.contains(permission.parentId()))
                throw new ResponseStatusException(BAD_REQUEST,"请同时选择对应的上级权限");
        }
        if(!allowed.containsAll(ids)) throw new ResponseStatusException(BAD_REQUEST,"包含不可分配的权限");
        return name.strip();
    }

    private void assign(long id,Set<String> permissions) {
        db.update("delete from role_permission where role_id=?",id);
        for(String permission:permissions)
            db.update("insert into role_permission(role_id,permission_id) values(?,?)",id,permission);
    }

    private Map<String,Object> snapshot(long id,String code,String name) {
        var labels=db.queryForList("""
            select p.name from role_permission rp join permission p on p.id=rp.permission_id
            where rp.role_id=? order by p.id
            """,String.class,id);
        return Map.of("code",code,"name",name,"permissions",labels);
    }

    @Transactional
    public Result create(Principal actor,Create input) {
        long operator=operator(actor);
        String code=Objects.toString(input.code(),"").strip().toUpperCase(Locale.ROOT);
        if(!code.matches("[A-Z][A-Z0-9_]{1,47}"))
            throw new ResponseStatusException(BAD_REQUEST,"角色编码须以字母开头，使用 2 至 48 位字母、数字或下划线");
        if(Set.of("ADMIN","STAFF","OWNER").contains(code))
            throw new ResponseStatusException(CONFLICT,"该编码已由内置角色使用");
        String name=validate(input.name(),input.permissions());
        try {
            db.update("insert into app_role(code,name) values(?,?)",code,name);
        } catch(DuplicateKeyException e) {
            throw new ResponseStatusException(CONFLICT,"角色编码已存在");
        }
        long id=db.queryForObject("select id from app_role where code=?",Long.class,code);
        assign(id,input.permissions());
        return audit.write(operator,"IAM_ROLE_CREATE","role:"+id,Map.of(),snapshot(id,code,name));
    }

    @Transactional
    public Result update(Principal actor,long id,Edit input) {
        long operator=operator(actor);
        var role=lock(id,input.version());
        String name=validate(input.name()==null?role.name():input.name(),input.permissions());
        var before=snapshot(id,role.code(),role.name());
        var previous=new HashSet<>(db.queryForList("select permission_id from role_permission where role_id=?",String.class,id));
        db.update("update app_role set name=?,version=version+1 where id=?",name,id);
        assign(id,input.permissions());
        if(!name.equals(role.name())||!previous.equals(input.permissions())) {
            for(long user:db.queryForList("select user_id from account_role where role_id=?",Long.class,id))
                notices.account(user,"所属角色的名称或权限已调整",true);
        }
        return audit.write(operator,"IAM_ROLE","role:"+id,before,snapshot(id,role.code(),name));
    }

    @Transactional
    public Result delete(Principal actor,long id,Delete input) {
        long operator=operator(actor);
        var role=lock(id,input.version());
        if(Set.of("STAFF","OWNER").contains(role.code()))
            throw new ResponseStatusException(FORBIDDEN,"预置角色不可删除");
        if(!db.queryForList("select id from account_role where role_id=? limit 1 for update",Long.class,id).isEmpty())
            throw new ResponseStatusException(CONFLICT,"角色仍有关联用户，请先在用户管理中调整角色");
        var before=snapshot(id,role.code(),role.name());
        db.update("delete from role_permission where role_id=?",id);
        db.update("delete from app_role where id=?",id);
        return audit.write(operator,"IAM_ROLE_DELETE","role:"+id,before,Map.of());
    }
}
