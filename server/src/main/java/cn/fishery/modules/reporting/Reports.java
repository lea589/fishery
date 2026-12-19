package cn.fishery.modules.reporting;

import cn.fishery.modules.platform.*;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.reporting.ReportData.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/exports")
public class Reports {
    private final JdbcTemplate db;
    private final AuditService audit;
    private final Sessions sessions;
    private final ObjectMapper json;
    Reports(JdbcTemplate db,AuditService audit,Sessions sessions,ObjectMapper json){
        this.db=db;this.audit=audit;this.sessions=sessions;this.json=json;
    }
    record Access(long user,boolean revise,Map<Long,String> ports){}
    record Job(String id,long owner,Scope scope,String title,String status,String error,String template,
               LocalDateTime created,int revision){}
    static ResponseStatusException denied(){return new ResponseStatusException(FORBIDDEN,"报表权限或监管港已变更，请重新查询");}
    Access access(Principal actor){
        var viewer=sessions.current(actor);
        if(!viewer.permissions().containsAll(List.of("analytics:read","report:export")))throw denied();
        long id=Long.parseLong(viewer.id());
        Map<Long,String> ports=new TreeMap<>();
        db.query("select p.id,p.name,p.code from account_port ap join port p on p.id=ap.port_id where ap.user_id=?",
            r->{ports.put(r.getLong(1),r.getString(2)+" · "+r.getString(3));},id);
        return new Access(id,viewer.permissions().contains("report:revise"),ports);
    }
    Access owner(long user){
        String login=db.queryForObject("select login from account where id=?",String.class,user);
        return access(()->login);
    }
    String encode(Object value){
        try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}
    }
    private Scope decode(String value){
        try{return json.readValue(value,Scope.class);}catch(Exception e){throw new IllegalStateException(e);}
    }
    private static final String SELECT="""
        select j.id,j.user_id,j.filters,j.status,j.error_text,j.template_ver,j.created_at,q.revision
        from export_job j left join quarter_report q on q.job_id=j.id
        """;
    List<Job> jobs(String where,Object... args){
        return db.query(SELECT+where,(r,i)->{
            Scope s=decode(r.getString(3));
            return new Job(r.getString(1),r.getLong(2),s,s.filter().kind().title,r.getString(4),
                r.getString(5),r.getString(6),r.getObject(7,LocalDateTime.class),r.getInt(8));
        },args);
    }
    Job job(long id){
        return jobs(" where j.id=?",id).stream().findFirst().orElseThrow(Reports::denied);
    }
    static boolean visible(Access a,Job job){
        return (job.owner==a.user||job.revision>0)&&a.ports.keySet().containsAll(job.scope.ports());
    }
    @GetMapping
    Result list(Principal actor,@RequestParam(defaultValue="1") int page,
                @RequestParam(defaultValue="false") boolean quarters){
        var a=access(actor);
        var rows=jobs((quarters?" where q.port_id in (select port_id from account_port where user_id=?)":
            " where j.user_id=?")+" order by j.id desc",a.user).stream().filter(j->visible(a,j)).toList();
        long skip=Math.max(0L,page-1L)*10;
        return Result.ok(Map.of("items",rows.stream().skip(skip).limit(10).toList(),"total",rows.size()));
    }
    static LocalDate quarter(LocalDate day){return day.withDayOfMonth(1).withMonth((day.getMonthValue()-1)/3*3+1);}
    static int number(LocalDate day){return (day.getMonthValue()-1)/3+1;}
    @GetMapping("/{id}")
    Result status(Principal actor,@PathVariable long id){
        var a=access(actor);
        var job=job(id);
        if(!visible(a,job))throw denied();
        return Result.ok(job);
    }
    @PostMapping
    @ResponseStatus(ACCEPTED)
    @Transactional
    public Result create(Principal actor,@RequestBody Filter filter){
        return Result.ok(queue(access(actor),filter,false));
    }
    String queue(Access a,Filter input,boolean automatic){
        var now=LocalDateTime.now(ZONE);
        var start=input.start();var end=input.end();
        var cutoff=Objects.requireNonNullElse(input.cutoff(),now);
        String type=Objects.toString(input.type(),""),operation=Objects.toString(input.operation(),"");
        if(input.kind()==null||start==null||end==null||start.getYear()<1000||start.isAfter(end)
                ||end.isAfter(cutoff.toLocalDate())||cutoff.isAfter(now)||type.length()>64||operation.length()>64)
            throw new ResponseStatusException(BAD_REQUEST,"请检查报表类型、日期和筛选条件");
        Long port=input.port();
        if(a.ports.isEmpty()||port!=null&&!a.ports.containsKey(port))throw denied();
        if(input.kind()==Kind.QUARTER){
            if(!a.revise)throw denied();
            if(port==null||!quarter(start).equals(start)||!end.equals(start.plusMonths(3).minusDays(1))
                ||!end.isBefore(now.toLocalDate())||!type.isEmpty()||!operation.isEmpty())
                throw new ResponseStatusException(BAD_REQUEST,"请选择单一监管港和已结束的完整季度");
            cutoff=now;
        }
        var filter=new Filter(input.kind(),start,end,port,type,operation,cutoff);
        var scope=new Scope(filter,port==null?List.copyOf(a.ports.keySet()):List.of(port),
            port==null?String.join("、",a.ports.values()):a.ports.get(port),automatic);
        db.update("insert into export_job(user_id,kind,filters,template_ver,status) values(?,?,?,?,'QUEUED')",
            a.user,input.kind().name(),encode(scope),ReportFiles.TEMPLATE);
        long id=db.queryForObject("select last_insert_id()",Long.class);
        audit.write(a.user,automatic?"REPORT_AUTO":"REPORT_CREATE","export:"+id,Map.of(),scope);
        return String.valueOf(id);
    }
    @PostMapping("/{id}/retry")
    @Transactional
    @ResponseStatus(ACCEPTED)
    public Result retry(Principal actor,@PathVariable long id){
        var a=access(actor);
        var job=job(id);
        if(job.owner!=a.user||!visible(a,job)||job.scope.filter().kind()==Kind.QUARTER&&!a.revise)throw denied();
        if(job.scope.filter().port()==null&&job.scope.ports().size()!=a.ports.size())
            throw new ResponseStatusException(CONFLICT,"监管范围已改变，请重新提交导出");
        if(db.update("update export_job set status='QUEUED',error_text=null where id=? and status='FAILED'",id)!=1)
            throw new ResponseStatusException(CONFLICT,"只有失败任务可以重试");
        return audit.write(a.user,"REPORT_RETRY","export:"+id,Map.of(),Map.of());
    }
    @GetMapping("/{id}/file")
    @Transactional
    public ResponseEntity<byte[]> download(Principal actor,@PathVariable long id){
        var a=access(actor);
        var job=job(id);
        if(!visible(a,job))throw denied();
        if(!"DONE".equals(job.status))throw new ResponseStatusException(CONFLICT,"文件尚未就绪");
        byte[] body=db.queryForObject("select d.content from report_document d join export_job j on j.file_id=d.attachment_id where j.id=?",byte[].class,id);
        audit.write(a.user,"REPORT_DOWNLOAD","export:"+id,Map.of(),Map.of());
        boolean pdf=job.revision>0;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("Content-Disposition","attachment; filename=report-"+id+(pdf?".pdf":".xlsx"))
            .contentType(pdf?MediaType.APPLICATION_PDF:MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(body);
    }
}
