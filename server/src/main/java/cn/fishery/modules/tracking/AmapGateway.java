package cn.fishery.modules.tracking;

import cn.fishery.modules.platform.Sessions;
import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.Principal;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/tracking/amap")
class AmapGateway {
    private static final Set<String> PARAMETERS=Set.of("eventId","s","product","platform","logversion","t","csid",
        "appname","resolution","mob","vt","dpr","sdkversion","scale","locations","coordsys");
    private final Sessions sessions;
    private final String key,secret;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    AmapGateway(Sessions sessions,ObjectMapper json,@Value("${FISH_AMAP_KEY:}") String key,
                @Value("${FISH_AMAP_SECURITY_CODE:}") String secret){
        this.sessions=sessions;
        this.json=json;
        this.key=key.trim();
        this.secret=secret.trim();
    }

    private boolean enabled(Principal principal){
        if(!sessions.current(principal).permissions().contains("tracking:read"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"没有船位查看权限");
        return !key.isBlank()&&!secret.isBlank()&&!key.equals(secret);
    }

    @GetMapping
    Result config(Principal principal){
        return Result.ok(Map.of("key",enabled(principal)?key:""));
    }

    // JS API 2.0 uses JSONP. Only sign the two operations required by the map.
    @GetMapping({"/v3/log/init","/v3/assistant/coordinate/convert"})
    ResponseEntity<String> proxy(Principal principal,HttpServletRequest request){
        if(!enabled(principal))throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        String callback=request.getParameter("callback");
        if(callback==null||!callback.matches("jsonp_[0-9_]{1,80}")||!key.equals(request.getParameter("key")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String path=request.getRequestURI().endsWith("/init")?"/v3/log/init":"/v3/assistant/coordinate/convert";
        if(path.endsWith("/convert")&&(!"gps".equals(request.getParameter("coordsys"))||
            request.getParameter("locations")==null||!request.getParameter("locations").matches("[0-9.,;+-]{3,3000}")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var url=UriComponentsBuilder.fromUriString("https://restapi.amap.com").path(path);
        request.getParameterMap().forEach((name,values)->{
            if(PARAMETERS.contains(name))
                url.queryParam(name,values[0]);
        });
        try{
            URI uri=url.queryParam("key",key).queryParam("jscode",secret).build().encode().toUri();
            var upstream=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).GET().build();
            var response=http.send(upstream,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()==200&&!response.body().contains(secret)){
                var body=json.readTree(response.body());
                if(body!=null&&body.isObject()){
                    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.parseMediaType("application/javascript;charset=UTF-8"))
                        .body(callback+"("+json.writeValueAsString(body)+");");
                }
            }
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
        }catch(java.io.IOException|IllegalArgumentException ignored){
            // Transport errors can contain the signed URI. Never pass them to the client or logs.
        }
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
    }
}
