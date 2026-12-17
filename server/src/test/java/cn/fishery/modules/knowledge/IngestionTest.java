package cn.fishery.modules.knowledge;


import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("test")
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:knowledge;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver","spring.sql.init.mode=embedded","spring.sql.init.encoding=UTF-8"
})
@Transactional
class IngestionTest {
    @Autowired Documents documents;
    @Autowired JdbcTemplate db;
    @Autowired Ingestion jobs;
    @MockitoBean MineruClient parser;
    @MockitoBean EmbeddingModel embedding;
    @MockitoBean LegalIndex index;
    @MockitoBean DocumentFiles files;

    private final Principal user=()->"staff";
    private final Principal other=()->"owner";
    private static final String source="# 第一章 渔船管理\n第一条 检查设备。\n（一）检查救生衣。\n（二）检查救生筏。\n第二条 填写记录。";

    @BeforeEach void setup()throws Exception{
        db.update("insert into permission(id,code,name) values(150,'knowledge:manage','管理法规知识库')");
        db.update("insert into role_permission(role_id,permission_id) values(1,150)");
        when(index.collection()).thenReturn("test");
        when(files.get(anyString())).thenReturn(new byte[]{1});
        when(parser.extract(anyString(),any())).thenReturn(source);
        when(embedding.embed(anyList())).thenReturn(List.of());
    }
    long upload(int version)throws Exception{
        var file=new MockMultipartFile("file","test.pdf","application/pdf",("%PDF-1.4\n"+version+"\n%%EOF").getBytes());
        var form=new Documents.Upload("演示","教学规则","全国",version,LocalDate.of(2020+version,1,1),null,file);
        return ((Number)documents.upload(user,form).data()).longValue();
    }
    String state(long id){
        return db.queryForObject("select status from doc_version where id=?",String.class,id);
    }
    @Test void switchAndDisable()throws Exception{
        long one=upload(1);
        assertEquals(one,upload(1));
        jobs.runNext();
        assertEquals("PUBLISHED",state(one));
        long two=upload(2);
        jobs.runNext();
        assertEquals("PUBLISHED",state(two));
        assertEquals(LocalDate.of(2022,1,1),db.queryForObject("select valid_to from doc_version where id=?",LocalDate.class,one));
        documents.action(user,two,new Documents.Change("DISABLE",1));
        assertEquals("DISABLED",state(two));
        assertEquals(0,db.queryForObject("select count(*) from doc_version where status='PUBLISHED' and valid_to is null",Integer.class));
        db.update("insert into qa_source(chunk_id) select id from chunk where doc_id=?",two);
        assertThrows(ResponseStatusException.class,()->documents.action(user,two,new Documents.Change("DELETE",2)));
        assertEquals(2,db.queryForObject("select count(*) from chunk where doc_id=? and strategy='CLAUSE'",Integer.class,one));
    }
    @Test void failedIndexDoesNotRetireOldAndRetryReusesBlocks()throws Exception{
        long first=upload(1);jobs.runNext();
        long next=upload(2);
        doThrow(new IllegalStateException()).doNothing().when(index).verify(eq(next),anyList());
        jobs.runNext();
        assertEquals("FAILED",state(next));
        assertNull(db.queryForObject("select valid_to from doc_version where id=?",LocalDate.class,first));
        var ids=db.queryForList("select id from chunk where doc_id=? order by id",Long.class,next);
        documents.action(user,next,new Documents.Change("RETRY",1));
        jobs.runNext();
        assertEquals("PUBLISHED",state(next));
        verify(parser,times(2)).extract(anyString(),any());
        assertEquals(ids,db.queryForList("select id from chunk where doc_id=? order by id",Long.class,next));
    }
    @Test void protectsFilesAndTransitions()throws Exception{
        long id=upload(1);
        assertThrows(ResponseStatusException.class,()->documents.file(other,id));
        assertThrows(ResponseStatusException.class,()->documents.parts(other,id));
        assertThrows(ResponseStatusException.class,()->documents.action(user,id,new Documents.Change("DISABLE",0)));
        jobs.runNext();
        assertThrows(ResponseStatusException.class,()->documents.action(user,id,new Documents.Change("DISABLE",0)));
    }
    @Test void extractsMarkdownAndKeepsParents()throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)){
            zip.putNextEntry(new ZipEntry("result/full.md"));
            zip.write(source.getBytes(StandardCharsets.UTF_8));
        }
        var blocks=LegalSplitter.split(MineruClient.markdown(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(2,blocks.size());
        assertEquals("第一章 第一条",blocks.get(0).path());
        assertEquals(3,blocks.get(0).children().size());
        assertThrows(IllegalArgumentException.class,()->LegalSplitter.split("   "));
        assertThrows(IllegalArgumentException.class,()->MineruClient.signed("https://localhost/internal",true));
        assertThrows(ResponseStatusException.class,()->DocumentFiles.validate("fake.pdf",new byte[]{1,2,3}));
    }
}
