package cn.fishery.modules.fleet;

import java.security.Principal;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class ChatFleet {
    public record Choice(long id,String number,String name){}
    public record Ship(long id,String number,String name,long port,String portName,String type,String operation,
                       String status,String tons,String power,boolean managed,boolean mine){}
    private final FleetAccess access;
    ChatFleet(FleetAccess access){this.access=access;}

    public List<Choice> choices(Principal actor){
        long user=Long.parseLong(access.viewer(actor).id());
        return access.mapper.export(user,"","","","","").stream()
            .map(s->new Choice(Long.parseLong(s.id()),s.number(),s.name())).toList();
    }
    public Ship read(Principal actor,long id){
        long user=Long.parseLong(access.viewer(actor).id());
        var v=access.read(user,id);
        boolean managed=access.manages(user,v.portId());
        boolean mine=Long.toString(user).equals(v.ownerId())||!"CANCELLED".equals(v.status())&&
            !access.db.queryForList("""
                select id from vessel_acl where vessel_id=? and user_id=? and start_at<=current_timestamp(3)
                and (end_at is null or end_at>current_timestamp(3))
                """,Long.class,id,user).isEmpty();
        return new Ship(id,v.number(),v.name(),Long.parseLong(v.portId()),v.port(),v.type(),v.operation(),
            v.status(),String.valueOf(v.tonnage()),String.valueOf(v.power()),managed,mine);
    }
}
