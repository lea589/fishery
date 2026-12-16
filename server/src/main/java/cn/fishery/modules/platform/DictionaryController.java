package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;
import cn.fishery.modules.platform.DictionaryService.Edit;
import cn.fishery.modules.platform.DictionaryService.Delete;

@RestController
@RequestMapping("/api/v1")
public class DictionaryController {
    private final DictionaryService service;
    public DictionaryController(DictionaryService service) { this.service=service; }

    @GetMapping("/vessels/dictionaries")
    Result fleet(Principal actor) { return service.fleet(actor); }

    @GetMapping("/access/dictionaries")
    Result list(Principal actor) { return service.list(actor); }

    @GetMapping("/access/dictionaries/{type}/items")
    Result items(Principal actor,@PathVariable String type) { return service.items(actor,type); }

    @PostMapping("/access/dictionaries")
    Result addType(Principal actor,@RequestBody Edit input) { return service.type(actor,input,true); }

    @PostMapping("/access/dictionaries/update")
    Result updateType(Principal actor,@RequestBody Edit input) { return service.type(actor,input,false); }

    @PostMapping("/access/dictionaries/delete")
    Result removeType(Principal actor,@RequestBody Delete input) { return service.removeType(actor,input); }

    @PostMapping("/access/dictionaries/{type}/items")
    Result addItem(Principal actor,@PathVariable String type,@RequestBody Edit input) {
        return service.item(actor,type,input,true);
    }

    @PostMapping("/access/dictionaries/{type}/items/update")
    Result updateItem(Principal actor,@PathVariable String type,@RequestBody Edit input) {
        return service.item(actor,type,input,false);
    }

    @PostMapping("/access/dictionaries/{type}/items/delete")
    Result removeItem(Principal actor,@PathVariable String type,@RequestBody Delete input) {
        return service.removeItem(actor,type,input);
    }
}
