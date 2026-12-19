package cn.fishery.modules.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static cn.fishery.modules.knowledge.Knowledge.*;
import static cn.fishery.modules.knowledge.RetrievalMetrics.*;

@Service
class EvaluationService {
    record Dataset(String title,String region,List<Question> questions){}
    record Config(LocalDate day,List<Long> versions,String corpusHash,String datasetHash,
                  HybridRetrieval.Settings settings,String protocol){}
    record Job(long id,long owner,Dataset dataset,Config config){}
    record Reference(String answer,String source,List<String> urls){}
    record Detail(long id,String status,Dataset dataset,Config config,List<Item> items,Report report,
                  List<Reference> references){}
    private final Knowledge k;
    private final HybridRetrieval retrieval;
    private final TransactionTemplate tx;
    private final ExecutorService pool=new ThreadPoolExecutor(0,2,20,TimeUnit.SECONDS,new SynchronousQueue<>());

    EvaluationService(Knowledge k,HybridRetrieval retrieval,PlatformTransactionManager manager){
        this.k=k;this.retrieval=retrieval;tx=new TransactionTemplate(manager);
    }
    @PreDestroy void close(){pool.shutdownNow();}
    private long owner(Principal p){return k.user(p,"evaluate").id();}

    private static String field(JsonNode node,String name,int limit){
        if(!node.path(name).isTextual())throw bad(name+" 必须为文本");
        return text(node.path(name).textValue(),limit);
    }
    static Dataset parse(JsonNode body){
        String title=field(body,"title",96),region=field(body,"region",48);
        var rows=body.path("questions");
        if(!rows.isArray()||rows.isEmpty()||rows.size()>200)throw bad("每次需导入 1 至 200 道题");
        var questions=new ArrayList<Question>();
        var seen=new HashSet<String>();
        for(var row:rows){
            int n=questions.size()+1;
            String q=field(row,"question",2000);
            if(!seen.add(q))throw bad("第 "+n+" 题重复");
            var gold=row.path("gold");
            if(!gold.isArray()||gold.size()>50)throw bad("第 "+n+" 题须提供 gold 数组，最多 50 条");
            var ids=new LinkedHashSet<Long>();
            for(var id:gold)if(!id.isIntegralNumber()||!id.canConvertToLong()||id.longValue()<1||!ids.add(id.longValue()))
                throw bad("第 "+n+" 题的父块编号须为不重复的正整数");
            questions.add(new Question(q,List.copyOf(ids)));
        }
        return new Dataset(title,region,List.copyOf(questions));
    }

    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static String ids(List<Long> versions){
        return String.join(",",versions.stream().map(String::valueOf).toList());
    }
    List<Map<String,Object>> clauses(Principal p,String region,String term){
        owner(p);
        var versions=retrieval.versions(now().toLocalDate(),text(region,48));
        if(versions.isEmpty())return List.of();
        return k.rows("""
            select c.id,d.title,d.revision,c.clause,left(c.content,160) excerpt
            from chunk c join doc_version d on d.id=c.doc_id where c.strategy='CLAUSE'
            and (locate(?,c.content)>0 or locate(?,d.title)>0 or locate(?,c.clause)>0)
            """+" and d.id in ("+ids(versions)+") order by c.id limit 100",term,term,term);
    }

    Config config(Dataset data){
        var day=now().toLocalDate();
        var versions=retrieval.versions(day,data.region);
        if(versions.isEmpty())throw bad("该地区暂无已发布且生效的索引，请先完成法规入库");
        var sha=digest();
        var parents=new HashSet<Long>();
        k.db.query("""
            select d.id,d.doc_code,d.revision,d.region,d.title,c.id,c.strategy,c.clause,c.content,c.metadata,c.locator
            from doc_version d join chunk c on c.doc_id=d.id
            """+" where d.id in ("+ids(versions)+") order by d.id,c.id",r->{
                if("CLAUSE".equals(r.getString(7)))parents.add(r.getLong(6));
                for(int i=1;i<=11;i++){
                    sha.update(r.getString(i).getBytes(StandardCharsets.UTF_8));
                    sha.update((byte)0);
                }
            });
        if(parents.isEmpty())throw bad("当前语料不存在父条款");
        for(int i=0;i<data.questions.size();i++)if(!parents.containsAll(data.questions.get(i).gold()))
            throw bad("第 "+(i+1)+" 题含无效或不属于当前地区的父块编号");
        var hex=HexFormat.of();
        return new Config(day,versions,hex.formatHex(sha.digest()),
            hex.formatHex(digest().digest(k.encode(data.questions).getBytes(StandardCharsets.UTF_8))),
            retrieval.settings(),"parent-top5-v1");
    }

    private void recover(long user){
        k.db.update("""
            update evaluation_run set active_owner=null,status='FAILED',error_text='任务中断或超时，请重新运行'
            where active_owner=? and updated_at<?
            """,user,now().minusMinutes(6));
    }
    List<Map<String,Object>> list(Principal p){
        long user=owner(p);
        recover(user);
        var result=new ArrayList<>(k.rows("""
            select -id id,title,region,total,'DONE' status,measured_on created_at,total completed
            from evaluation_reference order by measured_on desc
            """));
        result.addAll(k.rows("""
            select e.id,title,region,total,status,created_at,error_text,
            (select count(*) from evaluation_item i where i.run_id=e.id) completed
            from evaluation_run e where owner_id=? order by e.id desc
            """,user));
        return result;
    }
    private Job load(long user,long id){
        return k.db.query("select dataset,config from evaluation_run where owner_id=? and id=?",(r,i)->
            new Job(id,user,parse(k.parse(r.getString(1))),k.json.convertValue(k.parse(r.getString(2)),Config.class)),
            user,id).stream().findFirst().orElseThrow(Knowledge::missing);
    }
    Detail detail(Principal p,long id){
        long user=owner(p);
        // Negative IDs are read-only snapshots, never accepted by load() for cancel/repeat.
        if(id<0)return k.db.query("select detail from evaluation_reference where id=?",
            (r,i)->k.json.convertValue(k.parse(r.getString(1)),Detail.class),-id)
            .stream().findFirst().orElseThrow(Knowledge::missing);
        var job=load(user,id);
        String status=k.db.queryForObject("select status from evaluation_run where id=?",String.class,id);
        var items=k.db.query("select result_json from evaluation_item where run_id=? order by seq",
            (r,i)->k.json.convertValue(k.parse(r.getString(1)),Item.class),id);
        return new Detail(id,status,job.dataset,job.config,items,"DONE".equals(status)?report(items):null,List.of());
    }

    long start(Principal p,JsonNode body,Long repeat){
        long user=owner(p);
        recover(user);
        var original=repeat==null?null:load(user,repeat);
        var data=original==null?parse(body):original.dataset;
        var conf=config(data);
        if(original!=null&&!same(original.config,conf))throw bad("语料或检索配置已变化，请重新导入并核对标准条款");
        long id;
        try{
            id=tx.execute(s->{
                k.db.update("""
                    insert into evaluation_run(owner_id,active_owner,title,region,status,total,dataset,config)
                    values(?,?,?,?,'RUNNING',?,?,?)
                    """,user,user,data.title,data.region,data.questions.size(),k.encode(data),k.encode(conf));
                return k.id();
            });
        }catch(DuplicateKeyException e){throw stale();}
        try{
            pool.execute(()->run(p,new Job(id,user,data,conf)));
        }catch(RejectedExecutionException e){end(id,"FAILED","任务繁忙，请稍后重试");}
        return id;
    }
    private boolean same(Config a,Config b){
        return a.versions.equals(b.versions)&&a.settings.equals(b.settings)&&a.protocol.equals(b.protocol)
            &&a.corpusHash.equals(b.corpusHash)&&a.datasetHash.equals(b.datasetHash);
    }
    private void end(long id,String status,String error){
        k.db.update("update evaluation_run set status=?,error_text=?,active_owner=null,updated_at=? where id=? and status='RUNNING'",
            status,error,now(),id);
    }
    void cancel(Principal p,long id){
        load(owner(p),id);
        end(id,"CANCELLED","已停止，不纳入统计");
    }
    private boolean active(Principal p,Job job){
        return owner(p)==job.owner&&!k.rows("select id from evaluation_run where id=? and active_owner=?",job.id,job.owner).isEmpty();
    }
    private void run(Principal p,Job job){
        try{
            int seq=0;
            for(var q:job.dataset.questions){
                var candidates=new HashMap<Long,HybridRetrieval.Source>();
                var result=retrieval.search(q.question(),job.dataset.region,candidates,(day,versions)->{
                    if(!versions.equals(job.config.versions)||!day.equals(job.config.day)||!active(p,job))throw stale();
                });
                if(!active(p,job))return;
                int index=++seq;
                var item=evaluate(q,result,candidates);
                tx.executeWithoutResult(s->{
                    if(k.db.update("update evaluation_run set updated_at=current_timestamp(3) where id=? and status='RUNNING'",job.id)==1)
                        k.db.update("insert into evaluation_item(run_id,seq,result_json) values(?,?,?)",job.id,index,k.encode(item));
                });
            }
            var finalConfig=config(job.dataset);
            if(!job.config.day.equals(finalConfig.day)||!same(job.config,finalConfig))end(job.id,"FAILED","日期、语料或配置已改变，本次结果无效");
            else end(job.id,"DONE",null);
        }catch(ResponseStatusException e){
            end(job.id,"FAILED","授权或有效语料发生变化，请核对后重新运行");
        }catch(RuntimeException e){
            end(job.id,"FAILED","评测中断，请检查索引或服务状态");
        }
    }
}
