package cn.fishery.modules.knowledge;

import java.util.*;
import java.util.regex.Pattern;
import cn.fishery.modules.fleet.ChatFleet.Choice;

record BusinessQuery(long vessel,List<Topic> topics,boolean mixed,String message) {
    enum Topic {
        PROFILE("船舶档案","档案|船型|吨位|功率|状态|作业|船长多少"),
        EQUIPMENT("船舶设备","设备|装备|救生|消防|导航|通信"),
        CREW("船员任职","船员|配员|任职|船长|轮机长|在船人数"),
        CERTIFICATE("船舶证照","证|到期|过期|临期"),
        CHECK("出海合规预检","预检|合规|能否出|能出海|能出港|能不能出|可以出"),
        AUDIT("历史审核","审核|驳回|没通过|未通过|不通过|被拒|上次为什么|退回"),
        VOYAGE("航次报备","航次|报备|回港|申报"),
        TRACK("船位与告警","船位|位置|在哪|告警|轨迹|离线|越界"),
        WEATHER("气象预警","气象|天气|台风|大风|预警"),
        PENALTY("违规记分","违规|记分|扣分|积分|处罚|违法"),
        TASK("整改任务","整改|销号|待办");
        final String label;
        final Pattern pattern;
        Topic(String label,String terms){this.label=label;this.pattern=Pattern.compile(terms);}
    }
    static final String DENIED="未找到可查询的船舶或暂无对应权限，请核对船号与授权。";
    static final String CHOOSE="请选择一艘有权查看的船舶，再继续查询。";
    private static final Pattern NUMBER=Pattern.compile("渔[海捕运养辅]*[0-9]{3,}");
    private static final Pattern POINTER=Pattern.compile("另一艘|我船|我的船|这艘|哪艘|它上次|该船|我的证|我的航次|我的违规|我上次|本船|上次审核|我的渔船|换船|换到|船号|查船");
    private static final Pattern LAW=Pattern.compile("法规|规定|条款|依据|要求|办法|条例");
    static BusinessQuery plan(String q,Long selected,Long previous,List<Choice> choices){
        var topics=Arrays.stream(Topic.values()).filter(t->t.pattern.matcher(q).find()).toList();
        var matches=choices.stream().filter(b->q.contains(b.number())).toList();
        if(matches.isEmpty()&&!NUMBER.matcher(q).find())
            matches=choices.stream().filter(b->!b.name().isBlank()&&q.contains(b.name())).toList();
        boolean law=LAW.matcher(q).find();
        boolean follow=previous!=null&&q.matches("(?s)^(那|还|它|该船|这艘|上次|为什么|有多少|现在|再查).*");
        boolean explicit=NUMBER.matcher(q).find()||POINTER.matcher(q).find()||!matches.isEmpty();
        // A selected vessel may supply geography for a general legal question.
        if(!explicit&&!follow&&selected!=null&&(law||q.matches("(?s).*(办理|申请|流程|手续|材料|需要哪些|需要什么|能否|是否允许).*"))
            &&!q.matches("(?s).*(查询|查一下|我的|预检|到期|过期|审核|违规记录).*"))return null;
        if(!explicit&&!follow&&selected==null&&(topics.isEmpty()||law||!q.matches("(?s).*(查询|查一下|上次|过期|到期|临期|剩余|几分|多少分|预检|我的|待办|现有).*")))return null;
        if(topics.isEmpty())topics=List.of(Topic.PROFILE);
        if(topics.contains(Topic.AUDIT))topics=List.of(Topic.AUDIT);
        if(choices.isEmpty())return new BusinessQuery(0,topics,law,DENIED);
        if(matches.size()>1){
            if(selected!=null&&matches.stream().anyMatch(b->selected==b.id()))return new BusinessQuery(selected,topics,law,"");
            return new BusinessQuery(0,topics,law,CHOOSE);
        }
        Long id=selected;
        if(!matches.isEmpty())id=matches.get(0).id();
        else if(NUMBER.matcher(q).find())return new BusinessQuery(0,topics,law,DENIED);
        else if(id==null&&(q.contains("换船")||q.contains("换到")||q.contains("另一艘")))return new BusinessQuery(0,topics,law,CHOOSE);
        else if(id==null&&previous!=null)id=previous;
        if(id==null&&choices.size()==1)id=choices.get(0).id();
        if(id==null)return new BusinessQuery(0,topics,law,CHOOSE);
        for(var b:choices)if(id==b.id())return new BusinessQuery(id,topics,law,"");
        return new BusinessQuery(0,topics,law,DENIED);
    }
    String subject(){
        return String.join("、",topics.stream().map(t->t.label).toList());
    }
}
