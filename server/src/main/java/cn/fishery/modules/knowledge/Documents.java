package cn.fishery.modules.knowledge;

import cn.fishery.shared.Result;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.knowledge.Knowledge.*;

@RestController
@RequestMapping("/api/v1/documents")
class Documents {
    private final Knowledge k;
    private final DocumentFiles files;
    private final LegalIndex index;
    private final String model;
    private final int dimensions;
    Documents(Knowledge k,DocumentFiles files,LegalIndex index,
              @org.springframework.beans.factory.annotation.Value("${fishery.ai.embedding}") String model,
              @org.springframework.beans.factory.annotation.Value("${fishery.ai.dimensions}") int dimensions){
        this.k=k;this.files=files;this.index=index;this.model=model;this.dimensions=dimensions;
    }

    @GetMapping
    Result list(Principal p){
        k.user(p,"manage");
        return Result.ok(Map.of("today",now().toLocalDate(),"items",k.rows("""
            select d.id,d.doc_code,d.title,d.region,d.revision,d.version,d.valid_from,d.valid_to,d.status,
            a.file_name,a.sha256,j.stage,j.error_text,j.counts,j.config,
            (select max(v.revision)+1 from doc_version v where v.doc_code=d.doc_code) next_revision,
            (select count(*) from chunk c where c.doc_id=d.id and c.strategy='CLAUSE') parents,
            (select count(*) from chunk c where c.doc_id=d.id and c.strategy='CHILD') children
            from doc_version d join attachment a on a.id=d.file_id
            left join ingest_job j on j.doc_id=d.id where d.status<>'DELETED' order by d.id desc
            """)));
    }
    @GetMapping("/{id}")
    Result parts(Principal p,@PathVariable long id){
        k.user(p,"manage");
        if(k.rows("select id from doc_version where id=? and status<>'DELETED'",id).isEmpty())throw missing();
        return Result.ok(k.rows("""
            select id,strategy,ordinal_no,clause,content,locator,metadata from chunk where doc_id=? order by id
            """,id));
    }
    @GetMapping("/{id}/file")
    ResponseEntity<byte[]> file(Principal p,@PathVariable long id)throws Exception{
        k.user(p,"manage");
        var row=k.rows("""
            select a.file_name,a.object_key from attachment a join doc_version d on d.file_id=a.id
            join ingest_job j on j.doc_id=d.id where d.id=? and d.status<>'DELETED'
            """,id).stream().findFirst().orElseThrow(Knowledge::missing);
        String name=row.get("file_name").toString();
        boolean pdf=name.toLowerCase(Locale.ROOT).endsWith(".pdf");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(pdf?MediaType.APPLICATION_PDF:MediaType.APPLICATION_OCTET_STREAM)
            .header("Content-Disposition",(pdf?ContentDisposition.inline():ContentDisposition.attachment())
                .filename(name,java.nio.charset.StandardCharsets.UTF_8).build().toString())
            .body(files.get(row.get("object_key").toString()));
    }
    record Upload(String code,String title,String region,int revision,LocalDate start,LocalDate end,MultipartFile file){}
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional(rollbackFor=Exception.class)
    Result upload(Principal p,@ModelAttribute Upload f)throws Exception{
        long actor=k.user(p,"manage").id();
        if(f.file==null)throw bad("请选择原件");
        String name=text(f.file.getOriginalFilename(),200);
        if(name.matches("(?s).*[\\\\/\\p{Cntrl}\"].*"))throw bad("文件名无效");
        String code=text(f.code,64),region=text(f.region,48),title=text(f.title,200);
        if(f.revision<1||f.start==null||f.start.getYear()<1000||f.start.getYear()>9999||
            f.end!=null&&(!f.end.isAfter(f.start)||f.end.getYear()>9999))throw bad("版本必须为正整数，失效日须晚于生效日");
        byte[] bytes=f.file.getBytes();
        DocumentFiles.validate(name.toLowerCase(Locale.ROOT),bytes);
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        for(var row:k.rows("""
            select d.id,d.revision,d.region,d.status,d.valid_from,a.sha256,j.id job,j.stage from doc_version d join attachment a on a.id=d.file_id
            left join ingest_job j on j.doc_id=d.id where d.doc_code=? for update
            """,code)){
            if(row.get("job")==null||!region.equals(row.get("region")))throw bad("该文号受保护或地区不一致");
            if(((Number)row.get("revision")).intValue()==f.revision){
                if(hash.equals(row.get("sha256"))&&!"DELETED".equals(row.get("status")))return Result.ok(row.get("id"));
                throw bad("版本号已使用，请更换版本号");
            }
            if("DONE".equals(row.get("stage"))&&((int)row.get("revision")>f.revision||
                !f.start.isAfter(LocalDate.parse(row.get("valid_from").toString()))))
                throw bad("新版本号与生效日期须晚于已发布版本");
        }
        String key="documents/"+UUID.randomUUID()+"/"+(name.toLowerCase(Locale.ROOT).endsWith(".pdf")?"source.pdf":"source.docx");
        try{files.put(key,bytes);}catch(Exception e){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"原件保存失败，请检查 MinIO");}
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            public void afterCompletion(int status){
                if(status==STATUS_ROLLED_BACK)try{files.remove(key);}catch(Exception e){
                    org.slf4j.LoggerFactory.getLogger(Documents.class).warn("待清理未入库对象 {}",key);
                }
            }
        });
        k.db.update("insert into attachment(object_key,file_name,sha256,uploader_id) values(?,?,?,?)",key,name,hash,actor);
        long file=k.id();
        k.db.update("""
            insert into doc_version(doc_code,title,region,revision,file_id,valid_from,valid_to,status)
            values(?,?,?,?,?,?,?,'QUEUED')
            """,code,title,region,f.revision,file,f.start,f.end);
        long id=k.id();
        k.db.update("insert into ingest_job(doc_id,stage,status,config,counts) values(?,'QUEUE','QUEUED',?,'{}')",
            id,k.encode(Map.of("split","legal-v1","model",model,"dimensions",dimensions,"index",index.collection())));
        k.audit.write(actor,"DOC_UPLOAD","document:"+id,Map.of(),Map.of("code",code,"revision",f.revision));
        return Result.ok(id);
    }
    record Change(String action,int version){}
    @PostMapping("/{id}")
    @Transactional
    Result action(Principal p,@PathVariable long id,@RequestBody Change f){
        long actor=k.user(p,"manage").id();
        var row=k.rows("""
            select d.status,d.version from doc_version d join ingest_job j on j.doc_id=d.id
            where d.id=? and d.status<>'DELETED' for update
            """,id).stream().findFirst().orElseThrow(Knowledge::missing);
        if(!row.get("version").equals(f.version))throw stale();
        String old=row.get("status").toString(),next;
        switch(text(f.action,16)){
            case "RETRY"->{
                if(!"FAILED".equals(old))throw stale();
                next="QUEUED";
                k.db.update("update ingest_job set status='QUEUED',stage='QUEUE',error_text=null where doc_id=?",id);
            }
            case "DISABLE"->{
                if(!"PUBLISHED".equals(old))throw stale();
                next="DISABLED";
            }
            case "DELETE"->{
                if(!Set.of("FAILED","DISABLED").contains(old))throw stale();
                if(!k.rows("""
                    select c.id from chunk c where c.doc_id=? and
                    (exists(select 1 from rule_version r where r.chunk_id=c.id)
                    or exists(select 1 from violation v where v.chunk_id=c.id)
                    or exists(select 1 from qa_source s where s.chunk_id=c.id))
                    """,id).isEmpty())throw bad("已有业务引用，请保留归档");
                next="DELETED";
            }
            default->throw bad("未知操作");
        }
        k.db.update("update doc_version set status=?,version=version+1 where id=?",next,id);
        return k.audit.write(actor,"DOC_"+f.action,"document:"+id,Map.of("status",old),Map.of("status",next));
    }
}
