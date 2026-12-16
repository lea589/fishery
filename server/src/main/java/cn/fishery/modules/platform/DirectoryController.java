package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/access")
public class DirectoryController {
    private final DirectoryService service;

    public DirectoryController(DirectoryService service) { this.service=service; }

    @GetMapping("/orgs")
    Result orgs(Principal actor) { return service.organizations(actor); }

    @PostMapping("/orgs")
    Result addOrg(Principal actor,@RequestBody DirectoryService.OrgEdit edit) {
        return service.saveOrg(actor,null,edit);
    }

    @PostMapping("/orgs/{id}")
    Result editOrg(Principal actor,@PathVariable long id,@RequestBody DirectoryService.OrgEdit edit) {
        return service.saveOrg(actor,id,edit);
    }

    @PostMapping("/orgs/{id}/delete")
    Result removeOrg(Principal actor,@PathVariable long id,@RequestBody DirectoryService.Delete input) {
        return service.removeOrg(actor,id,input.version());
    }

    @GetMapping("/ports")
    Result ports(Principal actor,@RequestParam(defaultValue="") String keyword,
                 @RequestParam(required=false) Long orgId,@RequestParam(defaultValue="1") int page,
                 @RequestParam(defaultValue="10") int size) {
        return service.ports(actor,keyword,orgId,page,size);
    }

    @PostMapping("/ports")
    Result addPort(Principal actor,@RequestBody DirectoryService.PortEdit edit) {
        return service.savePort(actor,null,edit);
    }

    @PostMapping("/ports/{id}")
    Result editPort(Principal actor,@PathVariable long id,@RequestBody DirectoryService.PortEdit edit) {
        return service.savePort(actor,id,edit);
    }

    @PostMapping("/ports/{id}/delete")
    Result removePort(Principal actor,@PathVariable long id,@RequestBody DirectoryService.Delete input) {
        return service.removePort(actor,id,input.version());
    }
}
