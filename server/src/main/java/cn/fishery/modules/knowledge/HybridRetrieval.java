package cn.fishery.modules.knowledge;

import cn.fishery.modules.knowledge.LegalIndex.Hit;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class HybridRetrieval implements DocumentRetriever {
    static final int RRF_K=60,FUSED_LIMIT=10,TOP=5;
    record Rank(long child,int position,double score){}
    record Source(long doc,String code,int revision,String title,String region,String clause,
                  long child,long parent,String excerpt,String text,String childLocator,String parentLocator){}
    record Result(LocalDate date,String region,List<Long> versions,String collection,String embedding,String reranker,
                  List<Rank> dense,List<Rank> bm25,List<Rank> fused,List<Rank> reranked,
                  List<Source> sources,List<String> warnings,Map<String,Long> millis){}

    private final Knowledge k;
    private final LegalIndex index;
    private final ObjectProvider<EmbeddingModel> embeddings;
    private final ObjectProvider<Reranker> rerankers;
    private final String embedding,reranker;

    HybridRetrieval(Knowledge k,LegalIndex index,ObjectProvider<EmbeddingModel> embeddings,
                    ObjectProvider<Reranker> rerankers,@Value("${fishery.ai.embedding}") String embedding,
                    @Value("${fishery.ai.rerank}") String reranker){
        this.k=k;
        this.index=index;
        this.embeddings=embeddings;
        this.rerankers=rerankers;
        this.embedding=embedding;
        this.reranker=reranker;
    }

    @Override public List<Document> retrieve(Query query){
        var result=search(query.text(),(String)query.context().get("region"));
        return result.sources.stream().map(s->Document.builder().id(Long.toString(s.parent)).text(s.text)
            .metadata(Map.of("doc",s.doc,"code",s.code,"revision",s.revision,"title",s.title,
                "region",s.region,"clause",s.clause,"child",s.child,"locator",s.parentLocator,
                "warnings",result.warnings)).build()).toList();
    }

    private static final String ACTIVE="""
        d.status='PUBLISHED' and d.valid_from<=? and (d.valid_to is null or d.valid_to>?)
        and d.region in ('全国',?,?,?,?) and exists
        (select 1 from ingest_job j where j.doc_id=d.id and j.status='DONE' and j.stage='DONE')
        """;

    Result search(String question,String area){
        return search(question,area,null,(day,docs)->{});
    }
    static String canonical(String region){
        return switch(region){
            case "湛江","广东湛江","广东省湛江市" -> "湛江市";
            case "广东" -> "广东省";
            default -> region;
        };
    }
    private static String province(String region){
        return "湛江市".equals(canonical(region))?"广东省":"全国";
    }
    private static String shortName(String region){
        return switch(canonical(region)){
            case "湛江市" -> "湛江";
            case "广东省" -> "广东";
            default -> region;
        };
    }
    List<Long> versions(LocalDate date,String region){
        return k.db.queryForList("select d.id from doc_version d where "+ACTIVE+" order by d.id",
            Long.class,date,date,region,canonical(region),province(region),shortName(region));
    }
    record Settings(String collection,String embedding,String reranker,int depth,int rrfK,int fused,int limit){}
    Settings settings(){return new Settings(index.collection(),embedding,reranker,LegalIndex.SEARCH_DEPTH,RRF_K,FUSED_LIMIT,TOP);}

    // The evaluation keeps all validated candidates, not just the final parent documents.
    Result search(String question,String area,Map<Long,Source> evaluated,
                  java.util.function.BiConsumer<LocalDate,List<Long>> guard){
        String q=question==null?"":question.strip();
        String region=area==null||area.isBlank()?"全国":area.strip();
        if(q.isBlank()||q.codePointCount(0,q.length())>2000||region.length()>48)
            throw new IllegalArgumentException("问题或地区长度不合法");
        long start=System.nanoTime();
        var date=Knowledge.now().toLocalDate();
        var docs=versions(date,region);
        guard.accept(date,docs);
        var warnings=new ArrayList<String>();
        var times=new LinkedHashMap<String,Long>();
        List<Rank> dense=List.of(),bm25=List.of(),fused=List.of(),reranked=List.of();
        List<Source> sources=List.of();
        if(!docs.isEmpty()){
            var hits=new HashMap<Long,Hit>();
            dense=route("DENSE",()->index.dense(docs,embeddings.getObject().embed(q)),hits,warnings,times);
            bm25=route("BM25",()->index.sparse(docs,q),hits,warnings,times);
            if(warnings.size()==2)warnings.add("RETRIEVAL_UNAVAILABLE");
            // Online checklists need both pre-departure obligations and carriage rules.
            // Keep the four evaluation routes on their original, unexpanded queries.
            boolean checklist=evaluated==null && departureChecklist(q);
            if(checklist){
                route("DEPARTURE",()->index.sparse(docs,"出航前 证件携带齐全 出海报备 渔船证件"),hits,warnings,times);
                route("CARRIAGE",()->index.sparse(docs,"渔业船舶 证书 必须随船携带 渔业捕捞许可证"),hits,warnings,times);
            }
            hits.values().removeIf(hit->!docs.contains(hit.doc()));
            var candidates=read(hits,region);
            if(candidates.size()!=hits.size())warnings.add("STALE_HITS");
            fused=fuse(dense,bm25,candidates.keySet());
            var focused=checklist?departureEvidence(candidates):List.<Source>of();
            var input=focused.isEmpty()?fused.stream().map(r->candidates.get(r.child)).toList():focused;
            if(!input.isEmpty()){
                guard.accept(date,docs);
                // A failed route invalidates both hybrid experiments. Online chat still uses fallback.
                if(evaluated==null||warnings.isEmpty()){
                    long before=System.nanoTime();
                    try{
                        var matches=rerankers.getObject().rank(q,input.stream().map(Source::excerpt).toList(),TOP);
                        var ranked=new ArrayList<Rank>();
                        for(var m:matches)
                            ranked.add(new Rank(input.get(m.index()).child,ranked.size()+1,m.relevance_score()));
                        reranked=List.copyOf(ranked);
                    }catch(RuntimeException e){
                        warnings.add("RERANK_UNAVAILABLE");
                    }
                    times.put("RERANK",elapsed(before));
                }
                var current=read(hits,region);
                if(evaluated!=null)candidates.forEach((id,s)->{
                    if(s.equals(current.get(id)))evaluated.put(id,s);
                });
                var unique=new LinkedHashMap<Long,Source>();
                var ordered=reranked.isEmpty()?input:reranked.stream().map(r->candidates.get(r.child)).toList();
                for(var s:ordered.stream().limit(TOP).toList()){
                    if(s.equals(current.get(s.child)))unique.putIfAbsent(s.parent,s);
                    else if(!warnings.contains("STALE_HITS"))warnings.add("STALE_HITS");
                }
                sources=List.copyOf(unique.values());
            }
        }
        times.put("TOTAL",elapsed(start));
        return new Result(date,region,docs,index.collection(),embedding,reranker,dense,bm25,fused,reranked,
            sources,List.copyOf(warnings),Map.copyOf(times));
    }

    private static boolean departureChecklist(String q){
        return q.matches("(?s).*(出海|出港|出航|离港).*")
            && q.matches("(?s).*(证件|证照|哪些证|什么证|哪几种证).*")
            && !q.matches("(?s).*(租赁|注销|变更|补办|换发|船员|处罚|罚款).*");
    }

    private static List<Source> departureEvidence(Map<Long,Source> candidates){
        var selected=new LinkedHashMap<Long,Source>();
        var ordered=candidates.values().stream().sorted(Comparator.comparingLong(Source::child)).toList();
        // Use validated excerpts only. A definition alone cannot establish a duty.
        for(String pattern:List.of("办理.{0,100}证书.{0,60}证件齐全","出航前.{0,100}证件",
                "(证书|许可证).{0,20}随船携带")){
            var rule=java.util.regex.Pattern.compile(pattern);
            for(var s:ordered)if(rule.matcher(s.excerpt).find())selected.putIfAbsent(s.parent,s);
        }
        if(!selected.isEmpty())for(var s:ordered)
            if(s.excerpt.contains("渔船证件，是指"))selected.putIfAbsent(s.parent,s);
        return selected.values().stream().limit(FUSED_LIMIT).toList();
    }

    private static long elapsed(long start){return (System.nanoTime()-start)/1_000_000;}

    private static List<Rank> route(String name,Supplier<List<Hit>> search,Map<Long,Hit> hits,
                                    List<String> warnings,Map<String,Long> times){
        long start=System.nanoTime();
        try{
            var ranks=new LinkedHashMap<Long,Rank>();
            var matches=search.get();
            for(var hit:matches){
                long id=hit.piece().id();
                if(!Double.isFinite(hit.score()))throw new IllegalStateException("Invalid score");
                ranks.putIfAbsent(id,new Rank(id,ranks.size()+1,hit.score()));
            }
            for(var hit:matches)hits.putIfAbsent(hit.piece().id(),hit);
            return List.copyOf(ranks.values());
        }catch(RuntimeException e){
            warnings.add(name+"_UNAVAILABLE");
            return List.of();
        }finally{times.put(name,elapsed(start));}
    }

    static List<Rank> fuse(List<Rank> dense,List<Rank> bm25,Set<Long> valid){
        var scores=new HashMap<Long,Double>();
        for(var route:List.of(dense,bm25))
            for(var r:route)if(valid.contains(r.child))scores.merge(r.child,1.0/(RRF_K+r.position),Double::sum);
        var result=new ArrayList<Rank>();
        scores.entrySet().stream().sorted(Map.Entry.<Long,Double>comparingByValue().reversed()
            .thenComparing(Map.Entry.comparingByKey())).limit(FUSED_LIMIT)
            .forEach(e->result.add(new Rank(e.getKey(),result.size()+1,e.getValue())));
        return List.copyOf(result);
    }

    // Only numeric primary keys enter this bounded predicate. Scope and dates stay parameterized.
    private Map<Long,Source> read(Map<Long,Hit> hits,String region){
        if(hits.isEmpty())return Map.of();
        var date=Knowledge.now().toLocalDate();
        String pairs=hits.values().stream().map(h->"(c.id="+h.piece().id()+" and p.id="+h.piece().parent()+")")
            .collect(Collectors.joining(" or "));
        var sources=new HashMap<Long,Source>();
        k.db.query("""
            select d.id,d.doc_code,d.revision,d.title,d.region,p.clause,c.id,p.id,c.content,p.content,
                   c.locator,p.locator,c.metadata
            from doc_version d join chunk c on c.doc_id=d.id and c.strategy='CHILD'
            join chunk p on p.doc_id=d.id and p.strategy='CLAUSE'
            where """+" "+ACTIVE+" and ("+pairs+")",r->{
                var s=new Source(r.getLong(1),r.getString(2),r.getInt(3),r.getString(4),r.getString(5),
                    r.getString(6),r.getLong(7),r.getLong(8),r.getString(9),r.getString(10),r.getString(11),r.getString(12));
                var h=hits.get(s.child);
                var loc=k.parse(s.childLocator);
                int from=loc.path("start").asInt(-1),to=loc.path("end").asInt(-1);
                if(s.doc==h.doc()&&s.excerpt.equals(h.piece().content())&&k.parse(r.getString(13)).path("parent").asLong()==s.parent
                    &&from>=0&&to>from&&to<=s.text.length()&&s.text.substring(from,to).equals(s.excerpt))
                    sources.put(s.child,s);
            },date,date,region,canonical(region),province(region),shortName(region));
        return sources;
    }
}
