package cn.fishery.modules.crew;

import cn.fishery.modules.platform.AuditService;
import cn.fishery.shared.Result;
import java.security.Principal;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.crew.CrewAccess.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/crew")
public class CrewController {
    private final CrewAccess access;
    private final CrewPrivacy privacy;
    private final CrewCertificates certificates;
    private final JdbcTemplate db;
    private final AuditService audit;
    CrewController(CrewAccess access,CrewPrivacy privacy,CrewCertificates certificates,AuditService audit){
        this.access=access;this.db=access.db;this.privacy=privacy;this.certificates=certificates;this.audit=audit;
    }
    record Edit(String name,String docType,String number,String phone,Long port,Integer version){}
    record Query(String name,String number,Long vessel,Integer page,Integer size){}
    record Reason(String reason){}
    record Choice(String id,String name,String code){}
    record Member(String id,String name,String docType,String number,String phone,String port,String portId,
                  String vessel,String duty,String insurance,Integer version,boolean registered){}
    record Job(String id,String vessel,String duty,String start,String end,String state,int version){}
    private static final String FIELDS="""
        select c.id,c.name,c.doc_type,c.doc_cipher,c.phone_cipher,p.name,g.port_id,
          case when local_port.id is not null then concat(v.vessel_no,' · ',v.name) end,
          case when local_port.id is not null then a.duty end,
          (select case when cf.status='VERIFIED' then cf.expires_on end from certificate cf
           where cf.crew_id=c.id and cf.kind='INSURANCE' and cf.valid_from<=current_date
           and (cf.status='REVOKED' or (cf.status='VERIFIED' and cf.verified_at<=current_timestamp(3)))
           order by cf.verified_at desc,cf.id desc limit 1),c.version,home.id
        """;
    private Member row(java.sql.ResultSet r,int index)throws java.sql.SQLException{
        return new Member(r.getString(1),r.getString(2),r.getString(3),privacy.mask(r.getString(4)),privacy.mask(r.getString(5)),
                r.getString(6),r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getInt(11),r.getObject(12)!=null);
    }

    @GetMapping("/options")
    Result options(Principal actor){
        long user=access.user(actor,"read");
        var ports=db.query("""
            select p.id,p.name,p.code from port p join account_port ap on ap.port_id=p.id where ap.user_id=? order by p.id
            """,(r,i)->new Choice(r.getString(1),r.getString(2),r.getString(3)),user);
        var vessels=db.query("""
            select v.id,v.name,v.vessel_no,v.status,v.tonnage,v.power_kw,v.operation_type from vessel v
            join account_port ap on ap.port_id=v.port_id where ap.user_id=? order by v.id
            """,(r,i)->Map.of("id",r.getString(1),"name",r.getString(2),"code",r.getString(3),"status",r.getString(4),
                   "tonnage",r.getBigDecimal(5),"power",r.getBigDecimal(6),"operation",r.getString(7)),user);
        return Result.ok(Map.of("ports",ports,"vessels",vessels,"duties",CrewCertificates.DUTIES,"grades",CrewCertificates.GRADES,
                "operations",db.queryForList("""
                    select i.code from dict_item i join dict_type t on t.code=i.type_code
                    where i.type_code='OPERATION_TYPE' and i.enabled=true and t.enabled=true order by i.sort_order
                    """,String.class)));
    }

    @PostMapping("/search")
    @Transactional(readOnly=true)
    public Result search(Principal actor,@RequestBody Query q){return list(access.user(actor,"read"),q,false);}

    @PostMapping("/export")
    @Transactional
    public Result export(Principal actor,@RequestBody Query q){return list(access.user(actor,"export"),q,true);}

    private Result list(long user,Query q,boolean export){
        int page=q.page()==null?1:q.page(),size=q.size()==null?10:q.size();
        if(page<1||size<1||size>100)throw invalid("分页参数无效");
        List<Object> params=new ArrayList<>(List.of(user,user));
        String sql=FROM;
        if(q.name()!=null&&!q.name().isBlank()){sql+=" and locate(?,c.name)>0";params.add(text(q.name(),64,"姓名"));}
        if(q.number()!=null&&!q.number().isBlank()){sql+=" and c.doc_digest=?";params.add(privacy.digest(number(q.number())));}
        if(q.vessel()!=null){sql+=" and local_port.id is not null and v.id=?";params.add(q.vessel());}
        long total=db.queryForObject("select count(*) "+sql,Long.class,params.toArray());
        sql+=" order by c.id desc";
        if(!export){sql+=" limit ? offset ?";params.add(size);params.add((page-1L)*size);}
        var members=db.query(FIELDS+sql,this::row,params.toArray());
        if(!export)return Result.ok(Map.of("items",members,"total",total));
        var csv=new StringBuilder("姓名,证件类型,证件号码,手机号,登记港,当前船舶,职务,保险到期日");
        for(var m:members){
            csv.append(System.lineSeparator());
            var line=new StringJoiner(",");
            for(String value:new String[]{m.name(),m.docType(),m.number(),m.phone(),m.port(),m.vessel(),m.duty(),m.insurance()}){
                var cell=Objects.toString(value,"").strip();
                if(!cell.isEmpty()&&"=+-@".indexOf(cell.charAt(0))>=0)cell="'"+cell;
                line.add('"'+cell.replace(String.valueOf('"'),String.valueOf('"').repeat(2))+'"');
            }
            csv.append(line);
        }
        var log=audit.write(user,"CREW_EXPORT","crew",Map.of(),Map.of("count",total));
        return new Result("OK","",csv.toString(),log.requestId());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true)
    public Result detail(Principal actor,@PathVariable long id){
        long user=access.user(actor,"read");
        var member=db.query(FIELDS+FROM+" and c.id=?",this::row,user,user,id).stream().findFirst().orElseThrow(CrewAccess::missing);
        var jobs=db.query("""
            select a.id,v.vessel_no,v.name,a.duty,a.start_at,a.end_at,
              case when a.start_at>current_timestamp(3) then '待上船' when a.end_at<=current_timestamp(3) then '已下船' else '在船' end,a.version
            from assignment a join vessel v on v.id=a.vessel_id join account_port ap on ap.port_id=v.port_id
            where a.crew_id=? and ap.user_id=? order by a.start_at desc,a.id desc
            """,(r,i)->new Job(r.getString(1),r.getString(2)+" · "+r.getString(3),r.getString(4),r.getString(5),r.getString(6),
                    r.getString(7),r.getInt(8)),id,user);
        return Result.ok(Map.of("member",member,"jobs",jobs,"certs",certificates.list(id),"today",java.time.LocalDate.now(ZONE)));
    }

    @PostMapping("/{id}/reveal")
    @Transactional
    public Result reveal(Principal actor,@PathVariable long id,@RequestBody Reason reason){
        long user=access.user(actor,"sensitive");
        access.visible(user,id);
        String purpose=text(reason.reason(),160,"查看原因");
        if(purpose.matches(".*[0-9]{7,}.*"))throw invalid("查看原因中请勿填写个人号码");
        var log=audit.write(user,"CREW_REVEAL","crew:"+id,Map.of(),Map.of(),purpose);
        var data=db.queryForObject("select doc_cipher,phone_cipher from crew where id=?",
                (r,i)->Map.of("number",privacy.open(r.getString(1)),"phone",privacy.open(r.getString(2))),id);
        return new Result("OK","",data,log.requestId());
    }

    private String phone(String value){
        var phone=text(value,21,"手机号");
        if(!phone.matches("[+]?[0-9]{7,20}"))throw invalid("手机号应为 7 至 20 位数字");
        return privacy.seal(phone);
    }
    @PostMapping
    @Transactional
    public Result create(Principal actor,@RequestBody Edit e){
        long user=access.user(actor,"write");
        if(e.port()==null||db.queryForList("select id from account_port where user_id=? and port_id=? for update",Long.class,user,e.port()).isEmpty())
            throw invalid("请选择管辖范围内的登记港");
        String name=text(e.name(),64,"姓名"),type=text(e.docType(),32,"证件类型"),number=number(e.number());
        if(!Set.of("居民身份证","护照","海员证","其他").contains(type))throw invalid("证件类型无效");
        String digest=privacy.digest(number);
        try{
            db.update("insert into crew(name,doc_type,doc_digest,doc_cipher,phone_cipher) values(?,?,?,?,?)",
                    name,type,digest,privacy.seal(number),phone(e.phone()));
        }catch(DuplicateKeyException ex){throw new ResponseStatusException(CONFLICT,"该类型和证件号码已登记");}
        long id=db.queryForObject("select id from crew where doc_type=? and doc_digest=?",Long.class,type,digest);
        db.update("insert into crew_register(crew_id,port_id) values(?,?)",id,e.port());
        var log=audit.write(user,"CREW_CREATE","crew:"+id,Map.of(),Map.of("name",name,"portId",e.port().toString()));
        return new Result("OK","",String.valueOf(id),log.requestId());
    }

    @PostMapping("/{id}")
    @Transactional
    public Result edit(Principal actor,@PathVariable long id,@RequestBody Edit e){
        long user=access.user(actor,"write");
        access.registered(user,id,true);
        String name=text(e.name(),64,"姓名");
        var old=db.queryForObject("select name from crew where id=?",String.class,id);
        boolean update=e.phone()!=null&&!e.phone().isBlank();
        check(db.update("update crew set name=?,phone_cipher=coalesce(?,phone_cipher),version=version+1 where id=? and version=?",
                name,update?phone(e.phone()):null,id,e.version())==1);
        return audit.write(user,"CREW_EDIT","crew:"+id,Map.of("name",old),Map.of("name",name,"changed",update?"手机号已更新":""));
    }
}
