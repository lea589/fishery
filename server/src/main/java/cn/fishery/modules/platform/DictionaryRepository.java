package cn.fishery.modules.platform;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Repository
class DictionaryRepository {
    record Type(String code,String name,int sort,boolean enabled,boolean builtin,int version,int count) {}
    record Item(String code,String name,int sort,boolean enabled,boolean builtin,int version,long uses) {}
    record Option(String type,String code,String name,boolean enabled) {}

    private final JdbcTemplate db;
    DictionaryRepository(JdbcTemplate db){ this.db=db; }

    private static final String TYPES="""
        select t.code,t.name,t.sort_order,t.enabled,t.builtin,t.version,
            (select count(*) from dict_item i where i.type_code=t.code)
        from dict_type t
        """;

    private List<Type> types(String clause,Object... args){
        return db.query(TYPES+clause,(r,i)->new Type(r.getString(1),r.getString(2),r.getInt(3),
                r.getBoolean(4),r.getBoolean(5),r.getInt(6),r.getInt(7)),args);
    }

    List<Type> list(){ return types(" order by t.sort_order,t.code"); }

    Type get(String code,boolean lock){
        return types(" where t.code=?"+(lock?" for update":""),code).stream()
                .findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"字典类型不存在"));
    }

    // Aggregate once per source table; the join uses the database's code collation.
    private String usage(String type){
        return switch(type) {
            case "VESSEL_STATUS" -> """
                select value_code,sum(n) as total from (
                    select status as value_code,count(*) as n from vessel group by status
                    union all
                    select status as value_code,count(*) as n from vessel_history group by status
                ) counts_by_source group by value_code
                """;
            case "VESSEL_TYPE" -> "select vessel_type as value_code,count(*) as total from vessel group by vessel_type";
            case "OPERATION_TYPE" -> "select operation_type as value_code,count(*) as total from vessel group by operation_type";
            case "CERTIFICATE_KIND" -> "select kind as value_code,count(*) as total from certificate group by kind";
            default -> "";
        };
    }

    List<Item> items(String type){
        String aggregate=usage(type);
        String count=aggregate.isEmpty()?"0":"coalesce(refs.total,0)";
        String join=aggregate.isEmpty()?"":" left join ("+aggregate+") refs on refs.value_code=i.code";
        return db.query("select i.code,i.name,i.sort_order,i.enabled,i.builtin,i.version,"+count+
                " from dict_item i"+join+" where i.type_code=? order by i.sort_order,i.code",
                (r,i)->new Item(r.getString(1),r.getString(2),r.getInt(3),r.getBoolean(4),
                        r.getBoolean(5),r.getInt(6),r.getLong(7)),type);
    }

    // Include inactive labels for historical display, but mark them unavailable for selection.
    List<Option> fleet(){
        return db.query("""
            select i.type_code,i.code,i.name,(t.enabled and i.enabled)
            from dict_item i join dict_type t on t.code=i.type_code
            where i.type_code in ('VESSEL_STATUS','VESSEL_TYPE','OPERATION_TYPE')
            order by t.sort_order,t.code,i.sort_order,i.code
            """,(r,i)->new Option(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4)));
    }
}
