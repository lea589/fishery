package cn.fishery.modules.knowledge;

import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@ActiveProfiles("test")
@Transactional
abstract class RetrievalFixture {
    @Autowired JdbcTemplate db;
    @Autowired HybridRetrieval retrieval;
    final LocalDate today=Knowledge.now().toLocalDate();
    final String question="出航前如何检查救生衣？";

    LegalIndex.Piece clause(int id,String area,String text){
        db.update("""
            insert into doc_version(id,doc_code,title,region,revision,status,valid_from)
            values(?,?,?, ?,1,'PUBLISHED',?)
            """,id,"TEST-"+id,"模拟规则",area,today);
        db.update("insert into ingest_job(doc_id,status,stage) values(?,'DONE','DONE')",id);
        db.update("""
            insert into chunk(id,doc_id,strategy,clause,content,locator,metadata)
            values(?,?,'CLAUSE','第一条',?,'{"paragraph":1}','{}')
            """,id*10,id,text);
        return child(id,1,text,0);
    }
    LegalIndex.Piece child(int id,int ordinal,String text,int start){
        var piece=new LegalIndex.Piece(id*10L+ordinal,id*10L,text);
        db.update("""
            insert into chunk(id,doc_id,strategy,clause,content,locator,metadata)
            values(?,?,'CHILD','第一条',?,?,?)
            """,piece.id(),id,text,"{\"start\":"+start+",\"end\":"+(start+text.length())+"}",
            "{\"parent\":"+piece.parent()+"}");
        return piece;
    }
}
