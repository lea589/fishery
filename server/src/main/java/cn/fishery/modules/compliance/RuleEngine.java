package cn.fishery.modules.compliance;

import java.time.LocalDate;
import java.util.*;

public final class RuleEngine {
    private RuleEngine(){}
    public enum Field {
        inspection("有效检验证书","份",1), fishing("有效捕捞许可","份",1), registration("有效登记证书","份",1),
        captain("船长","人"), engineer("轮机长","人"), crew("在船总数","人"), unfit("适任不符","人"),
        uninsured("保险无效","人"), life("可用救生","件"), fire("可用消防","件"), radio("可用通信","件"),
        navigation("可用导航","件"), points("年度记分","分"), weather("气象预警","级",4), tasks("未销号整改","项");
        public final String label,unit;
        public final int max;
        Field(String label,String unit){this(label,unit,Integer.MAX_VALUE);}
        Field(String label,String unit,int max){this.label=label;this.unit=unit;this.max=max;}
    }
    public enum Op {
        LT("<"),LE("≤"),EQ("="),GE("≥"),GT(">");
        final String symbol;
        Op(String s){symbol=s;}
        boolean test(int n,int k){
            return switch(this){case LT->n<k;case LE->n<=k;case EQ->n==k;case GE->n>=k;case GT->n>k;};
        }
    }
    public record Term(Field field,Op op,Integer threshold){}
    public record Conditions(List<String> types,String logic,List<Term> terms,String entry){}
    public record Rule(long id,String code,String name,int revision,int priority,String decision,Conditions conditions,
                       String guidance,long chunk,String clause,String content,String status,LocalDate start,LocalDate end,int version){}
    public record Facts(String type,Map<Field,Integer> values,List<String> sources){}
    public record Hit(Rule rule,String outcome,List<String> evidence){}
    public record Report(String decision,List<Hit> hits){}
    static final List<String> ENTRIES=List.of("证照台账","船员管理","渔船档案","记分流水","气象事件","整改任务");

    static void validate(Conditions c){
        if(c==null||c.types()==null||!List.of("ANY","ALL").contains(Objects.toString(c.logic(),""))
                ||c.entry()==null||!ENTRIES.contains(c.entry())||c.terms()==null||c.terms().isEmpty()
                ||c.terms().size()>Field.values().length)throw new IllegalArgumentException("请检查适用范围、命中条件和整改入口");
        var fields=EnumSet.noneOf(Field.class);
        for(var t:c.terms()){
            if(t==null||t.op()==null||t.field()==null||t.threshold()==null||t.threshold()<0
                    ||t.threshold()>t.field().max||!fields.add(t.field()))
                throw new IllegalArgumentException("字段重复、比较符或整数阈值无效");
        }
    }
    static Hit evaluate(Rule rule,Facts facts){
        var c=rule.conditions();
        var evidence=new ArrayList<String>();
        try{validate(c);}catch(IllegalArgumentException ex){return new Hit(rule,"ERROR",List.of(ex.getMessage()));}
        if(facts==null||facts.type()==null||facts.type().isBlank()||facts.values()==null)
            return new Hit(rule,"ERROR",List.of("船舶资料不可用"));
        if(!c.types().isEmpty()&&!c.types().contains(facts.type()))return new Hit(rule,"SKIP",List.of("船型不适用"));
        int matches=0;
        boolean failed=false;
        for(var t:c.terms()){
            var f=t.field();
            var n=facts.values().get(f);
            if(n==null||n<0||n>f.max){failed=true;evidence.add(f.label+"数据不可用");continue;}
            boolean match=t.op().test(n,t.threshold());
            if(match)matches++;
            String shortage=match&&t.op()==Op.LT?"（缺 "+(t.threshold()-n)+f.unit+"）":match?"（命中）":"";
            evidence.add(f.label+" "+n+f.unit+" · 命中条件 "+t.op().symbol+" "+t.threshold()+f.unit+shortage);
        }
        boolean hit=c.logic().equals("ANY")?matches>0:matches==c.terms().size();
        return new Hit(rule,failed?"ERROR":hit?"HIT":"PASS",evidence);
    }
    public static Report run(List<Rule> active,Facts facts){
        var hits=active.stream().sorted(Comparator.comparing(Rule::decision).thenComparingInt(Rule::priority)
                .thenComparing(Rule::code)).map(r->evaluate(r,facts)).toList();
        if(hits.stream().allMatch(h->h.outcome().equals("SKIP"))||hits.stream().anyMatch(h->h.outcome().equals("ERROR")))
            return new Report("ERROR",hits);
        return new Report(hits.stream().filter(h->h.outcome().equals("HIT")).map(h->h.rule().decision()).findFirst().orElse("ALLOW"),hits);
    }
    // Construct witnesses on both sides of each boundary and run the actual evaluator.
    static List<Hit> trials(Rule r){
        var c=r.conditions();
        validate(c);
        var results=new ArrayList<Hit>();
        for(boolean expected:new boolean[]{true,false}){
            var values=new EnumMap<Field,Integer>(Field.class);
            for(var t:c.terms()){
                int k=t.threshold();
                int candidate=java.util.stream.IntStream.of(k,k-1,k+1,0,t.field().max)
                    .filter(n->n>=0&&n<=t.field().max&&t.op().test(n,k)==expected)
                    .findFirst().orElseThrow(()->new IllegalArgumentException(t.field().label+"阈值无法构造正反例"));
                values.put(t.field(),candidate);
            }
            var hit=evaluate(r,new Facts(c.types().isEmpty()?"通用":c.types().get(0),values,List.of()));
            if(!hit.outcome().equals(expected?"HIT":"PASS"))throw new IllegalArgumentException("正反例试跑未通过");
            results.add(hit);
        }
        return results;
    }
}
