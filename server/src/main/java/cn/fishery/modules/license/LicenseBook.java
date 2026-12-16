package cn.fishery.modules.license;

import cn.fishery.modules.platform.ParameterService;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class LicenseBook {
    static final List<String> SHIP=List.of("REGISTRATION","INSPECTION","FISHING");
    static final List<String> PERSON=List.of("COMPETENCY","INSURANCE");
    record Subject(String type,String id,String name,String port,String code,long portId){
        String key(){return type+id;}
        List<String> kinds(){return type.equals("V")?SHIP:PERSON;}
    }
    record Doc(String id,String kind,String serial,String issuer,LocalDate start,LocalDate end,
               String status,int revision,LicenseFiles.Scope scope,LocalDateTime verified){}
    record Row(Subject subject,String kind,Doc doc,String level,Long days,int latest,int threshold){}
    final JdbcTemplate db;
    private final ParameterService settings;
    private final LicenseFiles files;
    LicenseBook(JdbcTemplate db,ParameterService settings,LicenseFiles files){
        this.db=db;this.settings=settings;this.files=files;
    }

    List<Subject> subjects(Long user,String type,Long id){
        var result=new ArrayList<Subject>();
        for(String key:List.of("V","C")){
            if(type!=null&&!type.equals(key))continue;
            boolean ship=key.equals("V");
            String sql=ship?"""
                select v.id,concat(v.vessel_no,' · ',v.name),p.name,p.code,p.id from vessel v join port p on p.id=v.port_id
                """:"""
                select v.id,v.name,p.name,p.code,p.id from crew v join crew_register g on g.crew_id=v.id join port p on p.id=g.port_id
                """;
            List<Object> args=new ArrayList<>();
            if(user!=null){sql+=" join account_port ap on ap.port_id=p.id and ap.user_id=? ";args.add(user);}
            if(id!=null){sql+=" where v.id=? ";args.add(id);}
            result.addAll(db.query(sql+" order by v.id",(r,i)->new Subject(key,r.getString(1),r.getString(2),
                    r.getString(3),r.getString(4),r.getLong(5)),args.toArray()));
        }
        return result;
    }
    static String column(Subject s){return s.type().equals("V")?"vessel_id":"crew_id";}
    List<Doc> docs(Subject s){
        return db.query("""
            select id,kind,serial_no,issuer,valid_from,expires_on,status,revision,scope_json,verified_at
            from certificate where
            """+column(s)+"=? order by verified_at desc,id desc",
            (r,i)->new Doc(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getObject(5,LocalDate.class),
                r.getObject(6,LocalDate.class),r.getString(7),r.getInt(8),files.parse(r.getString(9)),r.getObject(10,LocalDateTime.class)),s.id());
    }
    // Match verified_at precision and the database session configured for Beijing time.
    LocalDateTime now(){
        return db.queryForObject("select current_timestamp(3)",LocalDateTime.class);
    }
    static String level(long days,int threshold){
        return days<0?"过期":days<=7?"紧急":days<=threshold?"临期":"正常";
    }
    List<Row> rows(Subject s,LocalDateTime now,Map<String,Integer> limits){
        int threshold=limits.computeIfAbsent(s.code(),settings::reminderDays);
        var today=now.toLocalDate();
        var docs=docs(s);
        var out=new ArrayList<Row>();
        var kinds=new LinkedHashSet<>(s.kinds());
        docs.forEach(d->kinds.add(d.kind()));
        for(String kind:kinds){
            var versions=docs.stream().filter(d->d.kind().equals(kind)).toList();
            int latest=versions.stream().mapToInt(Doc::revision).max().orElse(0);
            boolean current=false;
            for(var d:versions){
                long days=ChronoUnit.DAYS.between(today,d.end());
                String level;
                if("ARCHIVED".equals(d.status()))level="已归档";
                else if("WITHDRAWN".equals(d.status()))level="已撤销";
                else if("REVOKED".equals(d.status())){level="已撤销";if(!d.start().isAfter(today)&&d.verified()!=null)current=true;}
                else if(!"VERIFIED".equals(d.status())||d.verified()==null||d.verified().isAfter(now))level="未核验";
                else if(d.start().isAfter(today))level="未生效";
                else if(current)level="已归档";
                else{level=level(days,threshold);current=true;}
                out.add(new Row(s,kind,d,level,days,latest,threshold));
            }
            if(versions.isEmpty())out.add(new Row(s,kind,null,"缺证",null,0,threshold));
        }
        return out;
    }
}
