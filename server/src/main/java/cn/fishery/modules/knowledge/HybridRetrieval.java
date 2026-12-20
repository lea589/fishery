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
    static final int ONLINE_DEPTH=40,ONLINE_PARENTS=30,CONSENSUS_LIMIT=3;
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
            boolean online=evaluated==null;
            dense=route("DENSE",()->{
                var vector=embeddings.getObject().embed(q);
                return online?index.dense(docs,vector,ONLINE_DEPTH):index.dense(docs,vector);
            },hits,warnings,times);
            bm25=route("BM25",()->online?index.sparse(docs,q,ONLINE_DEPTH):index.sparse(docs,q),hits,warnings,times);
            if(warnings.size()==2)warnings.add("RETRIEVAL_UNAVAILABLE");
            hits.values().removeIf(hit->!docs.contains(hit.doc()));
            var candidates=read(hits,region);
            if(candidates.size()!=hits.size())warnings.add("STALE_HITS");
            // Keep the original child-level experiment reproducible.
            fused=online?fuseParents(dense,bm25,candidates):fuse(dense,bm25,candidates.keySet());
            if(!fused.isEmpty()){
                guard.accept(date,docs);
                // A failed route invalidates both hybrid experiments. Online chat still uses fallback.
                if(evaluated==null||warnings.isEmpty()){
                    long before=System.nanoTime();
                    var input=fused.stream().map(r->candidates.get(r.child)).toList();
                    try{
                        var texts=input.stream().map(s->online?context(s):s.excerpt).toList();
                        var matches=rerankers.getObject().rank(q,texts,TOP);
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
                var order=online?combine(fused,reranked):(reranked.isEmpty()?fused:reranked).stream().limit(TOP).toList();
                for(var rank:order){
                    var s=candidates.get(rank.child);
                    if(s.equals(current.get(rank.child)))unique.putIfAbsent(s.parent,s);
                    else if(!warnings.contains("STALE_HITS"))warnings.add("STALE_HITS");
                    if(unique.size()==TOP)break;
                }
                sources=List.copyOf(unique.values());
            }
        }
        times.put("TOTAL",elapsed(start));
        return new Result(date,region,docs,index.collection(),embedding,reranker,dense,bm25,fused,reranked,
            sources,List.copyOf(warnings),Map.copyOf(times));
    }

    private static long elapsed(long start){return (System.nanoTime()-start)/1_000_000;}

    // One vote per route and parent, even when the routes hit different paragraphs.
    static List<Rank> fuseParents(List<Rank> dense,List<Rank> bm25,Map<Long,Source> candidates){
        var scores=new HashMap<Long,Double>();
        var best=new HashMap<Long,Rank>();
        for(var route:List.of(dense,bm25)){
            var seen=new HashSet<Long>();
            for(var rank:route){
                var source=candidates.get(rank.child);
                if(source==null||!seen.add(source.parent))continue;
                scores.merge(source.parent,1.0/(RRF_K+rank.position),Double::sum);
                best.merge(source.parent,rank,(a,b)->a.position<=b.position?a:b);
            }
        }
        var result=new ArrayList<Rank>();
        scores.entrySet().stream().sorted(Map.Entry.<Long,Double>comparingByValue().reversed()
            .thenComparing(Map.Entry.comparingByKey())).limit(ONLINE_PARENTS)
            .forEach(e->result.add(new Rank(best.get(e.getKey()).child,result.size()+1,e.getValue())));
        return List.copyOf(result);
    }

    private String context(Source s){
        // Use the validated offset: identical wording may occur in several paragraphs.
        int limit=1600;
        int hit=k.parse(s.childLocator).path("start").asInt();
        int start=Math.max(0,Math.min(hit-Math.max(0,(limit-s.excerpt.length())/2),s.text.length()-limit));
        int end=Math.min(s.text.length(),start+limit);
        if(start>0&&Character.isLowSurrogate(s.text.charAt(start)))start--;
        if(end<s.text.length()&&Character.isLowSurrogate(s.text.charAt(end)))end++;
        return s.title+" "+s.clause+"\n"+s.text.substring(start,end);
    }

    // With one vote per route, a single route cannot exceed 1/(K+1).
    // Keep the rerank leader even when only semantic or keyword search found it.
    static List<Rank> combine(List<Rank> fused,List<Rank> reranked){
        if(reranked.isEmpty())return fused;
        var order=new LinkedHashMap<Long,Rank>();
        var shared=fused.stream().filter(r->r.score>1.0/(RRF_K+1)).toList();
        order.put(reranked.get(0).child,reranked.get(0));
        shared.stream().limit(CONSENSUS_LIMIT).forEach(r->order.putIfAbsent(r.child,r));
        var supported=shared.stream().map(Rank::child).collect(Collectors.toSet());
        for(var r:reranked)if(supported.contains(r.child))order.putIfAbsent(r.child,r);
        // When routes disagree or one is down, avoid starving the answer of evidence.
        if(shared.size()<CONSENSUS_LIMIT){
            for(var r:reranked)order.putIfAbsent(r.child,r);
            for(var r:fused)order.putIfAbsent(r.child,r);
        }
        return List.copyOf(order.values());
    }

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
