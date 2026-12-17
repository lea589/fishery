package cn.fishery.modules.knowledge;

import java.util.*;
import org.springframework.web.client.RestClient;

final class Reranker {
    private final RestClient api;
    private final String model;
    Reranker(RestClient api,String model){this.api=api;this.model=model;}
    record Match(Integer index,Double relevance_score){}
    record Output(List<Match> results){}
    record Response(Output output){}

    List<Match> rank(String question,List<String> documents,int limit){
        if(question.isBlank()||documents.isEmpty()||limit<1)throw new IllegalArgumentException("Empty rerank input");
        int n=Math.min(limit,documents.size());
        var body=Map.of("model",model,"input",Map.of("query",question,"documents",documents),
            "parameters",Map.of("top_n",n,"return_documents",false));
        var result=api.post().uri("/api/v1/services/rerank/text-rerank/text-rerank")
            .body(body).retrieve().body(Response.class);
        var seen=new HashSet<Integer>();
        if(result==null||result.output==null||result.output.results==null||result.output.results.size()!=n)
            throw new IllegalStateException("Incomplete rerank response");
        for(var m:result.output.results){
            if(m==null||m.index==null||m.relevance_score==null||m.index<0||m.index>=documents.size()||!seen.add(m.index)||!Double.isFinite(m.relevance_score))
                throw new IllegalStateException("Invalid rerank result");
        }
        return List.copyOf(result.output.results);
    }
}
