package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import cn.fishery.modules.platform.AccessService.*;
import java.security.Principal;
import java.time.LocalDate;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/access")
public class AccessController {
    private final AccessService service;

    public AccessController(AccessService service) { this.service=service; }

    @GetMapping
    Result catalog(Principal actor) { return service.catalog(actor); }

    @GetMapping("/users")
    Result users(Principal actor,@RequestParam(defaultValue="") String keyword,
                 @RequestParam(required=false) Long role,@RequestParam(required=false) Boolean enabled,
                 @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="10") int size) {
        return service.users(actor,keyword,role,enabled,page,size);
    }

    @PostMapping("/users")
    Result create(Principal actor,@RequestBody NewAccount input) { return service.create(actor,input); }

    @PostMapping("/users/{id}")
    Result grant(Principal actor,@PathVariable long id,@RequestBody AccountEdit input) {
        return service.grant(actor,id,input);
    }

    @PostMapping("/users/{id}/password")
    Result reset(Principal actor,@PathVariable long id,@RequestBody Reset input) {
        return service.reset(actor,id,input);
    }

    @PostMapping("/password")
    Result change(Principal actor,HttpSession session,@RequestBody Change input) {
        return service.change(actor,session,input);
    }

    @GetMapping("/profile")
    Result profile(Principal actor) { return service.profile(actor); }

    @PostMapping("/profile")
    Result updateProfile(Principal actor,@RequestBody Contact input) {
        return service.updateProfile(actor,input);
    }

    @GetMapping("/logs")
    Result logs(Principal actor,@RequestParam(defaultValue="false") boolean login,
                @RequestParam(required=false) Boolean failed,@RequestParam(defaultValue="") String request,@RequestParam(defaultValue="") String operator,
                @RequestParam(defaultValue="") String action,@RequestParam(required=false) LocalDate start,
                @RequestParam(required=false) LocalDate end,@RequestParam(defaultValue="1") int page,
                @RequestParam(defaultValue="10") int size) {
        return service.logs(actor,operator,action,start,end,page,size,login,failed,request);
    }
}
