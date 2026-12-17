package cn.fishery.modules.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import java.util.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.io.*;
import java.util.zip.*;
import org.springframework.web.client.RestClient;

final class MineruClient {
    private static final ObjectMapper JSON=new ObjectMapper();
    private final RestClient api;
    private final HttpClient transfer=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    MineruClient(RestClient api){this.api=api;}

    JsonNode task(UUID id){
        var result=api.get().uri("/extract/task/{id}",id).retrieve().body(JsonNode.class);
        if(result==null||result.path("code").asInt(-1)!=0||result.path("data").path("state").asText("").isBlank())
            throw new IllegalStateException("MinerU task unavailable");
        return result.path("data");
    }
    private static JsonNode data(JsonNode result){
        if(result==null||result.path("code").asInt(-1)!=0)throw new IllegalStateException("MinerU request failed");
        return result.path("data");
    }
    static URI signed(String value,boolean upload){
        URI uri=URI.create(value);
        String host=uri.getHost();
        boolean allowed=host!=null&&(upload?host.matches("mineru[a-z0-9-]*\\.oss-[a-z0-9-]+\\.aliyuncs\\.com"):
            Set.of("cdn-mineru.openxlab.org.cn","cdn-mineru.net","cdn.mineru.net").contains(host));
        if(!allowed||!"https".equals(uri.getScheme())||uri.getUserInfo()!=null||uri.getPort()!=-1)
            throw new IllegalArgumentException("Invalid transfer endpoint");
        return uri;
    }
    String extract(String name,byte[] bytes)throws Exception{
        var body=Map.of("files",List.of(Map.of("name",name)),"model_version","vlm","language","ch");
        // MinerU rejects the JDK client's chunked JSON request with code -10002.
        byte[] payload=JSON.writeValueAsBytes(body);
        var batch=data(api.post().uri("/file-urls/batch").contentType(MediaType.APPLICATION_JSON)
            .contentLength(payload.length).body(payload).retrieve().body(JsonNode.class));
        String id=batch.path("batch_id").asText();
        if(!id.matches("[a-zA-Z0-9_-]{1,128}"))throw new IOException();
        var put=HttpRequest.newBuilder(signed(batch.path("file_urls").path(0).asText(),true))
            .timeout(Duration.ofSeconds(90)).PUT(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        if(transfer.send(put,HttpResponse.BodyHandlers.discarding()).statusCode()/100!=2)throw new IOException();
        for(int i=0;i<120;i++){
            Thread.sleep(4000);
            var status=data(api.get().uri("/extract-results/batch/{id}",id).retrieve().body(JsonNode.class))
                .path("extract_result").path(0);
            switch(status.path("state").asText()){
                case "failed"->throw new IOException();
                case "done"->{
                    var request=HttpRequest.newBuilder(signed(status.path("full_zip_url").asText(),false))
                        .timeout(Duration.ofSeconds(60)).GET().build();
                    var response=transfer.send(request,HttpResponse.BodyHandlers.ofInputStream());
                    try(var in=response.body()){
                        if(response.statusCode()!=200)throw new IOException();
                        return markdown(in);
                    }
                }
            }
        }
        throw new IOException("MinerU timeout");
    }
    static String markdown(InputStream input)throws IOException{
        try(var zip=new ZipInputStream(input)){
            long remaining=100L*1024*1024;
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                if(entry.getName().equals("full.md")||entry.getName().endsWith("/full.md")){
                    byte[] data=zip.readNBytes(4000001);
                    if(data.length>4000000)throw new IOException();
                    return new String(data,StandardCharsets.UTF_8);
                }
                remaining-=zip.skip(remaining+1);
                if(remaining<0)throw new IOException();
            }
        }
        throw new IOException("Missing full.md");
    }
}
