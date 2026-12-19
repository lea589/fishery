package cn.fishery.modules.reporting;

import java.io.*;
import java.security.Principal;
import java.time.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.reporting.ReportData.*;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:reports;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"})
@Transactional
class ReportsTest {
    @Autowired Reports reports;
    @Autowired ReportWorker worker;
    @Autowired ReportFiles files;
    @Autowired JdbcTemplate db;
    final Principal staff=()->"staff",west=()->"west";
    final LocalDate start=LocalDate.of(2025,1,1),end=start.plusMonths(3).minusDays(1);
    @BeforeEach void seed(){
        db.update("insert into permission(id,code,name) values(131,'analytics:read','统计'),(132,'report:export','导出'),(133,'report:revise','修订')");
        db.update("insert into role_permission(role_id,permission_id) values(1,131),(1,132),(1,133)");
        db.update("insert into voyage(id,vessel_id,port_id,voyage_no,departed_at) values(1,1,1,'A','2025-01-02'),(2,1,1,'B',null),(3,1,2,'C','2025-01-01')");
        db.update("""
            insert into audit_run(voyage_id,checked_at,stage,decision) values
            (1,'2025-01-02','SUBMIT','ALLOW'),(2,'2025-01-02','SUBMIT','DENY'),
            (2,'2025-01-03','SUBMIT','ALLOW'),(3,'2025-01-01','SUBMIT','ALLOW')
            """);
    }
    Filter filter(Kind kind){return new Filter(kind,start,end,1L,null,null,null);}
    long submit(Kind kind){
        return Long.parseLong((String)reports.create(staff,filter(kind)).data());
    }
    byte[] complete(long id){
        worker.next();
        assertEquals("DONE",reports.job(id).status(),reports.job(id).error());
        return reports.download(staff,id).getBody();
    }
    XSSFWorkbook excel(Kind kind)throws Exception{
        return new XSSFWorkbook(new ByteArrayInputStream(complete(submit(kind))));
    }
    @Test void matchesDashboardAndGuardsDownloads()throws Exception{
        assertThrows(ResponseStatusException.class,()->reports.create(west,filter(Kind.PASS)));
        assertThrows(ResponseStatusException.class,()->reports.list(()->"owner",1,false));
        long id=submit(Kind.PASS);
        assertThrows(ResponseStatusException.class,()->reports.download(staff,id));
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(complete(id)))){
            var sheet=book.getSheetAt(0);
            assertEquals(2,sheet.getLastRowNum());
            assertEquals("禁止",sheet.getRow(1).getCell(7).getStringCellValue());
            assertEquals("允许",sheet.getRow(2).getCell(7).getStringCellValue());
        }
        db.update("insert into account_port(user_id,port_id) values(3,1)");
        assertThrows(ResponseStatusException.class,()->reports.download(west,id));
        db.update("delete from account_port where user_id=1");
        assertThrows(ResponseStatusException.class,()->reports.download(staff,id));
    }
    @Test void boundaryMetricExcludesBanButLedgerKeepsBoth()throws Exception{
        db.update("""
            insert into alert(id,voyage_id,kind,first_at) values
            (1,1,'BAN','2025-01-02'),(2,1,'BOUNDARY','2025-01-03'),(3,3,'BOUNDARY','2025-01-04')
            """);
        try(var detail=excel(Kind.BOUNDARY);var ledger=excel(Kind.ALERT)){
            var sheet=detail.getSheetAt(0);
            assertEquals(1,sheet.getLastRowNum());
            assertEquals("作业区越界",sheet.getRow(1).getCell(7).toString());
            var all=ledger.getSheetAt(0);
            assertEquals(2,all.getLastRowNum());
            assertEquals("作业区越界",all.getRow(1).getCell(4).toString());
            assertEquals("进入禁区",all.getRow(2).getCell(4).toString());
        }
    }
    @Test void ledgers()throws Exception{
        db.update("insert into voyage_event(voyage_id,actor_id,action,new_state) values(1,1,'APPROVE','APPROVED'),(1,3,'APPROVE','RETURNED')");
        db.update("insert into alert(id,voyage_id,kind,first_at) values(1,1,'OFFLINE','2025-01-02')");
        db.update("insert into incident(id,vessel_id,alert_id,responded_at) values(1,1,1,'2025-01-03')");
        db.update("insert into incident_step(incident_id,action,created_at) values(1,'ARCHIVE','2025-01-04')");
        db.update("insert into violation(id,vessel_id,voyage_id,facts,happened_at,status) values(1,1,1,'=13812345678','2025-01-02','REVOKED')");
        db.update("insert into score_log(id,violation_id,delta,reversal_id) values(1,1,5,null),(2,1,-5,1)");
        try(var a=excel(Kind.VOYAGE);var b=excel(Kind.ALERT);var c=excel(Kind.PENALTY)){
            assertEquals(1,a.getSheetAt(0).getLastRowNum());
            assertEquals("李**",a.getSheetAt(0).getRow(1).getCell(7).getStringCellValue());
            var alert=b.getSheetAt(0).getRow(1);
            assertTrue(alert.getCell(8).toString().startsWith("2025-01-03"));
            assertTrue(alert.getCell(9).toString().startsWith("2025-01-04"));
            var row=c.getSheetAt(0).getRow(1);
            assertEquals("=***",row.getCell(5).getStringCellValue());
            assertEquals("5",row.getCell(9).toString());
            assertEquals("0",row.getCell(10).toString());
            assertEquals("已撤销",row.getCell(11).toString());
        }
    }
    @Test void frozenScopeAndQuarterValidation(){
        long id=Long.parseLong((String)reports.create(staff,new Filter(Kind.PASS,start,end,null,null,null,null)).data());
        assertThrows(ResponseStatusException.class,()->reports.status(west,id));
        db.update("insert into account_port(user_id,port_id) values(1,2)");
        worker.next();
        assertEquals("FAILED",reports.job(id).status());
        assertThrows(ResponseStatusException.class,()->reports.retry(staff,id));
        assertThrows(ResponseStatusException.class,()->reports.create(staff,
            new Filter(Kind.QUARTER,start,end.minusDays(1),1L,null,null,null)));
        assertThrows(ResponseStatusException.class,()->reports.create(staff,
            new Filter(Kind.QUARTER,start,end,null,null,null,null)));
    }
    @Test void interruptedAndRevoked(){
        long id=submit(Kind.VOYAGE);
        db.update("update export_job set status='RUNNING' where id=?",id);
        worker.recover();
        db.update("delete from role_permission where permission_id=132");
        worker.next();
        assertEquals("FAILED",reports.job(id).status());
        assertThrows(ResponseStatusException.class,()->reports.retry(staff,id));
        db.update("insert into role_permission(role_id,permission_id) values(1,132)");
        reports.retry(staff,id);
        assertThrows(ResponseStatusException.class,()->reports.retry(staff,id));
        complete(id);
    }
    @Test void scheduleAndRevision()throws Exception{
        Assumptions.assumeTrue(new File(files.font).isFile());
        worker.schedule(end.plusDays(1));
        worker.schedule(end.plusDays(2));
        assertEquals(2,db.queryForObject("select count(*) from export_job",Integer.class));
        worker.next();worker.next();
        long id=submit(Kind.QUARTER);
        try(var pdf=Loader.loadPDF(complete(id))){
            var text=new PDFTextStripper().getText(pdf);
            assertTrue(text.contains("V2"));
            assertTrue(text.contains("50.0"));
        }
        assertEquals(2,db.queryForObject("select count(*) from quarter_report where port_id=1",Integer.class));
        db.update("delete from role_permission where permission_id=133");
        assertThrows(ResponseStatusException.class,()->submit(Kind.QUARTER));
        assertNotNull(reports.download(staff,id).getBody());
        assertThrows(ResponseStatusException.class,()->reports.download(west,id));
    }
}
