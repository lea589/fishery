package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/access/settings")
public class ParameterController {
    private final ParameterService service;
    public ParameterController(ParameterService service){this.service=service;}

    @GetMapping
    Result list(Principal actor,@RequestParam(defaultValue="GLOBAL") String scope) {
        return service.list(actor,scope);
    }

    @GetMapping("/history")
    Result history(Principal actor,@RequestParam String key,@RequestParam(defaultValue="GLOBAL") String scope) {
        return service.history(actor,key,scope);
    }

    @PostMapping
    Result publish(Principal actor,@RequestBody ParameterService.Publish input) {
        return service.publish(actor,input);
    }
}
