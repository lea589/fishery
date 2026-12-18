package cn.fishery.modules.license;

import cn.fishery.modules.fleet.ChatFleet;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class ChatCertificates {
    private final LicenseBook book;
    ChatCertificates(LicenseBook book){this.book=book;}
    // Fleet dossier grants access to ship certificates, never personal certificates or files.
    public List<String> summary(ChatFleet.Ship ship){
        var subject=book.subjects(null,"V",ship.id()).stream().findFirst().orElseThrow();
        var names=Map.of("REGISTRATION","登记证","INSPECTION","检验证","FISHING","捕捞许可证");
        return book.rows(subject,book.now(),new HashMap<>()).stream()
            .filter(r->!"已归档".equals(r.level()))
            .map(r->names.getOrDefault(r.kind(),r.kind())+" · "+r.level()+
                (r.doc()==null?"":" · 到期日 "+r.doc().end()+"（剩余 "+r.days()+" 天）")).toList();
    }
}
