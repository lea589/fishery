package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import cn.fishery.modules.platform.DirectoryRepository.Org;
import cn.fishery.modules.platform.DirectoryRepository.Port;
import java.security.Principal;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class DirectoryService {
    private final DirectoryRepository directory;
    private final JdbcTemplate db;
    private final Sessions sessions;
    private final AuditService audit;

    public DirectoryService(DirectoryRepository directory,JdbcTemplate db,Sessions sessions,AuditService audit) {
        this.directory=directory;
        this.db=db;
        this.sessions=sessions;
        this.audit=audit;
    }

    record OrgEdit(String name,Long parentId,Integer version) {}
    record PortEdit(String name,String code,Long orgId,Integer version) {}
    record Delete(Integer version) {}

    private long require(Principal actor,String resource,boolean write) {
        var viewer=sessions.current(actor);
        String code="directory:"+resource;
        if(!viewer.permissions().contains(code) || (write && !viewer.permissions().contains(code+":write")))
            throw new ResponseStatusException(FORBIDDEN,"无此操作权限");
        return Long.parseLong(viewer.id());
    }

    @Transactional(readOnly=true)
    public Result organizations(Principal actor) {
        require(actor,"org",false);
        return Result.ok(directory.organizations());
    }

    @Transactional(readOnly=true)
    public Result ports(Principal actor,String keyword,Long orgId,int page,int size) {
        require(actor,"port",false);
        var result=directory.ports(keyword,orgId,page,size);
        return Result.ok(Map.of("items",result.items(),"total",result.total(),"orgs",directory.options()));
    }

    private String name(String input) {
        if(input==null || input.isBlank() || input.strip().length()>80)
            throw new ResponseStatusException(BAD_REQUEST,"名称须为 1 至 80 个字符");
        return input.strip();
    }

    private void check(boolean ok) {
        if(!ok) throw new ResponseStatusException(CONFLICT,"数据已发生变化，请刷新后重试");
    }

    private Map<String,Org> tree() {
        directory.lockTree();
        Map<String,Org> result=new HashMap<>();
        for(Org item:directory.organizations()) result.put(item.id(),item);
        return result;
    }

    private Org existing(Map<String,Org> tree,Long id) {
        var item=tree.get(String.valueOf(id));
        if(item==null) throw new ResponseStatusException(BAD_REQUEST,"机构不存在，请重新选择");
        return item;
    }

    private Map<String,String> orgSnapshot(Org org,Map<String,Org> tree) {
        return Map.of("name",org.name(),"parent",org.parentId()==null?"顶级机构":tree.get(org.parentId()).name());
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result saveOrg(Principal actor,Long id,OrgEdit edit) {
        long operator=require(actor,"org",true);
        String name=name(edit.name());
        var tree=tree();
        var parent=edit.parentId()==null?null:existing(tree,edit.parentId());
        var visited=new HashSet<String>();
        for(Org cursor=parent;cursor!=null;cursor=tree.get(cursor.parentId())) {
            if(cursor.id().equals(String.valueOf(id)) || !visited.add(cursor.id()))
                throw new ResponseStatusException(BAD_REQUEST,"上级机构不能是自身或下级机构");
        }
        String parentId=parent==null?null:parent.id();
        for(var sibling:tree.values()) {
            if(!sibling.id().equals(String.valueOf(id)) && Objects.equals(parentId,sibling.parentId())
                    && name.equalsIgnoreCase(sibling.name()))
                throw new ResponseStatusException(CONFLICT,"同一层级已有同名机构");
        }
        boolean create=id==null;
        Map<String,String> before=Map.of();
        if(create) {
            id=directory.insert("insert into org(name,parent_id) values(?,?)",name,edit.parentId());
        } else {
            before=orgSnapshot(existing(tree,id),tree);
            check(db.update("update org set name=?,parent_id=?,version=version+1 where id=? and version=?",
                    name,edit.parentId(),id,edit.version())==1);
        }
        return audit.write(operator,create?"ORG_CREATE":"ORG_EDIT","org:"+id,before,
                Map.of("name",name,"parent",parent==null?"顶级机构":parent.name()));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result removeOrg(Principal actor,long id,Integer version) {
        long operator=require(actor,"org",true);
        var tree=tree();
        var org=existing(tree,id);
        if(org.accounts()>0 || org.ports()>0 || tree.values().stream().anyMatch(o->org.id().equals(o.parentId())))
            throw new ResponseStatusException(CONFLICT,"机构仍有下级机构、账号或港口，无法删除");
        delete("delete from org where id=? and version=?",id,version);
        return audit.write(operator,"ORG_DELETE","org:"+id,orgSnapshot(org,tree),Map.of());
    }

    private Port port(long id) {
        return directory.port(id).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"港口不存在"));
    }

    private Map<String,String> portSnapshot(Port port,Map<String,Org> tree) {
        return Map.of("name",port.name(),"portCode",port.code(),"org",tree.get(port.orgId()).name());
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result savePort(Principal actor,Long id,PortEdit edit) {
        long operator=require(actor,"port",true);
        String name=name(edit.name());
        String code=Objects.toString(edit.code(),"").strip().toUpperCase(Locale.ROOT);
        if(!code.matches("[A-Z0-9][A-Z0-9_-]{0,31}"))
            throw new ResponseStatusException(BAD_REQUEST,"港口编码须以字母或数字开头，最多 32 位");
        var tree=tree();
        var org=existing(tree,edit.orgId());
        boolean create=id==null;
        Map<String,String> before=Map.of();
        if(create) {
            try {
                id=directory.insert("insert into port(code,name,org_id) values(?,?,?)",code,name,edit.orgId());
            } catch(DuplicateKeyException e) {
                throw new ResponseStatusException(CONFLICT,"港口编码已存在");
            }
        } else {
            var current=port(id);
            if(!current.code().equals(code)) throw new ResponseStatusException(BAD_REQUEST,"港口编码不可修改");
            before=portSnapshot(current,tree);
            check(db.update("update port set name=?,org_id=?,version=version+1 where id=? and version=?",
                    name,edit.orgId(),id,edit.version())==1);
        }
        return audit.write(operator,create?"PORT_CREATE":"PORT_EDIT","port:"+id,before,
                Map.of("name",name,"portCode",code,"org",org.name()));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result removePort(Principal actor,long id,Integer version) {
        long operator=require(actor,"port",true);
        var tree=tree();
        db.queryForList("select id from port where id=? for update",Long.class,id);
        var port=port(id);
        if(db.queryForObject("select count(*) from setting where scope_code=?",Integer.class,"PORT:"+port.code())>0)
            throw new ResponseStatusException(CONFLICT,"该港口仍有关联参数版本，不能删除");
        if(port.accounts()>0 || port.vessels()>0 || port.registries()>0)
            throw new ResponseStatusException(CONFLICT,"港口仍有关联账号、监管船舶或船籍档案，无法删除");
        delete("delete from port where id=? and version=?",id,version);
        return audit.write(operator,"PORT_DELETE","port:"+id,portSnapshot(port,tree),Map.of());
    }

    private void delete(String sql,long id,Integer version) {
        try {
            check(db.update(sql,id,version)==1);
        } catch(DataIntegrityViolationException ex) {
            throw new ResponseStatusException(CONFLICT,"仍有业务记录引用此项，无法删除");
        }
    }
}
