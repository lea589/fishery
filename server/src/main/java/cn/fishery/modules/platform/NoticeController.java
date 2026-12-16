package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.security.Principal;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/access/notices")
public class NoticeController {
    private final NoticeService notices;
    private final Sessions sessions;
    private final ParameterService settings;
    public NoticeController(NoticeService notices,Sessions sessions,ParameterService settings){
        this.notices=notices;
        this.sessions=sessions;
        this.settings=settings;
    }

    @GetMapping("/summary")
    Result summary(Principal actor) {
        return Result.ok(Map.of("unread",notices.unread(sessions.current(actor).id()),"size",settings.pageSize("notice.page_size")));
    }

    @GetMapping
    Result list(Principal actor,@RequestParam(required=false) NoticeService.Kind type,
                @RequestParam(required=false) Boolean unread,@RequestParam(required=false) LocalDate start,
                @RequestParam(required=false) LocalDate end,@RequestParam(defaultValue="1") int page,
                @RequestParam(required=false) Integer size) {
        return notices.list(sessions.current(actor),type,unread,start,end,page,size==null?settings.pageSize("notice.page_size"):size);
    }

    @PostMapping("/{id}/read")
    Result read(Principal actor,@PathVariable long id){return notices.mark(sessions.current(actor).id(),id,false);}

    @PostMapping("/{id}/confirm")
    Result confirm(Principal actor,@PathVariable long id){return notices.mark(sessions.current(actor).id(),id,true);}
}
