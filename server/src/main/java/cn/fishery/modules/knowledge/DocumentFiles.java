package cn.fishery.modules.knowledge;

import io.minio.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import static cn.fishery.modules.knowledge.Knowledge.bad;

@Component
class DocumentFiles {
    private final ObjectProvider<MinioClient> clients;
    private final String bucket;
    DocumentFiles(ObjectProvider<MinioClient> clients,@Value("${fishery.minio.bucket}") String bucket){
        this.clients=clients;this.bucket=bucket;
    }
    static void validate(String name,byte[] data){
        if(data.length==0||data.length>30*1024*1024)throw bad("请选择不超过 30 MB 的非空原件");
        if(name.endsWith(".pdf")&&new String(data,0,Math.min(data.length,5),StandardCharsets.US_ASCII).equals("%PDF-")
            &&new String(data,Math.max(0,data.length-2048),Math.min(2048,data.length),StandardCharsets.US_ASCII).contains("%%EOF"))return;
        if(name.endsWith(".docx")){
            try(var zip=new ZipInputStream(new ByteArrayInputStream(data))){
                boolean types=false,word=false;
                long budget=80L*1024*1024;
                for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                    if(e.getName().equals("word/document.xml"))word=true;
                    if(e.getName().equals("[Content_Types].xml"))types=true;
                    if(e.getName().endsWith("vbaProject.bin"))throw bad("不支持带宏的文件");
                    if((budget-=zip.skip(budget+1))<0)throw bad("解压后文件过大");
                }
                if(types&&word)return;
            }catch(IOException|IllegalArgumentException ex){throw bad("DOCX 文件损坏");}
        }
        throw bad("请选择扩展名与内容一致的 PDF 或 DOCX");
    }
    synchronized void put(String path,byte[] bytes)throws Exception{
        var client=clients.getObject();
        if(!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build()))
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        client.putObject(PutObjectArgs.builder().bucket(bucket).object(path)
            .stream(new ByteArrayInputStream(bytes),bytes.length,-1).build());
    }
    byte[] get(String path)throws Exception{
        try(var stream=clients.getObject().getObject(GetObjectArgs.builder().bucket(bucket).object(path).build())){
            return stream.readNBytes(30*1024*1024);
        }
    }
    void remove(String path)throws Exception{
        clients.getObject().removeObject(RemoveObjectArgs.builder().bucket(bucket).object(path).build());
    }
}
