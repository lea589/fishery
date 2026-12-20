package cn.fishery.modules.knowledge;

import com.google.gson.*;
import io.milvus.common.clientenum.FunctionType;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.*;
import io.milvus.v2.service.collection.request.*;
import io.milvus.v2.service.vector.request.*;
import io.milvus.v2.service.vector.request.data.*;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class LegalIndex {
    static final int SEARCH_DEPTH=20;
    record Piece(long id,long parent,String content){}
    record Hit(long doc,Piece piece,double score){}

    List<Hit> dense(List<Long> docs,float[] vector){
        return dense(docs,vector,SEARCH_DEPTH);
    }
    List<Hit> dense(List<Long> docs,float[] vector,int depth){
        if(vector.length!=1024)throw new IllegalArgumentException("Invalid dimension");
        double norm=0;
        for(float v:vector)norm+=v*(double)v;
        if(!Double.isFinite(norm)||norm==0)throw new IllegalArgumentException("Invalid vector");
        return search(docs,"dense",new FloatVec(vector),depth);
    }
    List<Hit> sparse(List<Long> docs,String question){
        return sparse(docs,question,SEARCH_DEPTH);
    }
    List<Hit> sparse(List<Long> docs,String question,int depth){
        if(!java.nio.charset.StandardCharsets.UTF_8.equals(java.nio.charset.Charset.defaultCharset()))
            throw new IllegalStateException("UTF-8 required");
        return search(docs,"sparse",new EmbeddedText(question),depth);
    }
    private List<Hit> search(List<Long> docs,String field,BaseVector vector,int depth){
        if(docs.isEmpty())return List.of();
        var matches=clients.getObject().search(SearchReq.builder().collectionName(name).annsField(field)
            .filter("doc_id in "+docs).data(List.of(vector)).consistencyLevel(ConsistencyLevel.STRONG)
            .outputFields(List.of("doc_id","parent_id","content")).topK(depth).build()).getSearchResults();
        if(matches.size()!=1)throw new IllegalStateException("Invalid result count");
        return matches.get(0).stream().map(m->{
            var fields=m.getEntity();
            return new Hit(((Number)fields.get("doc_id")).longValue(),
                new Piece(((Number)m.getId()).longValue(),((Number)fields.get("parent_id")).longValue(),
                    (String)fields.get("content")),m.getScore());
        }).toList();
    }
    record Version(long id,int revision,String region,String start,String end){}
    private final String name;
    String collection(){return name;}
    private final ObjectProvider<MilvusClientV2> clients;
    LegalIndex(ObjectProvider<MilvusClientV2> clients,@Value("${fishery.milvus.collection:legal_v1}") String name){
        this.clients=clients;this.name=name;
    }
    private static AddFieldReq number(String field){
        return AddFieldReq.builder().fieldName(field).dataType(DataType.Int64).build();
    }
    void prepare(){
        var db=clients.getObject();
        if(db.hasCollection(HasCollectionReq.builder().collectionName(name).build())){
            db.loadCollection(LoadCollectionReq.builder().collectionName(name).build());
            return;
        }
        var schema=db.createSchema();
        schema.addField(AddFieldReq.builder().fieldName("id").dataType(DataType.Int64).isPrimaryKey(true).autoID(false).build());
        for(String field:List.of("parent_id","doc_id","revision","valid_from","valid_to"))schema.addField(number(field));
        schema.addField(AddFieldReq.builder().fieldName("region").dataType(DataType.VarChar).maxLength(256).build());
        schema.addField(AddFieldReq.builder().fieldName("content").dataType(DataType.VarChar).maxLength(4096)
            .enableAnalyzer(true).analyzerParams(Map.of("type","chinese")).build());
        schema.addField(AddFieldReq.builder().fieldName("dense").dataType(DataType.FloatVector).dimension(1024).build());
        schema.addField(AddFieldReq.builder().fieldName("sparse").dataType(DataType.SparseFloatVector).build());
        schema.addFunction(CreateCollectionReq.Function.builder().name("legal_bm25").functionType(FunctionType.BM25)
            .inputFieldNames(List.of("content")).outputFieldNames(List.of("sparse")).build());
        db.createCollection(CreateCollectionReq.builder().collectionName(name).collectionSchema(schema)
            .indexParams(List.of(
                IndexParam.builder().fieldName("dense").indexType(IndexParam.IndexType.AUTOINDEX).metricType(IndexParam.MetricType.COSINE).build(),
                IndexParam.builder().fieldName("sparse").indexType(IndexParam.IndexType.SPARSE_INVERTED_INDEX).metricType(IndexParam.MetricType.BM25).build()
            )).build());
    }
    void write(Version doc,List<Piece> pieces,List<float[]> vectors){
        if(pieces.size()!=vectors.size())throw new IllegalStateException("Embedding count");
        List<JsonObject> data=new ArrayList<>();
        for(int i=0;i<pieces.size();i++){
            var piece=pieces.get(i);
            var dense=new JsonArray();
            boolean nonzero=false;
            for(float value:vectors.get(i)){
                if(!Float.isFinite(value))throw new IllegalStateException("Embedding value");
                if(value!=0)nonzero=true;
                dense.add(value);
            }
            if(dense.size()!=1024||!nonzero)throw new IllegalStateException("Embedding dimension or norm");
            var item=new JsonObject();
            item.addProperty("id",piece.id);item.addProperty("parent_id",piece.parent);
            item.addProperty("doc_id",doc.id);item.addProperty("region",doc.region);
            item.addProperty("revision",doc.revision);item.addProperty("content",piece.content);
            item.addProperty("valid_from",Long.parseLong(doc.start.replace("-","")));
            item.addProperty("valid_to",doc.end==null?99999999L:Long.parseLong(doc.end.replace("-","")));
            item.add("dense",dense);data.add(item);
        }
        clients.getObject().upsert(UpsertReq.builder().collectionName(name).data(data).build());
    }
    Set<Piece> existing(long doc,int limit){
        var rows=clients.getObject().query(QueryReq.builder().collectionName(name).filter("doc_id == "+doc)
            .outputFields(List.of("id","parent_id","content")).consistencyLevel(ConsistencyLevel.STRONG)
            .limit(limit+1L).build()).getQueryResults();
        var actual=new HashSet<Piece>();
        for(var row:rows){
            var r=row.getEntity();
            actual.add(new Piece(((Number)r.get("id")).longValue(),((Number)r.get("parent_id")).longValue(),r.get("content").toString()));
        }
        if(rows.size()!=actual.size())throw new IllegalStateException("Duplicate IDs");
        return actual;
    }
    void verify(long doc,List<Piece> pieces){
        if(pieces.isEmpty()||!existing(doc,pieces.size()).equals(new HashSet<>(pieces)))
            throw new IllegalStateException("Index mismatch");
        var sample=pieces.stream().max(Comparator.comparingInt(p->p.content.length())).orElseThrow();
        float[] probe=new float[1024];
        probe[0]=1;
        checkSearch(doc,"dense",new FloatVec(probe));
        checkSearch(doc,"sparse",new EmbeddedText(sample.content));
    }
    private void checkSearch(long doc,String field,BaseVector query){
        var matches=clients.getObject().search(SearchReq.builder().collectionName(name).annsField(field)
            .filter("doc_id == "+doc).data(List.of(query)).consistencyLevel(ConsistencyLevel.STRONG)
            .topK(1).build()).getSearchResults();
        if(matches.isEmpty()||matches.get(0).isEmpty())throw new IllegalStateException("Unsearchable index");
    }
}
