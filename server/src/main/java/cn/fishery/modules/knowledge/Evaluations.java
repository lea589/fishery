package cn.fishery.modules.knowledge;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/evaluations")
class Evaluations {
    private final EvaluationService service;
    Evaluations(EvaluationService service){this.service=service;}
    @GetMapping Result list(Principal p){return Result.ok(service.list(p));}
    @GetMapping("/clauses") Result clauses(Principal p,@RequestParam String region,@RequestParam(defaultValue="") String term){
        return Result.ok(service.clauses(p,region,term));
    }
    @GetMapping("/{id}") Result detail(Principal p,@PathVariable long id){return Result.ok(service.detail(p,id));}
    @PostMapping Result start(Principal p,@RequestBody JsonNode input){return Result.ok(service.start(p,input,null));}
    @PostMapping("/{id}/repeat") Result repeat(Principal p,@PathVariable long id){return Result.ok(service.start(p,null,id));}
    @PostMapping("/{id}/cancel") Result cancel(Principal p,@PathVariable long id){
        service.cancel(p,id);
        return Result.ok(id);
    }
}
