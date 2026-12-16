package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import cn.fishery.modules.platform.DictionaryRepository.Item;
import java.security.Principal;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class DictionaryService {
    record Edit(String code,String name,Integer sort,Boolean enabled,Integer version) {}
    record Delete(String code,Integer version) {}

    private final Sessions sessions;
    private final DictionaryRepository repository;
    private final AuditService audit;
    private final JdbcTemplate db;

    public DictionaryService(Sessions sessions,DictionaryRepository repository,AuditService audit,JdbcTemplate db) {
        this.sessions=sessions;
        this.repository=repository;
        this.audit=audit;
        this.db=db;
    }

    private long require(Principal actor,String... codes) {
        var viewer=sessions.current(actor);
        if(!viewer.permissions().containsAll(List.of(codes)))
            throw new ResponseStatusException(FORBIDDEN,"没有相应操作权限");
        return Long.parseLong(viewer.id());
    }

    public Result fleet(Principal actor) {
        require(actor,"fleet:read");
        return Result.ok(repository.fleet());
    }

    public Result list(Principal actor) {
        require(actor,"dict:read");
        return Result.ok(repository.list());
    }

    @Transactional(readOnly=true)
    public Result items(Principal actor,String type) {
        require(actor,"dict:read");
        return Result.ok(repository.items(repository.get(type,false).code()));
    }

    private String name(Edit input,int limit) {
        if(input.name()==null || input.name().isBlank() || input.name().strip().length()>limit)
            throw new ResponseStatusException(BAD_REQUEST,"名称须为 1 至 "+limit+" 个字符");
        if(input.sort()==null || input.sort()<0 || input.sort()>9999 || input.enabled()==null)
            throw new ResponseStatusException(BAD_REQUEST,"请检查启停状态和排序值（0 至 9999）");
        return input.name().strip();
    }

    private String newCode(String input,int limit) {
        String code=Objects.toString(input,"").strip();
        if(!code.matches("[a-zA-Z0-9][a-zA-Z0-9_-]*") || code.length()>limit)
            throw new ResponseStatusException(BAD_REQUEST,"编码以字母或数字开头，可含下划线、短横线，最多 "+limit+" 位");
        return code.toUpperCase(Locale.ROOT);
    }

    private int limit(String type) {
        return switch(type) {
            case "VESSEL_STATUS" -> 24;
            case "VESSEL_TYPE","OPERATION_TYPE" -> 32;
            default -> 48;
        };
    }

    private void check(int count) {
        if(count!=1) throw new ResponseStatusException(CONFLICT,"数据已变更，请刷新后重新操作");
    }

    private Item current(String type,String code) {
        return repository.items(type).stream().filter(i->i.code().equals(code)).findFirst()
                .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"字典项不存在"));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result type(Principal actor,Edit input,boolean create) {
        long uid=require(actor,"dict:read","dict:write");
        String code=newCode(input.code(),48);
        String name=name(input,64);
        Object before=Map.of();
        try {
            if(create){
                db.update("insert into dict_type(code,name,sort_order,enabled) values(?,?,?,?)",
                        code,name,input.sort(),input.enabled());
            } else {
                var row=repository.get(code,true);
                before=row;
                if(row.builtin() && (!row.name().equals(name) || row.sort()!=input.sort()))
                    throw new ResponseStatusException(CONFLICT,"内置类型仅可切换启停状态");
                check(db.update("update dict_type set name=?,sort_order=?,enabled=?,version=version+1 where code=? and version=?",
                        name,input.sort(),input.enabled(),code,input.version()));
            }
        } catch(DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT,"字典类型编码或名称已存在");
        }
        return audit.write(uid,create?"DICT_CREATE":"DICT_EDIT","dict:"+code,before,repository.get(code,false));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result removeType(Principal actor,Delete input) {
        long uid=require(actor,"dict:read","dict:write");
        var row=repository.get(input.code(),true);
        if(row.builtin() || row.count()>0)
            throw new ResponseStatusException(CONFLICT,"仅可删除没有字典项的自定义类型");
        check(db.update("delete from dict_type where code=? and version=?",row.code(),input.version()));
        return audit.write(uid,"DICT_DELETE","dict:"+row.code(),row,Map.of());
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result item(Principal actor,String type,Edit input,boolean create) {
        long uid=require(actor,"dict:read","dict:write");
        var group=repository.get(type,true);
        if(!group.enabled()) throw new ResponseStatusException(CONFLICT,"请先启用字典类型");
        type=group.code();
        String name=name(input,80);
        String code=create?newCode(input.code(),limit(type)):input.code();
        Object before=Map.of();
        try {
            if(create) {
                db.update("insert into dict_item(type_code,code,name,sort_order,enabled) values(?,?,?,?,?)",
                        type,code,name,input.sort(),input.enabled());
            } else {
                var row=current(type,code);
                before=row;
                if(row.uses()>0 && (!row.name().equals(name) || row.sort()!=input.sort()))
                    throw new ResponseStatusException(CONFLICT,"已引用的字典项仅可切换启停状态");
                check(db.update("""
                    update dict_item set name=?,sort_order=?,enabled=?,version=version+1
                    where type_code=? and code=? and version=?
                    """,name,input.sort(),input.enabled(),type,code,input.version()));
            }
        } catch(DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT,"同一类型下的编码或名称已存在");
        }
        return audit.write(uid,create?"ITEM_CREATE":"ITEM_EDIT","dict:"+type+"/"+code,before,current(type,code));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Result removeItem(Principal actor,String type,Delete input) {
        long uid=require(actor,"dict:read","dict:write");
        var group=repository.get(type,true);
        if(!group.enabled()) throw new ResponseStatusException(CONFLICT,"请先启用字典类型");
        var row=current(group.code(),input.code());
        if(row.builtin() || row.uses()>0)
            throw new ResponseStatusException(CONFLICT,"内置或已引用的字典项不能删除，请改为停用");
        check(db.update("delete from dict_item where type_code=? and code=? and version=?",
                group.code(),row.code(),input.version()));
        return audit.write(uid,"ITEM_DELETE","dict:"+group.code()+"/"+row.code(),row,Map.of());
    }
}
