package cn.fishery.modules.knowledge;

import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import static cn.fishery.modules.knowledge.Knowledge.*;

/** Product coverage, independent of the user's business permissions. */
@Service
class ChatRegion {
    record Scope(String region,String source,String manual,String warning){}
    private static final Set<String> AVAILABLE=Set.of("全国","广东省","湛江市");
    private static final Pattern OTHER=Pattern.compile(
        "海南|广西|福建|浙江|江苏|山东|河北|辽宁|上海|天津|北京|重庆|台湾|香港|澳门|吉林|黑龙江|山西|陕西|内蒙古|"+
        "安徽|江西|河南|湖北|湖南|四川|贵州|云南|西藏|甘肃|青海|宁夏|新疆|"+
        "广州|深圳|珠海|汕头|佛山|韶关|河源|梅州|惠州|汕尾|东莞|中山|江门|阳江|茂名|肇庆|清远|潮州|揭阳|云浮|"+
        "(?<!出|入)海口|三亚|北海市|厦门|福州|宁波|舟山|青岛|大连");
    private static final Pattern CITY=Pattern.compile(
        "(?:^|在|按|关于|查询|请问|根据|适用|[，。\\s])([\\p{IsHan}]{2,5}市)(?!场|售|级)");
    private final Knowledge k;
    ChatRegion(Knowledge k){this.k=k;}

    private static String fromPort(String code){
        return switch(code){
            case "ZJ" -> "湛江市";
            case "YJ" -> "广东省";
            default -> "全国";
        };
    }
    private static Scope common(List<String> codes,String reason){
        if(codes.isEmpty())return new Scope("全国","默认范围","","");
        var areas=codes.stream().map(ChatRegion::fromPort).toList();
        String area=areas.contains("全国")?"全国":areas.contains("广东省")?"广东省":"湛江市";
        return new Scope(area,reason,"","");
    }
    // The caller must first verify selected vessels against the current authorized choices.
    Scope automatic(long user,Long selected){
        if(selected!=null)return common(k.db.queryForList(
            "select p.code from vessel v join port p on p.id=v.registry_id where v.id=?",String.class,selected),"船籍港");
        var ports=k.db.queryForList("select p.code from account_port a join port p on p.id=a.port_id where a.user_id=?",String.class,user);
        if(!ports.isEmpty())return common(ports,"管辖港");
        var owned=k.db.queryForList("select distinct p.code from vessel v join port p on p.id=v.registry_id where v.owner_id=? and v.status<>'CANCELLED'",String.class,user);
        if(!owned.isEmpty())return common(owned,"名下船籍港");
        var org=k.db.queryForList("select o.name from account a join org o on a.org_id=o.id where a.id=?",String.class,user);
        if(!org.isEmpty()&&(org.get(0).contains("湛江")||org.get(0).contains("广东")))
            return new Scope(org.get(0).contains("湛江")?"湛江市":"广东省","所属机构","","");
        return common(List.of(),"");
    }

    static Scope resolve(String question,String manual,Scope automatic){
        String pick=manual==null?"":manual.strip();
        if(!pick.isEmpty()&&!AVAILABLE.contains(pick))throw bad("请选择自动、全国、广东省或湛江市");
        var other=OTHER.matcher(question);
        var cityName=CITY.matcher(question);
        String unsupported=other.find()?other.group():null;
        if(unsupported==null&&cityName.find()&&!cityName.group(1).endsWith("湛江市"))
            unsupported=cityName.group(1);
        if(unsupported!=null)return new Scope(unsupported,"问题指定",pick,
            "当前知识库未覆盖"+unsupported+"的地方性法规。可改问全国规定，或指定广东省、湛江市。");
        boolean city=question.contains("湛江"),province=question.contains("广东");
        boolean national=question.matches("(?s).*(全国|国家(?:层面|对|关于|有何|有什么|规定|法律|法规)|国家的规定).*");
        if(city||province||national){
            if(national&&(city||province)&&question.matches("(?s).*(仅|只)(查|看|问|需要|按)?(全国|国家).*"))
                return new Scope("全国","问题指定",pick,"");
            return new Scope(city?"湛江市":province?"广东省":"全国","问题指定",pick,"");
        }
        return pick.isEmpty()?automatic:new Scope(pick,"手动选择",pick,"");
    }
}
