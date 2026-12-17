package cn.fishery.modules.knowledge;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static cn.fishery.modules.knowledge.Knowledge.*;

@Component
class Ingestion {
    private final Knowledge k;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectProvider<MineruClient> parser;
    private final ObjectProvider<EmbeddingModel> embeddings;
    private final DocumentFiles files;
    private final LegalIndex index;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy=new AtomicBoolean();
    Ingestion(Knowledge k,PlatformTransactionManager manager,ObjectProvider<MineruClient> parser,
              ObjectProvider<EmbeddingModel> embeddings,DocumentFiles files,LegalIndex index){
        this.k=k;db=k.db;tx=new TransactionTemplate(manager);this.parser=parser;
        this.embeddings=embeddings;this.files=files;this.index=index;
    }
    @jakarta.annotation.PreDestroy void close(){worker.shutdownNow();}
    @Scheduled(fixedDelay=2500,initialDelay=5000)
    void tick(){
        if(busy.compareAndSet(false,true))worker.execute(()->{
            try{runNext();}
            catch(Exception e){org.slf4j.LoggerFactory.getLogger(getClass()).error("法规任务调度异常 {}",e.getClass().getSimpleName());}
            finally{busy.set(false);}
        });
    }
    private static final String AVAILABLE="(status='QUEUED' or (status='RUNNING' and updated_at<?))";
    void runNext(){
        var cutoff=now().minusMinutes(20);
        for(long job:db.queryForList("select id from ingest_job where "+AVAILABLE+" order by id limit 1",Long.class,cutoff)){
            if(db.update("update ingest_job set status='RUNNING',updated_at=?,version=version+1 where id=? and "+AVAILABLE,now(),job,cutoff)!=1)return;
            var r=k.rows("""
                select j.version,d.id,d.doc_code,d.region,d.revision,d.valid_from,d.valid_to,a.object_key,a.uploader_id
                from ingest_job j join doc_version d on d.id=j.doc_id join attachment a on a.id=d.file_id
                where j.id=? and d.status='QUEUED'
                """,job).get(0);
            long id=((Number)r.get("id")).longValue();
            int lease=(int)r.get("version");
            String error="读取原件失败，请检查 MinIO";
            try{
                var pieces=children(id);
                if(pieces.isEmpty()){
                    progress(job,lease,"EXTRACT",0,0);
                    String key=r.get("object_key").toString();
                    if(parser.getIfAvailable()==null)throw new ConfigurationFailure("未配置 MINERU_API_TOKEN，配置后重启并重试");
                    var bytes=files.get(key);
                    error="MinerU 解析失败，请检查令牌、配额和文件内容";
                    String markdown=parser.getObject().extract(key.substring(key.lastIndexOf('/')+1),bytes);
                    error="保存解析文本失败，请检查 MinIO";
                    files.put(key+".md",markdown.getBytes(StandardCharsets.UTF_8));
                    progress(job,lease,"SPLIT",0,0);
                    error="未获得有效文本或超过分块上限，请检查原件";
                    var blocks=LegalSplitter.split(markdown);
                    error="保存条款失败，请检查文本与数据库";
                    tx.executeWithoutResult(s->{
                        progress(job,lease,"SPLIT",0,0);
                        save(id,blocks);
                    });
                    pieces=children(id);
                }
                int total=pieces.size();
                progress(job,lease,"EMBED",0,total);
                var model=embeddings.getIfAvailable();
                if(model==null)throw new ConfigurationFailure("未配置百炼密钥（DASHSCOPE_API_KEY 或 ali_api），配置后重启并重试");
                // Milvus 2.6 encodes EmbeddedText with the JVM default charset.
                if(!StandardCharsets.UTF_8.equals(java.nio.charset.Charset.defaultCharset()))
                    throw new ConfigurationFailure("中文检索需要 UTF-8，请添加 JVM 参数 -Dfile.encoding=UTF-8 后重启并重试");
                error="Milvus 集合初始化失败，请检查服务或索引配置";
                index.prepare();
                var doc=new LegalIndex.Version(id,(int)r.get("revision"),r.get("region").toString(),
                    r.get("valid_from").toString(),Objects.toString(r.get("valid_to"),null));
                var existing=index.existing(id,total);
                var pending=pieces.stream().filter(piece->!existing.contains(piece)).toList();
                for(int i=0;i<pending.size();i+=10){
                    var batch=pending.subList(i,Math.min(pending.size(),i+10));
                    error="百炼向量化失败，请检查密钥、地址与额度";
                    var vectors=model.embed(batch.stream().map(LegalIndex.Piece::content).toList());
                    error="向量写入失败，请检查 Milvus 或向量维度";
                    index.write(doc,batch,vectors);
                    progress(job,lease,"EMBED",total-pending.size()+i+batch.size(),total);
                }
                progress(job,lease,"VERIFY",total,total);
                error="索引核验不一致，未发布，请重试";
                index.verify(id,pieces);
                error="发布失败，请检查该文号的版本号或生效顺序";
                tx.executeWithoutResult(s->publish(job,lease,id,r,total));
            }catch(Exception ex){
                String reason=ex instanceof ConfigurationFailure?ex.getMessage():error;
                tx.executeWithoutResult(s->{
                    if(db.update("update ingest_job set status='FAILED',error_text=? where id=? and version=? and status='RUNNING'",reason,job,lease)==1)
                        db.update("update doc_version set status='FAILED',version=version+1 where id=? and status='QUEUED'",id);
                });
                if(ex instanceof InterruptedException)Thread.currentThread().interrupt();
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("法规任务 {} 失败 {} {}",job,reason,ex.getClass().getSimpleName());
            }
        }
    }
    static class ConfigurationFailure extends RuntimeException{
        ConfigurationFailure(String message){super(message);}
    }
    private void progress(long job,int lease,String stage,int done,int total){
        if(db.update("""
            update ingest_job set stage=?,counts=?,updated_at=? where id=? and version=? and status='RUNNING'
            """,stage,k.encode(Map.of("done",done,"total",total)),now(),job,lease)!=1)throw stale();
    }
    private void save(long id,List<LegalSplitter.Block> blocks){
        int parent=0,child=0;
        String sql="insert into chunk(doc_id,strategy,ordinal_no,clause,content,locator,metadata) values(?,?,?,?,?,?,?)";
        for(var b:blocks){
            String locator=k.encode(Map.of("paragraph",b.paragraph(),"offset",b.offset()));
            db.update(sql,id,"CLAUSE",++parent,b.path(),b.content(),locator,"{}");
            long parentId=k.id();
            int from=0;
            for(String part:b.children()){
                int found=b.content().indexOf(part,from);
                from=found+part.length();
                db.update(sql,id,"CHILD",++child,b.path(),part,k.encode(Map.of("start",found,"end",from)),
                    k.encode(Map.of("parent",parentId)));
            }
        }
    }
    private List<LegalIndex.Piece> children(long id){
        return db.query("select id,metadata,content from chunk where doc_id=? and strategy='CHILD' order by ordinal_no",
            (r,i)->new LegalIndex.Piece(r.getLong(1),k.parse(r.getString(2)).path("parent").asLong(),r.getString(3)),id);
    }
    private void publish(long job,int lease,long id,Map<String,Object> row,int total){
        progress(job,lease,"VERIFY",total,total);
        var start=LocalDate.parse(row.get("valid_from").toString());
        for(var old:k.rows("""
            select d.id,d.valid_from,d.valid_to,d.revision,d.status,j.stage from doc_version d
            left join ingest_job j on j.doc_id=d.id where d.doc_code=? order by d.id for update
            """,row.get("doc_code"))){
            if(!"DONE".equals(old.get("stage")))continue;
            if((int)old.get("revision")>=(int)row.get("revision")||!start.isAfter(LocalDate.parse(old.get("valid_from").toString())))throw stale();
            if(old.get("valid_to")==null||LocalDate.parse(old.get("valid_to").toString()).isAfter(start))
                db.update("update doc_version set valid_to=?,version=version+1 where id=?",start,old.get("id"));
        }
        if(db.update("update doc_version set status='PUBLISHED',version=version+1 where id=? and status='QUEUED'",id)!=1)throw stale();
        db.update("update ingest_job set status='DONE',stage='DONE' where id=?",job);
        k.audit.write(((Number)row.get("uploader_id")).longValue(),"DOC_PUBLISH","document:"+id,Map.of(),Map.of("children",total,"collection",index.collection()));
    }
}
