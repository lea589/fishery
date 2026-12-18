package cn.fishery.modules.knowledge;

import java.util.*;
import static cn.fishery.modules.knowledge.HybridRetrieval.*;

final class RetrievalMetrics {
    private RetrievalMetrics(){}
    enum Method {BM25,DENSE,RRF,RERANK}
    record Question(String question,List<Long> gold){}
    record Score(double recall,double precision,double mrr,double ndcg){}
    record Hit(long child,long parent,int position,double score,String title,int revision,String clause,String excerpt){}
    record Group(Method method,List<Hit> top,List<Long> parents,Score score,String error){}
    record Item(Question input,List<Group> groups,Map<String,Long> millis,List<String> warnings){}
    record Summary(Method method,int scored,int failed,int negatives,int empty,Score mean){}
    record Report(List<Summary> summary,int paired,Double recallGainPoints,double averageMs,long maxMs){}

    static Score score(List<Long> parents,List<Long> gold){
        if(gold.isEmpty())return null;
        int found=0;
        double rr=0,dcg=0,ideal=0;
        for(int i=0;i<Math.min(TOP,gold.size());i++)ideal+=1/Math.log(i+2);
        for(int i=0;i<parents.size();i++)if(gold.contains(parents.get(i))){
            if(found++==0)rr=1.0/(i+1);
            dcg+=1/Math.log(i+2);
        }
        return new Score((double)found/gold.size(),(double)found/TOP,rr,dcg/ideal);
    }

    static Item evaluate(Question q,Result result,Map<Long,Source> sources){
        var groups=new ArrayList<Group>();
        for(var method:Method.values()){
            var ranks=switch(method){
                case BM25->result.bm25();
                case DENSE->result.dense();
                case RRF->result.fused();
                case RERANK->result.reranked();
            };
            var failures=new ArrayList<String>();
            for(var warning:result.warnings()){
                if(warning.equals("DENSE_UNAVAILABLE")&&method==Method.BM25)continue;
                if(warning.equals("BM25_UNAVAILABLE")&&method==Method.DENSE)continue;
                if(warning.equals("RERANK_UNAVAILABLE")&&method!=Method.RERANK)continue;
                failures.add(warning);
            }
            var top=new ArrayList<Hit>();
            var parents=new LinkedHashSet<Long>();
            for(var rank:ranks.stream().limit(TOP).toList()){
                var s=sources.get(rank.child());
                if(s==null){failures.add("STALE_HITS");break;}
                top.add(new Hit(rank.child(),s.parent(),rank.position(),rank.score(),s.title(),s.revision(),s.clause(),s.excerpt()));
                parents.add(s.parent());
            }
            var ids=List.copyOf(parents);
            groups.add(new Group(method,top,ids,failures.isEmpty()?score(ids,q.gold):null,String.join(", ",failures)));
        }
        return new Item(q,groups,result.millis(),result.warnings());
    }

    static Report report(List<Item> items){
        var summary=new ArrayList<Summary>();
        for(var method:Method.values()){
            int n=0,failed=0,negatives=0,empty=0;
            double recall=0,precision=0,mrr=0,ndcg=0;
            for(var item:items){
                var group=item.groups.get(method.ordinal());
                if(!group.error.isEmpty()){failed++;continue;}
                if(group.score==null){
                    negatives++;
                    if(group.parents.isEmpty())empty++;
                    continue;
                }
                var s=group.score;
                n++;recall+=s.recall;precision+=s.precision;mrr+=s.mrr;ndcg+=s.ndcg;
            }
            summary.add(new Summary(method,n,failed,negatives,empty,n==0?null:new Score(recall/n,precision/n,mrr/n,ndcg/n)));
        }
        int paired=0;
        double gain=0;
        var times=new LongSummaryStatistics();
        for(var item:items){
            times.accept(item.millis.get("TOTAL"));
            var dense=item.groups.get(Method.DENSE.ordinal()).score;
            var hybrid=item.groups.get(Method.RRF.ordinal()).score;
            if(dense!=null&&hybrid!=null){paired++;gain+=hybrid.recall-dense.recall;}
        }
        return new Report(summary,paired,paired==0?null:100*gain/paired,times.getAverage(),items.isEmpty()?0:times.getMax());
    }
}
