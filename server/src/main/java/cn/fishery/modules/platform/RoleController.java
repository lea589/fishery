package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/access/roles")
public class RoleController {
    private final RoleService roles;

    public RoleController(RoleService roles) { this.roles=roles; }

    @PostMapping
    Result create(Principal actor,@RequestBody RoleService.Create input) {
        return roles.create(actor,input);
    }

    @PostMapping("/{id}")
    Result update(Principal actor,@PathVariable long id,@RequestBody RoleService.Edit input) {
        return roles.update(actor,id,input);
    }

    @PostMapping("/{id}/delete")
    Result delete(Principal actor,@PathVariable long id,@RequestBody RoleService.Delete input) {
        return roles.delete(actor,id,input);
    }
}
