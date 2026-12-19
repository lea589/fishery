package cn.fishery.modules.reporting;

import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import static cn.fishery.modules.reporting.ReportData.*;
import static cn.fishery.modules.reporting.Reports.*;

@Component
class ReportWorker {
    private final Reports reports;
    private final ReportFiles files;
    private final ReportData data;
    private final TransactionTemplate tx;
    private final JdbcTemplate db;
    ReportWorker(Reports reports,ReportFiles files,ReportData data,TransactionTemplate tx,JdbcTemplate db){
        this.reports=reports;this.files=files;this.data=data;this.tx=tx;this.db=db;
    }
    void recover(){
        db.update("update export_job set status='QUEUED' where status='RUNNING' and file_id is null");
    }
    void schedule(LocalDate today){
        LocalDate start=quarter(today).minusMonths(3);
        var candidates=db.query("""
            select ap.port_id,min(a.id) from account a join account_port ap on a.id=ap.user_id
            where a.enabled=true and (select count(distinct p.code) from account_role ar
              join role_permission rp on rp.role_id=ar.role_id join permission p on p.id=rp.permission_id
              where ar.user_id=a.id and p.code in ('analytics:read','report:export','report:revise'))=3
            group by ap.port_id
            """,(r,i)->new long[]{r.getLong(1),r.getLong(2)});
        for(var pair:candidates)tx.executeWithoutResult(t->{
            long port=pair[0];
            db.queryForObject("select id from port where id=? for update",Long.class,port);
            boolean exists=reports.jobs(" where j.kind='QUARTER'").stream()
                .anyMatch(j->j.scope().filter().start().equals(start)&&j.scope().filter().port()==port
                    &&(j.scope().automatic()||!j.status().equals("FAILED")));
            if(!exists)reports.queue(reports.owner(pair[1]),new Filter(Kind.QUARTER,start,start.plusMonths(3).minusDays(1),port,null,null,null),true);
        });
    }
    void next(){
        var ids=db.queryForList("select id from export_job where status='QUEUED' order by id limit 1",Long.class);
        if(ids.isEmpty())return;
        long id=ids.get(0);
        if(db.update("update export_job set status='RUNNING' where id=? and status='QUEUED'",id)!=1)return;
        try{
            Job job=reports.job(id);
            Scope s=job.scope();
            var f=s.filter();
            boolean pdf=f.kind()==Kind.QUARTER;
            var table=tx.execute(t->{check(job);return data.read(job.owner(),s);});
            int rev=pdf?db.queryForObject("""
                select coalesce(max(revision),0)+1 from quarter_report where port_id=? and year_no=? and quarter_no=?
                """,Integer.class,f.port(),f.start().getYear(),number(f.start())):0;
            byte[] bytes=files.render(s,table,rev);
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            tx.executeWithoutResult(t->{
                check(job);
                db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)",
                    "reports/"+UUID.randomUUID(),job.title()+"-"+id+(pdf?".pdf":".xlsx"),hash,job.owner());
                long file=db.queryForObject("select last_insert_id()",Long.class);
                db.update("insert into report_document(attachment_id,content) values(?,?)",file,bytes);
                if(pdf)db.update("insert into quarter_report(port_id,year_no,quarter_no,revision,metrics,job_id) values(?,?,?,?,?,?)",
                    f.port(),f.start().getYear(),number(f.start()),rev,reports.encode(table),id);
                if(db.update("update export_job set file_id=?,status='DONE' where id=? and status='RUNNING'",file,id)!=1)
                    throw new IllegalStateException();
            });
        }catch(Exception e){
            String reason=e instanceof org.springframework.web.server.ResponseStatusException?"权限或监管范围变更":
                e instanceof java.io.IOException?"请检查报表字体或文件配置":"生成失败，请检查数据或服务后重试";
            db.update("update export_job set status='FAILED',error_text=? where id=? and status='RUNNING'",reason,id);
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Report {} failed ({})",id,e.getClass().getSimpleName());
        }
    }
    private void check(Job job){
        var a=reports.owner(job.owner());
        var f=job.scope().filter();
        if(!visible(a,job)||f.kind()==Kind.QUARTER&&!a.revise()||
            f.port()==null&&!a.ports().keySet().equals(new HashSet<>(job.scope().ports())))throw denied();
    }
}

@Component
@Profile("!test")
class ReportClock {
    private final ReportWorker worker;
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),new ThreadPoolExecutor.DiscardPolicy());
    private LocalDate checked;
    private boolean recovered;
    ReportClock(ReportWorker worker){this.worker=worker;}
    @Scheduled(fixedDelay=2000,initialDelay=3000)
    void tick(){
        pool.execute(()->{
            try{
                if(!recovered){worker.recover();recovered=true;}
                var today=LocalDate.now(ZONE);
                if(!today.equals(checked)){
                    checked=today;
                    worker.schedule(today);
                }
                worker.next();
            }catch(Exception e){
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Report scheduler failed ({})",e.getClass().getSimpleName());
            }
        });
    }
    @PreDestroy void close(){pool.shutdown();}
}
